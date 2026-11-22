package com.dosirock.price.service;

import com.dosirock.external.kape.dto.KapePriceItem;
import com.dosirock.external.kape.exception.KapePriceException;
import com.dosirock.external.kape.exception.KapePriceException.Reason;
import com.dosirock.external.kape.service.KapePriceFetchService;
import com.dosirock.ingredient.domain.IngredientUnit;
import com.dosirock.price.domain.PriceChangeDirection;
import com.dosirock.price.domain.PriceHistory;
import com.dosirock.price.domain.PriceMapping;
import com.dosirock.price.domain.PriceSource;
import com.dosirock.price.repository.PriceHistoryRepository;
import com.dosirock.price.repository.PriceMappingRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// 실제 응답 자료를 사용한 KAPE 날짜 탐색과 비교 가격 저장, DB 재사용, 실패 처리 및 트랜잭션 검증
@SpringBootTest
@Transactional // 일반 저장 테스트는 롤백하고 트랜잭션 경계 테스트만 별도 정리
class KapePriceCollectionServiceTest {

    // 2026-11-04 06:00 한국 시간
    private static final Instant NOW = Instant.parse("2026-11-03T21:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 4);
    private static final LocalDate SURVEY_DATE = LocalDate.of(2026, 11, 3);
    private static final LocalDate COMPARISON_DATE = LocalDate.of(2026, 10, 27);
    private static final Instant EARLIER = Instant.parse("2026-11-01T00:00:00Z");

    @Autowired
    private KapePriceCollectionService service;
    @Autowired
    private PriceService priceService;
    @Autowired
    private PriceMappingRepository mappingRepository;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper mapper;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @MockitoBean
    private KapePriceFetchService fetchService;
    @MockitoBean
    private Clock clock;
    @MockitoSpyBean
    private PriceHistoryRepository historyRepository;

    private Map<String, List<KapePriceItem>> responses;
    private Set<Long> existingHistoryIds;

    // 수신만 날짜와 품목별 고정 자료로 대체하고 가격 선택과 저장은 실제 Service 사용
    @BeforeEach
    void 실제_응답_자료와_수집_시각_준비() throws IOException {
        responses = new HashMap<>();
        try (var stream = new ClassPathResource("price/kape-price-responses-20261104.json").getInputStream()) {
            List<Response> fixture = mapper.readValue(
                    new String(stream.readAllBytes(), StandardCharsets.UTF_8),
                    new TypeReference<List<Response>>() {
                    }
            );
            fixture.forEach(response -> responses.put(
                    키(response.date(), response.judgeKind(), response.itemCode()),
                    response.items()
            ));
        }
        doAnswer(this::응답).when(fetchService).fetch(any(), anyString(), anyString());
        when(clock.instant()).thenReturn(NOW);
        existingHistoryIds = Set.copyOf(jdbc.queryForList("SELECT id FROM price_histories", Long.class));
    }

    // 테스트 트랜잭션을 끈 검증에서 커밋된 이력만 삭제하고 기존 가격은 유지
    @AfterEach
    void 트랜잭션_경계_테스트의_생성_이력_정리() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            List<Long> createdIds = jdbc.queryForList("SELECT id FROM price_histories", Long.class).stream()
                    .filter(id -> !existingHistoryIds.contains(id))
                    .toList();
            new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                    historyRepository.deleteAllByIdInBatch(createdIds)
            );
        }
    }

    // 당일 평년 행만 있어 전날 가격을 고르고 7일 전 비교 가격까지 8종 모두 저장하는지 확인
    @Test
    @DisplayName("실제 응답 자료의 KAPE 8종 가격과 비교 가격 저장")
    void 실제_응답_자료의_KAPE_8종_가격과_비교_가격_저장() {
        long before = historyRepository.count();

        var result = service.collect();

        assertThat(result.created()).isEqualTo(16);
        assertThat(result.updated()).isZero();
        assertThat(result.skippedIngredientNames()).isEmpty();
        assertThat(historyRepository.count()).isEqualTo(before + 16);
        verify(fetchService, times(24)).fetch(any(), anyString(), anyString());
        PriceHistory chicken = 이력("닭고기", SURVEY_DATE).orElseThrow();
        assertThat(chicken.getPrice()).isEqualByComparingTo("5659");
        assertThat(chicken.getBaseQuantity()).isEqualByComparingTo("1000");
        assertThat(chicken.getBaseUnit()).isEqualTo(IngredientUnit.G);
        assertThat(chicken.getRawUnit()).isEqualTo("원/Kg");
        assertThat(chicken.getSelectedItemCode()).isEqualTo("99");
        assertThat(chicken.getSelectedItemName()).isEqualTo("육계(kg)");
        assertThat(chicken.getSelectedGradeName()).isEqualTo("구분없음");
        assertThat(chicken.getFetchedAt()).isEqualTo(NOW);
        assertThat(chicken.getWeekAgoPrice()).isNull();
        assertThat(chicken.getSelectedVarietyCode()).isNull();
        assertThat(chicken.getSelectedGradeCode()).isNull();
        assertThat(chicken.getRawUnitSize()).isNull();
        assertThat(chicken.getProductName()).isNull();
        assertThat(chicken.getBasis()).isNull();
        PriceHistory egg = 이력("달걀", SURVEY_DATE).orElseThrow();
        assertThat(egg.getBaseQuantity()).isEqualByComparingTo("30");
        assertThat(egg.getBaseUnit()).isEqualTo(IngredientUnit.PIECE);
        PriceHistory milk = 이력("우유", SURVEY_DATE).orElseThrow();
        assertThat(milk.getBaseQuantity()).isEqualByComparingTo("1000");
        assertThat(milk.getBaseUnit()).isEqualTo(IngredientUnit.ML);
        PriceHistory beef = 이력("소고기(수입)", SURVEY_DATE).orElseThrow();
        assertThat(beef.getPrice()).isEqualByComparingTo("4051");
        assertThat(beef.getSelectedGradeName()).isEqualTo("미국산");
        assertThat(이력("삼겹살", COMPARISON_DATE).orElseThrow().getPrice()).isEqualByComparingTo("2928");
        assertThat(이력("우유", TODAY)).isEmpty();
    }

    // 저장한 비교 날짜 이력으로 기존 가격 조회의 변동률과 방향이 계산되는지 확인
    @Test
    @DisplayName("비교 가격의 변동률 계산 연결")
    void 비교_가격의_변동률_계산_연결() {
        service.collect();
        Long porkBelly = 매핑("삼겹살").getIngredient().getId();

        var price = priceService.findPrices(List.of(porkBelly)).get(porkBelly);

        assertThat(price.source()).isEqualTo(PriceSource.KAPE);
        assertThat(price.surveyDate()).isEqualTo(SURVEY_DATE);
        assertThat(price.changeRate()).isPositive();
        assertThat(price.changeDirection()).isEqualTo(PriceChangeDirection.UP);
    }

    // 전날 이력이 DB에 있으면 그 날짜를 호출하지 않고 기존 값과 수집 시각을 유지
    @Test
    @DisplayName("이전 날짜의 DB 가격 재사용")
    void 이전_날짜의_DB_가격_재사용() {
        Long milkId = 이력_준비("우유", SURVEY_DATE, "1000");

        var result = service.collect();

        assertThat(result.created()).isEqualTo(15);
        verify(fetchService, never()).fetch(SURVEY_DATE, "9908", "01");
        verify(fetchService, times(1)).fetch(COMPARISON_DATE, "9908", "01");
        PriceHistory milk = 이력("우유", SURVEY_DATE).orElseThrow();
        assertThat(milk.getId()).isEqualTo(milkId);
        assertThat(milk.getPrice()).isEqualByComparingTo("1000");
        assertThat(milk.getFetchedAt()).isEqualTo(EARLIER);
    }

    // 당일 이력이 있어도 다시 받아 같은 이력을 새 가격과 수집 시각으로 갱신
    @Test
    @DisplayName("당일 재수집의 갱신")
    void 당일_재수집의_갱신() {
        Long milkId = 이력_준비("우유", TODAY, "1000");
        responses.put(키("20261104", "9908", "01"), List.of(우유("20261104", "3000")));

        var result = service.collect();

        assertThat(result.updated()).isEqualTo(1);
        assertThat(result.created()).isEqualTo(14);
        PriceHistory milk = 이력("우유", TODAY).orElseThrow();
        assertThat(milk.getId()).isEqualTo(milkId);
        assertThat(milk.getPrice()).isEqualByComparingTo("3000");
        assertThat(milk.getFetchedAt()).isEqualTo(NOW);
        assertThat(이력("우유", SURVEY_DATE)).isEmpty();
    }

    // 비교 날짜 이력이 DB에 있으면 비교 날짜를 호출하지 않음
    @Test
    @DisplayName("비교 날짜의 DB 이력 재사용")
    void 비교_날짜의_DB_이력_재사용() {
        이력_준비("삼겹살", COMPARISON_DATE, "2900");

        var result = service.collect();

        assertThat(result.created()).isEqualTo(15);
        verify(fetchService, never()).fetch(COMPARISON_DATE, "4304", "27");
        assertThat(이력("삼겹살", COMPARISON_DATE).orElseThrow().getPrice()).isEqualByComparingTo("2900");
    }

    // 7일 동안 유효 가격이 없으면 당일부터 6일 전까지만 호출하고 이전 이력을 유지
    @Test
    @DisplayName("최근 7일 유효 가격이 없는 재료의 건너뜀")
    void 최근_7일_유효_가격이_없는_재료의_건너뜀() {
        responses.keySet().removeIf(key -> key.endsWith("|9908|01"));
        LocalDate old = LocalDate.of(2026, 10, 20);
        Long milkId = 이력_준비("우유", old, "1000");

        var result = service.collect();

        assertThat(result.skippedIngredientNames()).containsExactly("우유");
        assertThat(result.created()).isEqualTo(14);
        verify(fetchService, times(7)).fetch(any(), eq("9908"), eq("01"));
        verify(fetchService, never()).fetch(TODAY.minusDays(7), "9908", "01");
        PriceHistory milk = 이력("우유", old).orElseThrow();
        assertThat(milk.getId()).isEqualTo(milkId);
        assertThat(milk.getPrice()).isEqualByComparingTo("1000");
    }

    // 한 재료의 호출이 재시도 후에도 실패하면 그 재료만 탐색을 멈추고 나머지 7종은 저장
    @Test
    @DisplayName("수신 실패 재료만 건너뛰고 기존 가격 유지")
    void 수신_실패_재료만_건너뛰고_기존_가격_유지() {
        doThrow(new KapePriceException(Reason.SERVER_ERROR)).when(fetchService).fetch(any(), eq("9908"), eq("01"));

        var result = service.collect();

        assertThat(result.skippedIngredientNames()).containsExactly("우유");
        assertThat(result.created()).isEqualTo(14);
        verify(fetchService, times(1)).fetch(any(), eq("9908"), eq("01"));
        assertThat(이력("우유", SURVEY_DATE)).isEmpty();
    }

    // 같은 날짜와 조건의 행이 여러 개 온 재료는 가격을 임의로 고르지 않고 건너뜀
    @Test
    @DisplayName("같은 조건 중복 응답 재료의 건너뜀")
    void 같은_조건_중복_응답_재료의_건너뜀() {
        responses.put(키("20261103", "9908", "01"), List.of(우유("20261103", "2987"), 우유("20261103", "3000")));

        var result = service.collect();

        assertThat(result.skippedIngredientNames()).containsExactly("우유");
        assertThat(result.created()).isEqualTo(14);
        assertThat(이력("우유", SURVEY_DATE)).isEmpty();
    }

    // 비교 날짜 호출이 실패해도 찾은 현재 가격은 저장
    @Test
    @DisplayName("비교 날짜 수신 실패 시 현재 가격만 저장")
    void 비교_날짜_수신_실패_시_현재_가격만_저장() {
        doThrow(new KapePriceException(Reason.TIMEOUT)).when(fetchService).fetch(COMPARISON_DATE, "9908", "01");

        var result = service.collect();

        assertThat(result.skippedIngredientNames()).isEmpty();
        assertThat(result.created()).isEqualTo(15);
        assertThat(이력("우유", SURVEY_DATE).orElseThrow().getPrice()).isEqualByComparingTo("2987");
        assertThat(이력("우유", COMPARISON_DATE)).isEmpty();
    }

    // 중단되면 다른 재료를 이어서 받지 않고 아무 이력도 저장하지 않음
    @Test
    @DisplayName("중단 시 저장 없이 실패 전달")
    void 중단_시_저장_없이_실패_전달() {
        List<Map<String, Object>> before = 가격_이력();
        doThrow(new KapePriceException(Reason.INTERRUPTED)).when(fetchService).fetch(any(), eq("9908"), eq("01"));

        KapePriceException exception = assertThrows(KapePriceException.class, service::collect);

        assertThat(exception.getReason()).isEqualTo(Reason.INTERRUPTED);
        assertThat(가격_이력()).isEqualTo(before);
    }

    // aT 이력을 먼저 준비하고 두 기준가격 출처와 함께 수집 전후의 저장값 비교
    @Test
    @DisplayName("aT와 서버 등록 기준가격의 이력 미변경")
    void aT와_서버_등록_기준가격의_이력_미변경() {
        PriceMapping at = mappingRepository.findAllBySourceIn(List.of(PriceSource.AT)).get(0);
        jdbc.update("""
                INSERT INTO price_histories (mapping_id, survey_date, fetched_at, price, base_quantity, base_unit)
                VALUES (?, ?, ?, 1000, 1, ?)
                """,
                at.getId(),
                SURVEY_DATE,
                Timestamp.from(EARLIER),
                at.getIngredient().getUnit().name()
        );
        List<Map<String, Object>> before = KAPE_외_가격_이력();

        service.collect();

        assertThat(KAPE_외_가격_이력()).isEqualTo(before);
    }

    // 테스트 트랜잭션도 끈 상태에서 외부 수신 중 트랜잭션 부재와 저장 완료 확인
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("수신 중 트랜잭션 부재와 가격 이력 저장")
    void 수신_중_트랜잭션_부재와_가격_이력_저장() {
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return 응답(invocation);
        }).when(fetchService).fetch(any(), anyString(), anyString());

        assertThat(service.collect().created()).isEqualTo(16);

        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        assertThat(historyRepository.count()).isEqualTo(existingHistoryIds.size() + 16);
    }

    // 저장 도중 예외가 발생하면 이미 반영한 생성과 갱신도 저장 트랜잭션에서 롤백
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("저장 중 실패의 생성과 갱신 전체 롤백")
    void 저장_중_실패의_생성과_갱신_전체_롤백(boolean existing) {
        // 당일을 11월 3일로 두어 재수집 때 같은 조사일을 다시 받아 갱신하도록 구성
        when(clock.instant()).thenReturn(NOW.minusSeconds(86400));
        if (existing) {
            service.collect();
            responses.replaceAll((key, items) -> items.stream()
                    .map(item -> new KapePriceItem(
                            item.surveyDate(),
                            item.judgeKind(),
                            item.itemCode(),
                            item.itemName(),
                            item.gradeName(),
                            item.unit(),
                            "5000"
                    ))
                    .toList());
        }
        List<Map<String, Object>> before = 가격_이력();
        AtomicInteger queries = new AtomicInteger();
        // 수집 Service의 트랜잭션 밖 조회는 그대로 두고 저장 트랜잭션 안의 세 번째 조회에서 실패
        var repositoryAnswer = mockingDetails(historyRepository).getMockCreationSettings().getDefaultAnswer();
        doAnswer(invocation -> {
            Object result = repositoryAnswer.answer(invocation);
            if (TransactionSynchronizationManager.isActualTransactionActive() && queries.incrementAndGet() == 3) {
                assertThat(가격_이력()).isNotEqualTo(before);
                throw new IllegalStateException("가격 이력 저장 실패");
            }
            return result;
        }).when(historyRepository).findByMappingIdAndSurveyDate(any(), any());

        assertThrows(IllegalStateException.class, service::collect);

        assertThat(가격_이력()).isEqualTo(before);
    }

    // 요청 날짜와 코드에 맞는 고정 자료 반환, 자료가 없는 요청은 결과 없는 정상 응답
    private List<KapePriceItem> 응답(InvocationOnMock invocation) {
        return responses.getOrDefault(
                키(
                        invocation.<LocalDate>getArgument(0).format(DateTimeFormatter.BASIC_ISO_DATE),
                        invocation.getArgument(1),
                        invocation.getArgument(2)
                ),
                List.of()
        );
    }

    // 고정 자료 조회 키: 요청 날짜, 축종, 품목 코드
    private String 키(String date, String judgeKind, String itemCode) {
        return date + "|" + judgeKind + "|" + itemCode;
    }

    // 우유 매핑 조건과 같은 응답 행 생성
    private KapePriceItem 우유(String surveyDate, String price) {
        return new KapePriceItem(
                surveyDate,
                "9908",
                "01",
                "흰우유",
                "구분없음",
                "원/1L",
                price
        );
    }

    // 재료 이름에 연결된 실제 KAPE 매핑 조회
    private PriceMapping 매핑(String name) {
        return mappingRepository.findAllBySourceIn(List.of(PriceSource.KAPE)).stream()
                .filter(mapping -> mapping.getIngredient().getName().equals(name))
                .findFirst()
                .orElseThrow();
    }

    // 재료와 조사일의 저장 이력 조회
    private Optional<PriceHistory> 이력(String name, LocalDate date) {
        return historyRepository.findByMappingIdAndSurveyDate(매핑(name).getId(), date);
    }

    // 이전 수집 시각의 KAPE 이력을 재료 단위의 실제 기준 수량으로 준비
    private Long 이력_준비(String name, LocalDate date, String price) {
        PriceMapping mapping = 매핑(name);
        IngredientUnit unit = mapping.getIngredient().getUnit();
        String quantity = unit == IngredientUnit.PIECE ? "30" : unit == IngredientUnit.ML ? "1000" : "100";
        jdbc.update("""
                INSERT INTO price_histories (mapping_id, survey_date, fetched_at, price, base_quantity, base_unit)
                VALUES (?, ?, ?, CAST(? AS NUMERIC), CAST(? AS NUMERIC), ?)
                """,
                mapping.getId(),
                date,
                Timestamp.from(EARLIER),
                price,
                quantity,
                unit.name()
        );
        return jdbc.queryForObject(
                "SELECT id FROM price_histories WHERE mapping_id = ? AND survey_date = ?",
                Long.class,
                mapping.getId(),
                date
        );
    }

    // 영속성 컨텍스트의 변경도 반영한 뒤 전체 가격 이력의 실제 저장값 조회
    private List<Map<String, Object>> 가격_이력() {
        historyRepository.flush();
        return jdbc.queryForList("SELECT * FROM price_histories ORDER BY id");
    }

    // 수집 대상이 아닌 aT와 두 기준가격 출처의 이력 조회
    private List<Map<String, Object>> KAPE_외_가격_이력() {
        return jdbc.queryForList("""
                SELECT history.* FROM price_histories history
                JOIN price_mappings mapping ON mapping.id = history.mapping_id
                WHERE mapping.source <> 'KAPE' ORDER BY history.id
                """);
    }

    // 고정 자료 한 건: 요청 날짜와 축종, 품목 코드 및 수신 행
    private record Response(String date, String judgeKind, String itemCode, List<KapePriceItem> items) {
    }
}
