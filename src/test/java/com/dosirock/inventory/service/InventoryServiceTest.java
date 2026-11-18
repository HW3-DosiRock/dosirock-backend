package com.dosirock.inventory.service;

import com.dosirock.auth.domain.RefreshToken;
import com.dosirock.auth.repository.RefreshTokenRepository;
import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.inventory.domain.InventoryItem;
import com.dosirock.inventory.dto.InventoryItemResponse;
import com.dosirock.inventory.dto.InventoryItemUpsertRequest;
import com.dosirock.inventory.repository.InventoryItemRepository;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

// 실제 DB의 재고 저장과 입력 검증, 변경 버전과 동시 처리 및 세션 재확인 검증
@SpringBootTest
class InventoryServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-18T02:00:00Z");
    // NOW를 한국 시간대로 변환한 날짜
    // 시간대 변환이 검증 대상이므로 계산하지 않고 고정값 사용
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 18);
    private static final LocalDate EXPIRATION_DATE = LocalDate.of(2026, 12, 2);

    @Autowired
    private InventoryService inventoryService;
    @Autowired
    private InventoryItemRepository inventoryItemRepository;
    @Autowired
    private IngredientRepository ingredientRepository;
    @MockitoSpyBean
    private UserRepository userRepository;
    @Autowired
    private RefreshTokenRepository refreshTokenRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private EntityManager entityManager;
    // 날짜 경계와 한국 시간 판정을 대기 없이 확인할 Clock
    @MockitoBean
    private Clock clock;

    private User user;
    private UUID sessionId;
    private final List<Long> createdUserIds = new ArrayList<>();

    // 별도 스레드에서 조회할 수 있도록 커밋한 사용자와 로그인 세션 준비
    @BeforeEach
    void 사용자와_현재_시각_준비() {
        when(clock.instant()).thenReturn(NOW);
        user = 사용자();
        sessionId = UUID.randomUUID();
        refreshTokenRepository.saveAndFlush(new RefreshToken(
                user,
                UUID.randomUUID().toString().replace("-", "").repeat(2),
                sessionId,
                NOW.plusSeconds(3600)
        ));
    }

    // 커밋된 테스트 사용자와 연결된 재고 및 세션 정리
    @AfterEach
    void 테스트_사용자와_재고_정리() {
        for (Long id : createdUserIds) {
            jdbcTemplate.update("DELETE FROM users WHERE id = ?", id);
        }
        createdUserIds.clear();
    }

    // 신규 등록 여부와 최종 수량 및 날짜의 실제 저장값 검증
    @Test
    @DisplayName("수량 재료의 신규 등록과 최종 보유량 대체")
    void 수량_재료의_신규_등록과_최종_보유량_대체() {
        Ingredient ingredient = 재료("양파");
        assertThat(inventoryService
                .saveItem(user.getId(), sessionId, ingredient.getId(), 수량_요청("200", EXPIRATION_DATE))).isTrue();
        LocalDate changedDate = EXPIRATION_DATE.plusDays(1);
        assertThat(inventoryService
                .saveItem(user.getId(), sessionId, ingredient.getId(), 수량_요청("300", changedDate))).isFalse();

        InventoryItem found = inventoryItemRepository.findByUserIdAndIngredientId(user.getId(), ingredient.getId())
                .orElseThrow();
        assertThat(found.getQuantity()).isEqualByComparingTo("300");
        assertThat(found.getExpirationDate()).isEqualTo(changedDate);
    }

    // 기본 재료의 행 존재로 보유 상태 표현 및 반복 저장의 중복 방지 검증
    @Test
    @DisplayName("기본 재료의 보유 저장과 null 필드 유지")
    void 기본_재료의_보유_저장과_null_필드_유지() {
        Ingredient ingredient = 재료("간장");
        InventoryItemUpsertRequest request = new InventoryItemUpsertRequest(null, null, true);
        assertThat(inventoryService.saveItem(user.getId(), sessionId, ingredient.getId(), request)).isTrue();
        assertThat(inventoryService.saveItem(user.getId(), sessionId, ingredient.getId(), request)).isFalse();

        InventoryItemResponse response = inventoryService.getItems(user.getId()).get(0);
        assertThat(response.quantity()).isNull();
        assertThat(response.expirationDate()).isNull();
        assertThat(response.present()).isTrue();
        assertThat(response.storageMethod()).isNull();
        assertThat(response.storageDays()).isNull();
        assertThat(변경_버전()).isEqualTo(1);
    }

    // 조회 결과의 재료 기준 정보와 다른 사용자 재고 제외 검증
    @Test
    @DisplayName("내 재고와 재료 기준 정보 조회 및 다른 사용자 재고 제외")
    void 내_재고와_재료_기준_정보_조회_및_다른_사용자_재고_제외() {
        Ingredient onion = 재료("양파");
        inventoryItemRepository.save(new InventoryItem(user, onion, new BigDecimal("300"), EXPIRATION_DATE));
        inventoryItemRepository.save(new InventoryItem(사용자(), 재료("달걀"), BigDecimal.ONE, EXPIRATION_DATE));

        assertThat(inventoryService.getItems(user.getId())).hasSize(1);
        InventoryItemResponse response = inventoryService.getItems(user.getId()).get(0);
        assertThat(response.ingredientId()).isEqualTo(onion.getId());
        assertThat(response.unit()).isEqualTo(onion.getUnit().getSymbol());
        assertThat(response.category()).isEqualTo(onion.getCategory());
        assertThat(response.decimalPlaces()).isEqualTo(onion.getDecimalPlaces());
        assertThat(response.storageDays()).isEqualTo(onion.getStorageDays());
        assertThat(response.present()).isNull();
    }

    // 재고를 아직 등록하지 않은 사용자의 빈 목록 검증
    @Test
    @DisplayName("등록된 재고가 없는 사용자의 빈 목록 조회")
    void 등록된_재고가_없는_사용자의_빈_목록_조회() {
        assertThat(inventoryService.getItems(user.getId())).isEmpty();
        assertThat(변경_버전()).isZero();
    }

    // 수량과 필드 조합 오류를 엔티티 호출 전에 업무 예외로 거부하는지 검증
    @ParameterizedTest
    @CsvSource(nullValues = "NULL", textBlock = """
            양파, NULL, 2026-12-02, NULL, quantity
            양파, 300.26, 2026-12-02, NULL, quantity
            양파, 100, NULL, NULL, expirationDate
            양파, 100, 2026-12-02, true, present
            간장, NULL, NULL, NULL, present
            간장, NULL, NULL, false, present
            간장, 1, NULL, true, quantity
            간장, NULL, 2026-12-02, true, expirationDate
            """)
    @DisplayName("관리 방식과 수량 및 필수 날짜 위반의 필드별 거부")
    void 관리_방식과_수량_및_필수_날짜_위반의_필드별_거부(
            String name,
            BigDecimal quantity,
            LocalDate expirationDate,
            Boolean present,
            String field
    ) {
        Ingredient ingredient = 재료(name);
        BusinessException exception = assertThrows(BusinessException.class,
                () -> inventoryService.saveItem(user.getId(), sessionId, ingredient.getId(),
                        new InventoryItemUpsertRequest(quantity, expirationDate, present)));

        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
        assertThat(((Map<?, ?>) exception.getDetails()).containsKey(field)).isTrue();
        assertThat(inventoryService.getItems(user.getId())).isEmpty();
    }

    // 허용 수량의 상한과 후행 0을 포함한 정수 입력 허용 검증
    @ParameterizedTest
    @ValueSource(strings = {"1", "99999", "300.00"})
    @DisplayName("수량 범위 양끝값과 같은 값의 후행 0 허용")
    void 수량_범위_양끝값과_같은_값의_후행_0_허용(BigDecimal quantity) {
        Ingredient ingredient = 재료("양파");
        inventoryService.saveItem(user.getId(), sessionId, ingredient.getId(), new InventoryItemUpsertRequest(quantity, EXPIRATION_DATE, null));
        assertThat(inventoryService.getItems(user.getId()).get(0).quantity()).isEqualByComparingTo(quantity);
    }

    // 개 단위 소수 1자리 허용과 저장값 유지 검증
    @Test
    @DisplayName("재료별 허용 소수 수량의 저장값 유지")
    void 재료별_허용_소수_수량의_저장값_유지() {
        inventoryService.saveItem(user.getId(), sessionId, 재료("오이").getId(), 수량_요청("0.50", EXPIRATION_DATE));
        assertThat(inventoryService.getItems(user.getId()).get(0).quantity()).isEqualByComparingTo("0.5");
    }

    // 오늘과 24개월 뒤 달의 말일을 포함하는 날짜 범위 검증
    @ParameterizedTest
    @ValueSource(strings = {"2026-11-18", "2028-11-30"})
    @DisplayName("소비기한 입력 범위 양끝 날짜 허용")
    void 소비기한_입력_범위_양끝_날짜_허용(LocalDate date) {
        inventoryService.saveItem(user.getId(), sessionId, 재료("양파").getId(), 수량_요청("100", date));
        assertThat(inventoryService.getItems(user.getId()).get(0).expirationDate()).isEqualTo(date);
    }

    // 과거 날짜와 허용 마지막 날짜 다음 날 거부 검증
    @ParameterizedTest
    @ValueSource(strings = {"2026-11-17", "2028-12-01"})
    @DisplayName("소비기한 입력 범위 밖 날짜 거부")
    void 소비기한_입력_범위_밖_날짜_거부(LocalDate date) {
        BusinessException exception = assertThrows(BusinessException.class,
                () -> inventoryService
                        .saveItem(user.getId(), sessionId, 재료("양파").getId(), 수량_요청("100", date)));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
        assertThat(((Map<?, ?>) exception.getDetails()).containsKey("expirationDate")).isTrue();
    }

    // 윤년의 마지막 날을 포함한 24개월 뒤 달 말일 계산 검증
    @Test
    @DisplayName("24개월 뒤 윤년 2월 말일의 소비기한 허용")
    void 이십사개월_뒤_윤년_이월_말일의_소비기한_허용() {
        when(clock.instant()).thenReturn(Instant.parse("2026-02-28T00:00:00Z"));
        LocalDate date = LocalDate.of(2028, 2, 29);
        inventoryService.saveItem(user.getId(), sessionId, 재료("양파").getId(), 수량_요청("100", date));
        assertThat(inventoryService.getItems(user.getId()).get(0).expirationDate()).isEqualTo(date);
    }

    // UTC와 한국 날짜가 다른 시각의 소비기한 하한 판정 검증
    @Test
    @DisplayName("UTC 자정 전 한국 날짜 기준 소비기한 검증")
    void UTC_자정_전_한국_날짜_기준_소비기한_검증() {
        when(clock.instant()).thenReturn(Instant.parse("2026-11-17T15:30:00Z"));
        Ingredient ingredient = 재료("양파");
        assertThrows(BusinessException.class,
                () -> inventoryService
                        .saveItem(user.getId(), sessionId, ingredient.getId(), 수량_요청("100", LocalDate.of(2026, 11, 17))));
        inventoryService.saveItem(user.getId(), sessionId, ingredient.getId(), 수량_요청("100", LocalDate.of(2026, 11, 18)));
    }

    // 같은 과거 날짜 유지와 변경한 과거 날짜 거부 및 기존 저장값 유지 검증
    @Test
    @DisplayName("기존 과거 소비기한 유지와 잘못된 날짜 수정 거부")
    void 기존_과거_소비기한_유지와_잘못된_날짜_수정_거부() {
        Ingredient ingredient = 재료("양파");
        LocalDate past = LocalDate.of(2026, 11, 10);
        inventoryItemRepository.saveAndFlush(new InventoryItem(user, ingredient, new BigDecimal("100"), past));
        inventoryService.saveItem(user.getId(), sessionId, ingredient.getId(), 수량_요청("200", past));

        assertThrows(BusinessException.class,
                () -> inventoryService
                        .saveItem(user.getId(), sessionId, ingredient.getId(), 수량_요청("300", past.plusDays(1))));
        InventoryItemResponse response = inventoryService.getItems(user.getId()).get(0);
        assertThat(response.quantity()).isEqualByComparingTo("200");
        assertThat(response.expirationDate()).isEqualTo(past);
    }

    // 삭제와 반복 삭제 후 본인 재고 제거 및 다른 사용자 재고 유지 검증
    @Test
    @DisplayName("본인 재고 삭제와 반복 삭제 및 다른 사용자 재고 유지")
    void 본인_재고_삭제와_반복_삭제_및_다른_사용자_재고_유지() {
        Ingredient ingredient = 재료("양파");
        User other = 사용자();
        inventoryService.saveItem(user.getId(), sessionId, ingredient.getId(), 수량_요청("100", EXPIRATION_DATE));
        inventoryItemRepository.saveAndFlush(new InventoryItem(other, ingredient, new BigDecimal("200"), EXPIRATION_DATE));
        inventoryService.deleteItem(user.getId(), sessionId, ingredient.getId());
        inventoryService.deleteItem(user.getId(), sessionId, ingredient.getId());

        assertThat(inventoryService.getItems(user.getId())).isEmpty();
        assertThat(inventoryService.getItems(other.getId()).get(0).quantity()).isEqualByComparingTo("200");
        assertThat(변경_버전()).isEqualTo(2);
    }

    // 재고 부재와 무관하게 저장과 삭제에서 미등록 재료 거부 검증
    @Test
    @DisplayName("미등록 재료 ID의 저장과 삭제 거부")
    void 미등록_재료_ID의_저장과_삭제_거부() {
        BusinessException save = assertThrows(BusinessException.class,
                () -> inventoryService
                        .saveItem(user.getId(), sessionId, -1L, 수량_요청("100", EXPIRATION_DATE)));
        BusinessException delete = assertThrows(BusinessException.class,
                () -> inventoryService.deleteItem(user.getId(), sessionId, -1L));
        assertThat(save.getErrorCode()).isEqualTo(ErrorCode.INGREDIENT_NOT_FOUND);
        assertThat(delete.getErrorCode()).isEqualTo(ErrorCode.INGREDIENT_NOT_FOUND);
    }

    // 지난 날짜와 오늘 및 7일 경계의 포함 여부, 응답 정보와 남은 일수 검증
    @ParameterizedTest
    @CsvSource({"-2, true", "0, true", "7, true", "8, false"})
    @DisplayName("사용 우선순위의 날짜 경계와 남은 일수 반환")
    void 사용_우선순위의_날짜_경계와_남은_일수_반환(int days, boolean included) {
        Ingredient ingredient = 재료("양파");
        LocalDate date = TODAY.plusDays(days);
        inventoryItemRepository.saveAndFlush(new InventoryItem(
                user,
                ingredient,
                new BigDecimal("300"),
                date
        ));

        var found = inventoryService.getPriorityItems(user.getId());

        if (included) {
            assertThat(found).hasSize(1);
            var response = found.get(0);
            assertThat(response.ingredientId()).isEqualTo(ingredient.getId());
            assertThat(response.name()).isEqualTo("양파");
            assertThat(response.quantity()).isEqualByComparingTo("300");
            assertThat(response.unit()).isEqualTo("g");
            assertThat(response.expirationDate()).isEqualTo(date);
            assertThat(response.remainingDays()).isEqualTo(days);
        } else {
            assertThat(found).isEmpty();
        }
        assertThat(변경_버전()).isZero();
    }

    // 한국 자정 전후에 같은 재고의 남은 일수와 7일 뒤 포함 여부가 함께 바뀌는지 검증
    @ParameterizedTest
    @CsvSource({"2026-11-17T14:59:59Z, 1, 1", "2026-11-17T15:00:00Z, 0, 2"})
    @DisplayName("한국 자정 기준 우선순위 조회 범위와 남은 일수 판정")
    void 한국_자정_기준_우선순위_조회_범위와_남은_일수_판정(
            Instant instant,
            long days,
            int count
    ) {
        when(clock.instant()).thenReturn(instant);
        inventoryItemRepository.saveAndFlush(new InventoryItem(
                user,
                재료("양파"),
                BigDecimal.ONE,
                LocalDate.of(2026, 11, 18)
        ));
        inventoryItemRepository.saveAndFlush(new InventoryItem(
                user,
                재료("달걀"),
                BigDecimal.ONE,
                LocalDate.of(2026, 11, 25)
        ));

        var found = inventoryService.getPriorityItems(user.getId());

        assertThat(found).hasSize(count);
        assertThat(found.get(0).remainingDays()).isEqualTo(days);
        if (count == 2) {
            assertThat(found.get(1).remainingDays()).isEqualTo(7);
        }
    }

    // 기본 재료와 수량 0 및 조회 기간 밖 재료와 다른 사용자 재고 제외 검증
    @Test
    @DisplayName("우선순위 제외 대상만 있는 사용자의 빈 목록 반환")
    void 우선순위_제외_대상만_있는_사용자의_빈_목록_반환() {
        assertThat(inventoryService.getPriorityItems(user.getId())).isEmpty();
        inventoryItemRepository.saveAndFlush(new InventoryItem(user, 재료("간장")));
        inventoryItemRepository.saveAndFlush(new InventoryItem(
                user,
                재료("양파"),
                BigDecimal.ZERO,
                TODAY
        ));
        inventoryItemRepository.saveAndFlush(new InventoryItem(
                user,
                재료("달걀"),
                BigDecimal.ONE,
                TODAY.plusDays(8)
        ));
        inventoryItemRepository.saveAndFlush(new InventoryItem(
                사용자(),
                재료("양파"),
                BigDecimal.ONE,
                TODAY
        ));

        assertThat(inventoryService.getPriorityItems(user.getId())).isEmpty();
    }

    // 수량과 날짜의 실제 변경에 따른 버전 증가와 숫자 값이 같은 입력의 버전 유지 검증
    @ParameterizedTest
    @CsvSource(textBlock = """
            300.0, 2026-12-02, 1
            400, 2026-12-02, 2
            300, 2026-12-03, 2
            400, 2026-12-03, 2
            """)
    @DisplayName("수량과 날짜의 실제 변경에만 버전 증가")
    void 수량과_날짜의_실제_변경에만_버전_증가(String quantity, LocalDate date, long version) {
        Long ingredientId = 재료("양파").getId();
        inventoryService.saveItem(user.getId(), sessionId, ingredientId, 수량_요청("300", EXPIRATION_DATE));
        inventoryService.saveItem(user.getId(), sessionId, ingredientId, 수량_요청(quantity, date));
        assertThat(변경_버전()).isEqualTo(version);
    }

    // 입력 오류와 삭제 대상 부재에서 재고와 변경 버전 유지 검증
    @Test
    @DisplayName("잘못된 수정과 재고 없는 삭제의 변경 버전 유지")
    void 잘못된_수정과_재고_없는_삭제의_변경_버전_유지() {
        Long ingredientId = 재료("양파").getId();
        inventoryService.deleteItem(user.getId(), sessionId, ingredientId);
        assertThat(변경_버전()).isZero();
        inventoryService.saveItem(user.getId(), sessionId, ingredientId, 수량_요청("100", EXPIRATION_DATE));
        assertThrows(BusinessException.class, () -> inventoryService.saveItem(
                user.getId(), sessionId, ingredientId, 수량_요청("100.26", EXPIRATION_DATE)));
        assertThat(변경_버전()).isEqualTo(1);
        assertThat(inventoryService.getItems(user.getId()).get(0).quantity()).isEqualByComparingTo("100");
    }

    // 두 요청을 실제 사용자 락 조회 앞에서 맞춘 뒤 신규 여부와 최종 저장값 및 버전 검증
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("같은 재료의 동시 등록과 실제 변경 횟수의 버전 반영")
    void 같은_재료의_동시_등록과_실제_변경_횟수의_버전_반영(boolean sameValues) throws Exception {
        Long ingredientId = 재료("양파").getId();
        InventoryItemUpsertRequest firstRequest = 수량_요청("100", EXPIRATION_DATE);
        InventoryItemUpsertRequest secondRequest = sameValues
                ? 수량_요청("100.0", EXPIRATION_DATE)
                : 수량_요청("200", EXPIRATION_DATE.plusDays(1));
        동시_요청_시점_준비();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> first = executor.submit(() -> inventoryService.saveItem(
                    user.getId(), sessionId, ingredientId, firstRequest));
            Future<Boolean> second = executor.submit(() -> inventoryService.saveItem(
                    user.getId(), sessionId, ingredientId, secondRequest));
            assertThat(List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
            assertThat(inventoryService.getItems(user.getId())).hasSize(1);
            assertThat(변경_버전()).isEqualTo(sameValues ? 1 : 2);
            최종_수량과_날짜_확인(firstRequest, secondRequest);
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    // 같은 사용자 락으로 두 수정 요청의 수량과 날짜가 서로 섞이지 않는지 검증
    @Test
    @DisplayName("동시 수정의 수량과 날짜 동시 반영 및 버전 증가")
    void 동시_수정의_수량과_날짜_동시_반영_및_버전_증가() throws Exception {
        Long ingredientId = 재료("양파").getId();
        inventoryService.saveItem(user.getId(), sessionId, ingredientId, 수량_요청("100", EXPIRATION_DATE));
        InventoryItemUpsertRequest firstRequest = 수량_요청("200", EXPIRATION_DATE.plusDays(1));
        InventoryItemUpsertRequest secondRequest = 수량_요청("300", EXPIRATION_DATE.plusDays(2));
        동시_요청_시점_준비();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> first = executor.submit(() -> inventoryService.saveItem(
                    user.getId(), sessionId, ingredientId, firstRequest));
            Future<Boolean> second = executor.submit(() -> inventoryService.saveItem(
                    user.getId(), sessionId, ingredientId, secondRequest));
            assertThat(first.get(15, TimeUnit.SECONDS)).isFalse();
            assertThat(second.get(15, TimeUnit.SECONDS)).isFalse();
            assertThat(변경_버전()).isEqualTo(3);
            최종_수량과_날짜_확인(firstRequest, secondRequest);
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    // 실제 재고와 버전의 DB 반영 후 실패 시 전체 롤백 검증
    @ParameterizedTest
    @ValueSource(strings = {"등록", "수정", "삭제"})
    @DisplayName("재고 등록과 수정 및 삭제 실패 시 변경 버전과 함께 롤백")
    void 재고_등록과_수정_및_삭제_실패_시_변경_버전과_함께_롤백(String operation) {
        Long ingredientId = 재료("양파").getId();
        boolean create = operation.equals("등록");
        if (!create) {
            inventoryService.saveItem(user.getId(), sessionId, ingredientId, 수량_요청("100", EXPIRATION_DATE));
        }
        long beforeVersion = 변경_버전();
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    if (operation.equals("삭제")) {
                        inventoryService.deleteItem(user.getId(), sessionId, ingredientId);
                    } else {
                        inventoryService.saveItem(user.getId(), sessionId, ingredientId,
                                수량_요청("200", EXPIRATION_DATE.plusDays(1)));
                    }
                    entityManager.flush();
                    // 같은 연결에서 실제 반영된 재고와 버전 확인 후 의도한 실패 발생
                    assertThat(jdbcTemplate.queryForObject(
                            "SELECT inventory_version FROM users WHERE id = ?", Long.class, user.getId()))
                            .isEqualTo(beforeVersion + 1);
                    List<BigDecimal> quantities = jdbcTemplate.queryForList(
                            "SELECT quantity FROM inventory_items WHERE user_id = ?", BigDecimal.class, user.getId());
                    if (operation.equals("삭제")) {
                        assertThat(quantities).isEmpty();
                    } else {
                        assertThat(quantities).hasSize(1);
                        assertThat(quantities.get(0)).isEqualByComparingTo("200");
                    }
                    throw new IllegalStateException("재고 변경 후 테스트 실패");
                }));
        assertThat(failure).hasMessage("재고 변경 후 테스트 실패");
        assertThat(변경_버전()).isEqualTo(beforeVersion);
        if (create) {
            assertThat(inventoryService.getItems(user.getId())).isEmpty();
        } else {
            InventoryItemResponse restored = inventoryService.getItems(user.getId()).get(0);
            assertThat(restored.quantity()).isEqualByComparingTo("100");
            assertThat(restored.expirationDate()).isEqualTo(EXPIRATION_DATE);
        }
    }

    // 락 대기 중 세션이 종료되거나 만료되면 변경 없는 저장과 삭제까지 거부하는지 검증
    @ParameterizedTest
    @CsvSource({"종료, 저장", "종료, 재저장", "종료, 삭제", "종료, 빈삭제",
            "만료, 저장", "만료, 재저장", "만료, 삭제", "만료, 빈삭제"})
    @DisplayName("사용자 락 대기 중 종료와 만료된 세션의 재고 변경 거부")
    void 사용자_락_대기_중_종료와_만료된_세션의_재고_변경_거부(String sessionState, String operation) throws Exception {
        Long ingredientId = 재료("양파").getId();
        Long absentId = 재료("달걀").getId();
        inventoryService.saveItem(user.getId(), sessionId, ingredientId, 수량_요청("100", EXPIRATION_DATE));
        CountDownLatch attempted = new CountDownLatch(1);
        doAnswer(invocation -> {
            attempted.countDown();
            return 사용자_행_락_원본_조회(invocation);
        }).when(userRepository).findByIdForUpdate(user.getId());
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<ErrorCode> request = new TransactionTemplate(transactionManager).execute(status -> {
                userRepository.findByEmailForUpdate(user.getEmail()).orElseThrow();
                Future<ErrorCode> pending = executor.submit(() -> {
                    try {
                        switch (operation) {
                            case "저장", "재저장" -> inventoryService.saveItem(user.getId(), sessionId, ingredientId,
                                    수량_요청(operation.equals("저장") ? "200" : "100", EXPIRATION_DATE));
                            case "삭제" -> inventoryService.deleteItem(user.getId(), sessionId, ingredientId);
                            case "빈삭제" -> inventoryService.deleteItem(user.getId(), sessionId, absentId);
                            default -> throw new IllegalArgumentException("지원하지 않는 테스트 작업");
                        }
                        return null;
                    } catch (BusinessException exception) {
                        return exception.getErrorCode();
                    }
                });
                try {
                    assertThat(attempted.await(5, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
                if (sessionState.equals("만료")) {
                    when(clock.instant()).thenReturn(NOW.plusSeconds(3600));
                } else {
                    jdbcTemplate.update("DELETE FROM refresh_tokens WHERE user_id = ?", user.getId());
                }
                return pending;
            });
            assertThat(request.get(15, TimeUnit.SECONDS)).isEqualTo(ErrorCode.AUTH_ACCESS_TOKEN_INVALID);
            assertThat(변경_버전()).isEqualTo(1);
            assertThat(inventoryService.getItems(user.getId())).hasSize(1);
            assertThat(inventoryService.getItems(user.getId()).get(0).quantity()).isEqualByComparingTo("100");
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    // Spring Data의 실제 락 조회를 유지한 두 요청의 진입 시점 조정
    private void 동시_요청_시점_준비() {
        CyclicBarrier ready = new CyclicBarrier(2);
        doAnswer(invocation -> {
            ready.await(5, TimeUnit.SECONDS);
            return 사용자_행_락_원본_조회(invocation);
        }).when(userRepository).findByIdForUpdate(user.getId());
    }

    // 동시 요청의 대기 시점 조정 후에도 Spring Data 프록시의 실제 행 락 조회 유지
    private Object 사용자_행_락_원본_조회(InvocationOnMock invocation) throws Throwable {
        return mockingDetails(userRepository).getMockCreationSettings().getDefaultAnswer().answer(invocation);
    }

    // 최종 수량과 날짜가 한 요청의 값으로 함께 저장되었는지 검증
    private void 최종_수량과_날짜_확인(InventoryItemUpsertRequest first, InventoryItemUpsertRequest second) {
        InventoryItemResponse result = inventoryService.getItems(user.getId()).get(0);
        boolean matchesFirst = result.quantity().compareTo(first.quantity()) == 0
                && result.expirationDate().equals(first.expirationDate());
        boolean matchesSecond = result.quantity().compareTo(second.quantity()) == 0
                && result.expirationDate().equals(second.expirationDate());
        assertThat(matchesFirst || matchesSecond).isTrue();
    }

    // 테스트 트랜잭션과 분리된 저장 완료 버전 조회
    private long 변경_버전() {
        return userRepository.findById(user.getId()).orElseThrow().getInventoryVersion();
    }

    // 초기 재료 기준 정보를 변경하지 않는 이름 조회
    private Ingredient 재료(String name) {
        return ingredientRepository.findAllByOrderByCategoryAscDisplayOrderAsc().stream()
                .filter(ingredient -> ingredient.getName().equals(name))
                .findFirst().orElseThrow();
    }

    // 테스트 종료 시 정리할 사용자 생성과 식별자 기록
    private User 사용자() {
        User created = userRepository.saveAndFlush(new User(
                "inventory-service-" + UUID.randomUUID() + "@example.com",
                "encoded-password",
                "재고테스트",
                NOW
        ));
        createdUserIds.add(created.getId());
        return created;
    }

    // 수량 재료의 최종 보유량과 날짜 요청 생성
    private InventoryItemUpsertRequest 수량_요청(String quantity, LocalDate date) {
        return new InventoryItemUpsertRequest(new BigDecimal(quantity), date, null);
    }
}
