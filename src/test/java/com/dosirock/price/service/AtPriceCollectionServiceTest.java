package com.dosirock.price.service;

import com.dosirock.external.at.dto.AtPriceItem;
import com.dosirock.external.at.exception.AtPriceException;
import com.dosirock.external.at.exception.AtPriceException.Reason;
import com.dosirock.external.at.service.AtPriceFetchService;
import com.dosirock.ingredient.domain.IngredientUnit;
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
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

// 실제 응답 자료를 사용한 aT 재료별 저장과 재수집, 기존 이력 보존 및 트랜잭션 검증
@SpringBootTest
@Transactional // 일반 저장 테스트는 롤백하고 트랜잭션 경계 테스트만 별도 정리
class AtPriceCollectionServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-04T02:00:00Z");
    private static final LocalDate SURVEY_DATE = LocalDate.of(2026, 11, 3);

    @Autowired
    private AtPriceCollectionService service;
    @Autowired
    private PriceMappingRepository mappingRepository;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper mapper;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @MockitoBean
    private AtPriceFetchService fetchService;
    @MockitoBean
    private Clock clock;
    @MockitoSpyBean
    private PriceHistoryRepository historyRepository;

    private List<AtPriceItem> items;
    private Set<Long> existingHistoryIds;

    // 수신만 고정 자료로 대체하고 가격 선택과 저장은 실제 Service 사용
    @BeforeEach
    void 실제_응답_자료와_수집_시각_준비() throws IOException {
        try (var stream = new ClassPathResource("price/at-price-items-20261103.json").getInputStream()) {
            items = mapper.readValue(
                    new String(stream.readAllBytes(), StandardCharsets.UTF_8),
                    new TypeReference<List<AtPriceItem>>() {
                    }
            );
        }
        when(fetchService.fetchAll()).thenReturn(items);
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

    // 28종 저장과 kg, 포기 및 개 단위 변환, 지난주 가격과 선택 당시 원문 보존 확인
    @Test
    @DisplayName("실제 응답의 aT 28종 가격 저장")
    void 실제_응답의_aT_28종_가격_저장() {
        long before = historyRepository.count();

        var result = service.collect();

        assertThat(result.created()).isEqualTo(28);
        assertThat(result.updated()).isZero();
        assertThat(result.skippedIngredientNames()).isEmpty();
        assertThat(historyRepository.count()).isEqualTo(before + 28);
        PriceHistory onion = 이력("양파", SURVEY_DATE);
        assertThat(onion.getPrice()).isEqualByComparingTo("2075");
        assertThat(onion.getBaseQuantity()).isEqualByComparingTo("1000");
        assertThat(onion.getBaseUnit()).isEqualTo(IngredientUnit.G);
        assertThat(onion.getWeekAgoPrice()).isEqualByComparingTo("2245");
        assertThat(onion.getRawUnit()).isEqualTo("kg");
        assertThat(onion.getRawUnitSize()).isEqualTo("1");
        assertThat(onion.getSelectedItemCode()).isEqualTo("245");
        assertThat(onion.getSelectedItemName()).isEqualTo("양파");
        assertThat(onion.getSelectedVarietyCode()).isEqualTo("00");
        assertThat(onion.getSelectedVarietyName()).isEqualTo("양파");
        assertThat(onion.getSelectedGradeCode()).isEqualTo("04");
        assertThat(onion.getSelectedGradeName()).isEqualTo("상품");
        assertThat(onion.getFetchedAt()).isEqualTo(NOW);
        assertThat(onion.getProductName()).isNull();
        assertThat(onion.getBasis()).isNull();
        assertThat(onion.getOriginLabel()).isNull();
        PriceHistory cabbage = 이력("배추", SURVEY_DATE);
        assertThat(cabbage.getSelectedVarietyCode()).isEqualTo("03");
        assertThat(cabbage.getBaseQuantity()).isEqualByComparingTo("1");
        assertThat(cabbage.getBaseUnit()).isEqualTo(IngredientUnit.PIECE);
        assertThat(cabbage.getRawUnit()).isEqualTo("포기");
        assertThat(cabbage.getWeekAgoPrice()).isNull();
        assertThat(이력("마른멸치", SURVEY_DATE).getSelectedGradeCode()).isEqualTo("27");
        assertThat(이력("오이", SURVEY_DATE).getBaseQuantity()).isEqualByComparingTo("10");
        assertThat(이력("오이", SURVEY_DATE).getBaseUnit()).isEqualTo(IngredientUnit.PIECE);
    }

    // 같은 조사일의 값과 수집 시각을 갱신해도 조사일별 이력 수와 식별자는 유지
    @Test
    @DisplayName("같은 조사일 재수집의 갱신과 이력 수 유지")
    void 같은_조사일_재수집의_갱신과_이력_수_유지() {
        service.collect();
        long count = historyRepository.count();
        Long onionId = 이력("양파", SURVEY_DATE).getId();
        when(clock.instant()).thenReturn(NOW.plusSeconds(60));
        when(fetchService.fetchAll()).thenReturn(items.stream()
                .map(item -> 변경(item, item.surveyDate(), "5000"))
                .toList());

        var result = service.collect();

        assertThat(result.created()).isZero();
        assertThat(result.updated()).isEqualTo(28);
        assertThat(historyRepository.count()).isEqualTo(count);
        PriceHistory onion = 이력("양파", SURVEY_DATE);
        assertThat(onion.getId()).isEqualTo(onionId);
        assertThat(onion.getPrice()).isEqualByComparingTo("5000");
        assertThat(onion.getFetchedAt()).isEqualTo(NOW.plusSeconds(60));
    }

    // 새 조사일 가격을 추가하고 이전 조사일의 값과 선택 정보 보존 확인
    @Test
    @DisplayName("새 조사일의 이력 추가와 기존 이력 보존")
    void 새_조사일의_이력_추가와_기존_이력_보존() {
        service.collect();
        long count = historyRepository.count();
        Long onionId = 이력("양파", SURVEY_DATE).getId();
        when(fetchService.fetchAll()).thenReturn(다음_조사일_자료());

        var result = service.collect();

        assertThat(result.created()).isEqualTo(28);
        assertThat(result.updated()).isZero();
        assertThat(historyRepository.count()).isEqualTo(count + 28);
        assertThat(이력("양파", SURVEY_DATE).getId()).isEqualTo(onionId);
        assertThat(이력("양파", SURVEY_DATE).getPrice()).isEqualByComparingTo("2075");
        assertThat(historyRepository.findLatestSurveyHistories(List.of(매핑("양파").getId())))
                .singleElement().satisfies(history ->
                        assertThat(history.getSurveyDate()).isEqualTo(SURVEY_DATE.plusDays(1))
                );
    }

    // 다음 날 더 싼 품종이 있어도 같은 규격의 기존 품종을 우선 선택하는지 확인
    @Test
    @DisplayName("다음 수집의 기존 품종 유지")
    void 다음_수집의_기존_품종_유지() {
        service.collect();
        when(fetchService.fetchAll()).thenReturn(다음_조사일_자료().stream()
                .map(item -> item.itemCode().equals("231") && item.varietyCode().equals("02")
                        ? 변경(item, "20261104", "1") : item)
                .toList());

        service.collect();

        PriceHistory radish = 이력("무", SURVEY_DATE.plusDays(1));
        assertThat(radish.getSelectedVarietyCode()).isEqualTo("03");
        assertThat(radish.getPrice()).isEqualByComparingTo("1995");
    }

    // 전체 수신이 실패하면 저장 단계에 진입하지 않아 기존 가격과 이력 수 유지
    @Test
    @DisplayName("수신 실패 시 기존 가격 유지")
    void 수신_실패_시_기존_가격_유지() {
        service.collect();
        List<Map<String, Object>> before = 가격_이력();
        var failure = new AtPriceException(Reason.SERVER_ERROR);
        when(fetchService.fetchAll()).thenThrow(failure);

        assertThat(assertThrows(AtPriceException.class, service::collect)).isSameAs(failure);

        assertThat(가격_이력()).isEqualTo(before);
    }

    // 양파의 후보만 제거해도 다른 재료는 갱신하고 양파의 마지막 정상 가격과 조사일 유지
    @Test
    @DisplayName("후보 없는 재료만 건너뛰고 기존 가격 유지")
    void 후보_없는_재료만_건너뛰고_기존_가격_유지() {
        service.collect();
        Long onionId = 이력("양파", SURVEY_DATE).getId();
        when(clock.instant()).thenReturn(NOW.plusSeconds(60));
        when(fetchService.fetchAll()).thenReturn(items.stream()
                .filter(item -> !item.itemCode().equals("245"))
                .toList());

        var result = service.collect();

        assertThat(result.created()).isZero();
        assertThat(result.updated()).isEqualTo(27);
        assertThat(result.skippedIngredientNames()).containsExactly("양파");
        PriceHistory onion = 이력("양파", SURVEY_DATE);
        assertThat(onion.getId()).isEqualTo(onionId);
        assertThat(onion.getPrice()).isEqualByComparingTo("2075");
        assertThat(onion.getFetchedAt()).isEqualTo(NOW);
    }

    // KAPE 이력을 먼저 준비하고 두 기준가격 출처와 함께 수집 전후의 저장값 비교
    @Test
    @DisplayName("서버 등록 기준가격과 KAPE 매핑의 이력 미변경")
    void 서버_등록_기준가격과_KAPE_매핑의_이력_미변경() {
        PriceMapping kape = mappingRepository.findAllBySourceIn(List.of(PriceSource.KAPE)).get(0);
        jdbc.update("""
                INSERT INTO price_histories (mapping_id, survey_date, fetched_at, price, base_quantity, base_unit)
                VALUES (?, ?, ?, 1000, 1, ?)
                """,
                kape.getId(),
                SURVEY_DATE,
                java.sql.Timestamp.from(NOW),
                kape.getIngredient().getUnit().name()
        );
        List<Map<String, Object>> before = 외부_수집_대상_외_가격_이력();

        service.collect();

        assertThat(외부_수집_대상_외_가격_이력()).isEqualTo(before);
    }

    // 테스트 트랜잭션도 끈 상태에서 외부 수신 중 트랜잭션 부재와 저장 완료 확인
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("수신 중 트랜잭션 부재와 가격 이력 저장")
    void 수신_중_트랜잭션_부재와_가격_이력_저장() {
        when(fetchService.fetchAll()).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return items;
        });

        assertThat(service.collect().created()).isEqualTo(28);

        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        assertThat(historyRepository.count()).isEqualTo(existingHistoryIds.size() + 28);
    }

    // 저장 도중 예외가 발생하면 이미 반영한 생성과 갱신도 서비스 트랜잭션에서 롤백
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("저장 중 실패의 생성과 갱신 전체 롤백")
    void 저장_중_실패의_생성과_갱신_전체_롤백(boolean existing) {
        if (existing) {
            service.collect();
        }
        List<Map<String, Object>> before = 가격_이력();
        when(fetchService.fetchAll()).thenReturn(items.stream()
                .map(item -> 변경(item, item.surveyDate(), "5000"))
                .toList());
        AtomicInteger queries = new AtomicInteger();
        // Repository 프록시의 기본 응답으로 실제 조회를 유지한 뒤 저장 도중 실패 상황 구성
        var repositoryAnswer = mockingDetails(historyRepository).getMockCreationSettings().getDefaultAnswer();
        doAnswer(invocation -> {
            Object result = repositoryAnswer.answer(invocation);
            if (queries.incrementAndGet() == 3) {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                assertThat(가격_이력()).isNotEqualTo(before);
                throw new IllegalStateException("가격 이력 저장 실패");
            }
            return result;
        }).when(historyRepository).findByMappingIdAndSurveyDate(any(), any());

        assertThrows(IllegalStateException.class, service::collect);

        assertThat(가격_이력()).isEqualTo(before);
    }

    // 실제 응답의 최신 조사일만 하루 옮기고 과거 품종의 조사일은 유지
    private List<AtPriceItem> 다음_조사일_자료() {
        return items.stream()
                .map(item -> item.surveyDate().equals("20261103")
                        ? 변경(item, "20261104", item.price()) : item)
                .toList();
    }

    // 원문 필드와 선행 0은 유지하고 테스트에 필요한 조사일과 가격만 교체
    private AtPriceItem 변경(AtPriceItem item, String surveyDate, String price) {
        return new AtPriceItem(
                surveyDate,
                item.seCode(),
                item.categoryCode(),
                item.itemCode(),
                item.itemName(),
                item.varietyCode(),
                item.varietyName(),
                item.gradeCode(),
                item.gradeName(),
                item.unit(),
                item.unitSize(),
                price,
                item.weekAgoPrice()
        );
    }

    // 재료 이름에 연결된 실제 aT 매핑 조회
    private PriceMapping 매핑(String name) {
        return mappingRepository.findAllBySourceIn(List.of(PriceSource.AT)).stream()
                .filter(mapping -> mapping.getIngredient().getName().equals(name))
                .findFirst()
                .orElseThrow();
    }

    // 선택된 재료와 조사일의 저장 이력 조회
    private PriceHistory 이력(String name, LocalDate date) {
        return historyRepository.findByMappingIdAndSurveyDate(매핑(name).getId(), date)
                .orElseThrow();
    }

    // 영속성 컨텍스트의 변경도 반영한 뒤 전체 가격 이력의 실제 저장값 조회
    private List<Map<String, Object>> 가격_이력() {
        historyRepository.flush();
        return jdbc.queryForList("SELECT * FROM price_histories ORDER BY id");
    }

    // 수집 대상이 아닌 두 기준가격 출처와 KAPE의 기존 이력 조회
    private List<Map<String, Object>> 외부_수집_대상_외_가격_이력() {
        return jdbc.queryForList("""
                SELECT history.* FROM price_histories history
                JOIN price_mappings mapping ON mapping.id = history.mapping_id
                WHERE mapping.source <> 'AT' ORDER BY history.id
                """);
    }
}
