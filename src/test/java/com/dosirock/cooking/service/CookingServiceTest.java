package com.dosirock.cooking.service;

import com.dosirock.auth.domain.RefreshToken;
import com.dosirock.auth.repository.RefreshTokenRepository;
import com.dosirock.auth.service.AuthService;
import com.dosirock.cooking.repository.CookingRecordRepository;
import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.idempotency.service.IdempotencyService;
import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.inventory.domain.InventoryItem;
import com.dosirock.inventory.repository.InventoryItemRepository;
import com.dosirock.mealplan.domain.MealPlan;
import com.dosirock.mealplan.domain.MealPlanDay;
import com.dosirock.mealplan.domain.MealPlanDayType;
import com.dosirock.mealplan.domain.MealPlanIngredient;
import com.dosirock.mealplan.domain.MealPlanMenu;
import com.dosirock.mealplan.repository.MealPlanRepository;
import com.dosirock.price.domain.CostEstimate;
import com.dosirock.price.domain.CostEstimationStatus;
import com.dosirock.price.service.PriceService;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

// 실제 PostgreSQL에서 하루 완료와 재고 및 기록, 요청 키의 원자적 처리 검증
@SpringBootTest
class CookingServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-18T02:00:00Z");
    private static final LocalDate WEEK = LocalDate.of(2026, 11, 16);
    private static final LocalDate EXPIRATION = LocalDate.of(2026, 11, 25);
    @Autowired
    private CookingService service;
    @Autowired
    private RefreshTokenRepository tokenRepository;
    @Autowired
    private MealPlanRepository planRepository;
    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private InventoryItemRepository inventoryRepository;
    @Autowired
    private AuthService authService;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private ObjectMapper mapper;
    @MockitoSpyBean
    private UserRepository userRepository;
    @MockitoSpyBean
    private CookingRecordRepository recordRepository;
    @MockitoSpyBean
    private PriceService priceService;
    @MockitoSpyBean
    private IdempotencyService idempotencyService;
    @MockitoBean
    private Clock clock;

    private final AtomicReference<Instant> now = new AtomicReference<>(NOW);
    private final String priceBasis = "cooking-test-" + UUID.randomUUID();
    private User user;
    private UUID session;
    private MealPlan plan;
    private MealPlanDay monday;
    private Map<String, Ingredient> ingredients;

    // 합산 차감과 미래 요일 완료를 검증할 확정 계획, 재고 및 가격 준비
    @BeforeEach
    void 확정_계획과_현재_재고_준비() {
        now.set(NOW);
        when(clock.instant()).thenAnswer(invocation -> now.get());
        user = userRepository.saveAndFlush(new User(
                "cooking-" + UUID.randomUUID() + "@example.com",
                "test-hash",
                "조리테스트",
                NOW
        ));
        session = UUID.randomUUID();
        tokenRepository.saveAndFlush(new RefreshToken(
                user,
                UUID.randomUUID().toString().replace("-", "").repeat(2),
                session,
                NOW.plus(Duration.ofDays(14))
        ));
        ingredients = ingredientRepository.findAll().stream()
                .collect(Collectors.toMap(Ingredient::getName, item -> item));
        plan = new MealPlan(
                user,
                WEEK,
                true,
                0,
                Set.of(),
                Set.of()
        );
        monday = new MealPlanDay(
                plan,
                DayOfWeek.MONDAY,
                MealPlanDayType.SOUP,
                List.of(양("김치", "30"))
        );
        plan.addDay(monday);
        monday.addMenu(new MealPlanMenu(
                monday,
                "닭고기국",
                10,
                true,
                0,
                List.of(양("닭고기", "50"), 양("소금", "2"))
        ));
        monday.addMenu(new MealPlanMenu(
                monday,
                "닭고기볶음",
                15,
                false,
                1,
                List.of(양("닭고기", "150"), 양("간장", "10"))
        ));
        for (DayOfWeek weekday : List.of(DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)) {
            var day = new MealPlanDay(plan, weekday, MealPlanDayType.ONE, List.of());
            plan.addDay(day);
            day.addMenu(new MealPlanMenu(
                    day,
                    "닭고기조림",
                    10,
                    false,
                    0,
                    List.of(양("닭고기", "120"))
            ));
        }
        plan.confirm();
        planRepository.saveAndFlush(plan);
        inventoryRepository.saveAndFlush(new InventoryItem(
                user,
                ingredients.get("닭고기"),
                new BigDecimal("120"),
                EXPIRATION
        ));
        inventoryRepository.saveAndFlush(new InventoryItem(
                user,
                ingredients.get("김치"),
                new BigDecimal("20"),
                EXPIRATION
        ));
        inventoryRepository.saveAndFlush(new InventoryItem(user, ingredients.get("소금")));
        가격("닭고기", "1000", "100");
        가격("김치", "100", "100");
        가격("소금", "100", "100");
        가격("간장", "100", "100");
    }

    // 테스트 가격과 사용자에 연결된 계획, 재고 및 완료 기록 정리
    @AfterEach
    void 테스트_데이터_정리() {
        jdbc.update("DELETE FROM price_histories WHERE basis = ?", priceBasis);
        jdbc.update("DELETE FROM users WHERE id = ?", user.getId());
    }

    // 기록한 차감량과 실제 재고 감소량을 비교하고 기본 재료 및 소비기한 유지 확인
    @Test
    @DisplayName("하루 합산 차감과 완료 당시 기록 및 재고 버전 증가")
    void 하루_합산_차감과_완료_당시_기록_및_재고_버전_증가() {
        var result = 완료(DayOfWeek.MONDAY, UUID.randomUUID());

        assertThat(result.path("estimatedCost").decimalValue()).isEqualByComparingTo("2042");
        assertThat(result.path("estimatedSavings").decimalValue()).isEqualByComparingTo("9958");
        assertThat(result.path("completedAt").asText()).isEqualTo(NOW.toString());
        assertThat(result.path("estimationStatus").asText()).isEqualTo("COMPLETE");
        assertThat(보유량("닭고기")).isEqualByComparingTo("0");
        assertThat(보유량("김치")).isEqualByComparingTo("0");
        assertThat(버전()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM inventory_items WHERE user_id = ?", Long.class, user.getId()))
                .isEqualTo(3);
        assertThat(jdbc.queryForList(
                "SELECT expiration_date FROM inventory_items WHERE user_id = ? AND quantity IS NOT NULL",
                LocalDate.class,
                user.getId()))
                .containsOnly(EXPIRATION);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            var record = recordRepository.findByDayIdAndUserId(monday.getId(), user.getId()).orElseThrow();
            assertThat(record.getMenus()).extracting(item -> item.getName()).containsExactly("닭고기국", "닭고기볶음");
            assertThat(record.getPlanDate()).isEqualTo(WEEK);
            assertThat(record.getDiningOutCost()).isEqualTo(12000);
            assertThat(record.getIngredients()).hasSize(4);
            record.getIngredients().stream()
                    .filter(item -> item.getManagementType() == IngredientManagementType.QUANTITY)
                    .forEach(item -> assertThat(item.getDeductedQuantity().add(item.getShortageQuantity()))
                            .isEqualByComparingTo(item.getRequiredQuantity()));
            var chicken = record.getIngredients().stream()
                    .filter(item -> item.getName().equals("닭고기")).findFirst().orElseThrow();
            assertThat(chicken.getDeductedQuantity()).isEqualByComparingTo(new BigDecimal("120").subtract(보유량("닭고기")));
            assertThat(chicken.getShortageQuantity()).isEqualByComparingTo("80");
            var salt = record.getIngredients().stream()
                    .filter(item -> item.getName().equals("소금")).findFirst().orElseThrow();
            assertThat(salt.getDeductedQuantity()).isZero();
            assertThat(salt.getShortageQuantity()).isZero();
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM meal_plan_usage_counts WHERE user_id = ?", Long.class, user.getId()))
                .isZero();
    }

    // 다른 요일의 사용량을 미리 빼지 않고 현재 재고로 미래 도시락 준비 허용
    @Test
    @DisplayName("미래 요일 완료와 현재 재고 직접 차감")
    void 미래_요일_완료와_현재_재고_직접_차감() {
        완료(DayOfWeek.FRIDAY, UUID.randomUUID());
        assertThat(보유량("닭고기")).isZero();
        assertThat(기록_수()).isEqualTo(1);
    }

    // 미등록 재료와 0 보유량은 행을 만들거나 재고 버전을 증가시키지 않음
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("미등록과 0 재고의 버전 및 재고 행 유지")
    void 미등록과_0_재고의_버전_및_재고_행_유지(boolean zeroStock) {
        jdbc.update("DELETE FROM inventory_items WHERE user_id = ?", user.getId());
        if (zeroStock) {
            inventoryRepository.saveAndFlush(new InventoryItem(
                    user,
                    ingredients.get("닭고기"),
                    BigDecimal.ZERO,
                    EXPIRATION
            ));
        }
        완료(DayOfWeek.MONDAY, UUID.randomUUID());
        assertThat(버전()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM inventory_items WHERE user_id = ?", Long.class, user.getId()))
                .isEqualTo(zeroStock ? 1L : 0L);
    }

    // 같은 요청 키의 재전송은 재고와 대상 주가 바뀌어도 최초 성공 응답 재사용
    @Test
    @DisplayName("같은 요청 키의 원문 재사용과 주 전환 후 재차감 방지")
    void 같은_요청_키의_원문_재사용과_주_전환_후_재차감_방지() {
        UUID key = UUID.randomUUID();
        String original = service.complete(user.getId(), session, plan.getId(), DayOfWeek.MONDAY, key);
        now.set(Instant.parse("2026-11-21T02:00:00Z"));
        jdbc.update("UPDATE inventory_items SET quantity = 500 WHERE user_id = ? AND quantity IS NOT NULL", user.getId());
        String repeated = service.complete(user.getId(), session, plan.getId(), DayOfWeek.MONDAY, key);
        assertThat(repeated).isEqualTo(original);
        assertThat(보유량("닭고기")).isEqualByComparingTo("500");
        assertThat(기록_수()).isEqualTo(1);
        assertThat(버전()).isEqualTo(1);
        오류(ErrorCode.IDEMPOTENCY_KEY_CONFLICT, DayOfWeek.FRIDAY, key);
    }

    // 이미 완료한 하루에 새 키를 사용해도 두 번째 기록이나 재고 차감 금지
    @Test
    @DisplayName("다른 요청 키의 중복 완료 거부")
    void 다른_요청_키의_중복_완료_거부() {
        완료(DayOfWeek.MONDAY, UUID.randomUUID());
        오류(ErrorCode.COOKING_ALREADY_COMPLETED, DayOfWeek.MONDAY, UUID.randomUUID());
        assertThat(버전()).isEqualTo(1);
    }

    // 신규 요청의 대상 주와 확정 상태를 각각 검사
    @Test
    @DisplayName("확정 전 계획과 지난 대상 주의 완료 거부")
    void 확정_전_계획과_지난_대상_주의_완료_거부() {
        jdbc.update("UPDATE meal_plans SET status = 'DRAFT' WHERE id = ?", plan.getId());
        오류(ErrorCode.COOKING_PLAN_NOT_CONFIRMED, DayOfWeek.MONDAY, UUID.randomUUID());
        jdbc.update("UPDATE meal_plans SET status = 'CONFIRMED' WHERE id = ?", plan.getId());
        now.set(Instant.parse("2026-11-21T02:00:00Z"));
        오류(ErrorCode.MEALPLAN_WEEK_CHANGED, DayOfWeek.MONDAY, UUID.randomUUID());
        assertThat(기록_수()).isZero();
    }

    // 알려진 요일이라도 주말은 요청 필드 안내와 함께 거부
    @ParameterizedTest
    @EnumSource(value = DayOfWeek.class, names = {"SATURDAY", "SUNDAY"})
    @DisplayName("주말 요일의 완료 거부")
    void 주말_요일의_완료_거부(DayOfWeek day) {
        오류(ErrorCode.VALIDATION_ERROR, day, UUID.randomUUID());
        assertThat(기록_수()).isZero();
    }

    // 다른 계정에 속한 계획은 존재 여부를 노출하지 않고 거부
    @Test
    @DisplayName("사용자 소유가 아닌 계획의 완료 거부")
    void 사용자_소유가_아닌_계획의_완료_거부() {
        var error = assertThrows(BusinessException.class, () ->
                service.complete(user.getId(), session, Long.MAX_VALUE, DayOfWeek.MONDAY, UUID.randomUUID()));
        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.MEALPLAN_NOT_FOUND);
        var other = userRepository.saveAndFlush(new User(
                "other-cooking-" + UUID.randomUUID() + "@example.com", "test-hash", "다른계정", NOW
        ));
        try {
            jdbc.update("UPDATE meal_plans SET user_id = ? WHERE id = ?", other.getId(), plan.getId());
            오류(ErrorCode.MEALPLAN_NOT_FOUND, DayOfWeek.MONDAY, UUID.randomUUID());
            assertThat(기록_수()).isZero();
        } finally {
            jdbc.update("DELETE FROM users WHERE id = ?", other.getId());
        }
    }

    // 개 단위 소수 재료도 계산된 차감량만 저장하며 소비기한 보존
    @Test
    @DisplayName("소수 수량의 차감량과 실제 재고 감소량 일치")
    void 소수_수량의_차감량과_실제_재고_감소량_일치() {
        jdbc.update("""
                INSERT INTO meal_plan_menu_ingredients (meal_plan_menu_id, ingredient_id, quantity)
                SELECT m.id, ?, 0.2 FROM meal_plan_menus m JOIN meal_plan_days d ON d.id = m.meal_plan_day_id
                WHERE d.meal_plan_id = ? AND d.weekday = 'FRIDAY'
                """, ingredients.get("양배추").getId(), plan.getId());
        inventoryRepository.saveAndFlush(new InventoryItem(
                user,
                ingredients.get("양배추"),
                new BigDecimal("0.1"),
                EXPIRATION
        ));
        완료(DayOfWeek.FRIDAY, UUID.randomUUID());
        assertThat(보유량("양배추")).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT i.deducted_quantity FROM cooking_record_ingredients i
                JOIN cooking_records r ON r.id = i.cooking_record_id
                WHERE r.user_id = ? AND i.ingredient_id = ?
                """, BigDecimal.class, user.getId(), ingredients.get("양배추").getId()))
                .isEqualByComparingTo("0.1");
        assertThat(버전()).isEqualTo(1);
    }

    // 부분 산정과 미산정은 누락 정보와 함께 저장하고 음수 절약액도 유지
    @Test
    @DisplayName("부분 산정과 음수 절약액 및 미산정의 null 절약액")
    void 부분_산정과_음수_절약액_및_미산정의_null_절약액() {
        doReturn(new CostEstimate(
                new BigDecimal("13000"),
                CostEstimationStatus.PARTIAL,
                List.of(ingredients.get("간장").getId())
        ))
                .when(priceService).estimateRecipeCost(any());
        var partial = 완료(DayOfWeek.MONDAY, UUID.randomUUID());
        assertThat(partial.path("estimatedSavings").decimalValue()).isEqualByComparingTo("-1000");
        assertThat(partial.path("missingPriceIngredientIds").size()).isEqualTo(1);
        doReturn(new CostEstimate(
                BigDecimal.ZERO,
                CostEstimationStatus.UNAVAILABLE,
                List.of(ingredients.get("닭고기").getId())
        ))
                .when(priceService).estimateRecipeCost(any());
        var unavailable = 완료(DayOfWeek.FRIDAY, UUID.randomUUID());
        assertThat(unavailable.path("estimatedCost").decimalValue()).isZero();
        assertThat(unavailable.path("estimatedSavings").isNull()).isTrue();
    }

    // 요청 키 저장이 실패하면 앞선 기록과 재고, 버전을 함께 되돌린 뒤 재시도 허용
    @Test
    @DisplayName("요청 키 저장 실패 시 전체 롤백과 재시도")
    void 요청_키_저장_실패_시_전체_롤백과_재시도() {
        UUID key = UUID.randomUUID();
        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                doThrow(new IllegalStateException("테스트 저장 실패")).doCallRealMethod()
                        .when(idempotencyService).saveResponse(any(), any(), any(), any(), any()));
        assertThrows(IllegalStateException.class, () -> 완료(DayOfWeek.MONDAY, key));
        assertThat(보유량("닭고기")).isEqualByComparingTo("120");
        assertThat(버전()).isZero();
        assertThat(기록_수()).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM idempotency_keys WHERE user_id = ?",
                Long.class,
                user.getId()))
                .isZero();
        완료(DayOfWeek.MONDAY, key);
        assertThat(기록_수()).isEqualTo(1);
    }

    // 기록 저장 실패 시 이미 바꾼 재고와 사용자 버전도 원상 복구
    @Test
    @DisplayName("조리 기록 저장 실패 시 재고와 버전 롤백")
    void 조리_기록_저장_실패_시_재고와_버전_롤백() {
        doThrow(new IllegalStateException("테스트 기록 실패")).when(recordRepository).saveAndFlush(any());
        assertThrows(IllegalStateException.class, () -> 완료(DayOfWeek.MONDAY, UUID.randomUUID()));
        assertThat(보유량("닭고기")).isEqualByComparingTo("120");
        assertThat(보유량("김치")).isEqualByComparingTo("20");
        assertThat(기록_수()).isZero();
        assertThat(버전()).isZero();
    }

    // 다른 키의 동시 요청도 같은 사용자 락 안에서 중복 완료 여부 재확인
    @Test
    @DisplayName("다른 요청 키의 동시 완료 한 건 성공과 중복 거부")
    void 다른_요청_키의_동시_완료_한_건_성공과_중복_거부() throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        var barrier = new CyclicBarrier(2);
        Callable<String> request = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            try {
                완료(DayOfWeek.MONDAY, UUID.randomUUID());
                return "OK";
            } catch (BusinessException exception) {
                return exception.getErrorCode().name();
            }
        };
        try {
            var first = pool.submit(request);
            var second = pool.submit(request);
            assertThat(List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("OK", "COOKING_ALREADY_COMPLETED");
            assertThat(기록_수()).isEqualTo(1);
            assertThat(버전()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    // 사용자 락을 얻은 시각을 비용 조회 후에도 완료 시각과 대상 주의 공통 기준으로 유지
    @Test
    @DisplayName("처리 중 주 전환에도 단일 완료 기준 시각 유지")
    void 처리_중_주_전환에도_단일_완료_기준_시각_유지() {
        Instant friday = Instant.parse("2026-11-20T14:59:59Z");
        now.set(friday);
        doAnswer(invocation -> {
            now.set(friday.plusSeconds(2));
            return invocation.callRealMethod();
        }).when(priceService).estimateRecipeCost(any());
        var result = 완료(DayOfWeek.MONDAY, UUID.randomUUID());
        assertThat(result.path("completedAt").asText()).isEqualTo(friday.toString());
    }

    // 같은 키의 동시 요청은 사용자 락 뒤에서 이전 응답을 읽어 한 번만 반영
    @Test
    @DisplayName("같은 요청 키의 동시 완료 한 건 반영과 동일 응답")
    void 같은_요청_키의_동시_완료_한_건_반영과_동일_응답() throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        var barrier = new CyclicBarrier(2);
        UUID key = UUID.randomUUID();
        try {
            var first = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return service.complete(user.getId(), session, plan.getId(), DayOfWeek.MONDAY, key);
            });
            var second = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return service.complete(user.getId(), session, plan.getId(), DayOfWeek.MONDAY, key);
            });
            assertThat(first.get(20, TimeUnit.SECONDS)).isEqualTo(second.get(20, TimeUnit.SECONDS));
            assertThat(기록_수()).isEqualTo(1);
            assertThat(버전()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    // 먼저 종료된 세션의 완료 요청은 사용자 락 대기 후 재확인에서 거부
    @Test
    @DisplayName("세션 종료가 먼저 반영된 경우 완료 거부")
    void 세션_종료가_먼저_반영된_경우_완료_거부() throws Exception {
        var locked = new CountDownLatch(1);
        var attempted = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var logout = pool.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                userRepository.findByIdForUpdate(user.getId()).orElseThrow();
                tokenRepository.deleteByUserIdAndSessionId(user.getId(), session);
                locked.countDown();
                대기(release);
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            doAnswer(invocation -> {
                attempted.countDown();
                return mockingDetails(userRepository).getMockCreationSettings().getDefaultAnswer().answer(invocation);
            }).when(userRepository).findByIdForUpdate(anyLong());
            var completion = pool.submit(() -> assertThrows(
                    BusinessException.class,
                    () -> 완료(DayOfWeek.MONDAY, UUID.randomUUID())
            ));
            assertThat(attempted.await(10, TimeUnit.SECONDS)).isTrue();
            release.countDown();
            logout.get(20, TimeUnit.SECONDS);
            assertThat(completion.get(20, TimeUnit.SECONDS).getErrorCode()).isEqualTo(ErrorCode.AUTH_ACCESS_TOKEN_INVALID);
            assertThat(기록_수()).isZero();
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    // 완료 요청이 먼저 사용자 락과 세션 확인을 마치면 이후 로그아웃은 완료 커밋 뒤에 처리
    @Test
    @DisplayName("완료 처리 뒤 세션 종료 순서의 성공 유지")
    void 완료_처리_뒤_세션_종료_순서의_성공_유지() throws Exception {
        var pricing = new CountDownLatch(1);
        var logoutAttempted = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        doAnswer(invocation -> {
            pricing.countDown();
            대기(release);
            return invocation.callRealMethod();
        }).when(priceService).estimateRecipeCost(any());
        try {
            var completion = pool.submit(() -> 완료(DayOfWeek.MONDAY, UUID.randomUUID()));
            assertThat(pricing.await(10, TimeUnit.SECONDS)).isTrue();
            doAnswer(invocation -> {
                logoutAttempted.countDown();
                return mockingDetails(userRepository).getMockCreationSettings().getDefaultAnswer().answer(invocation);
            }).when(userRepository).findByIdForUpdate(anyLong());
            var logout = pool.submit(() -> authService.logout(user.getId(), session));
            assertThat(logoutAttempted.await(10, TimeUnit.SECONDS)).isTrue();
            release.countDown();
            assertThat(completion.get(20, TimeUnit.SECONDS).path("cookingRecordId").asLong()).isPositive();
            logout.get(20, TimeUnit.SECONDS);
            assertThat(기록_수()).isEqualTo(1);
            오류(ErrorCode.AUTH_ACCESS_TOKEN_INVALID, DayOfWeek.FRIDAY, UUID.randomUUID());
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    // 완료 공통 응답의 data만 추출
    private JsonNode 완료(DayOfWeek day, UUID key) {
        return mapper.readTree(service.complete(user.getId(), session, plan.getId(), day, key)).path("data");
    }

    // 서비스 오류 코드와 저장 전 거부 확인
    private void 오류(ErrorCode expected, DayOfWeek day, UUID key) {
        var error = assertThrows(BusinessException.class, () -> 완료(day, key));
        assertThat(error.getErrorCode()).isEqualTo(expected);
    }

    // 메뉴와 상비 반찬에 저장할 재료 필요량
    private MealPlanIngredient 양(String name, String quantity) {
        return new MealPlanIngredient(ingredients.get(name), new BigDecimal(quantity));
    }

    // 기존 조사 이력을 변경하지 않는 현재 날짜의 테스트 가격
    private void 가격(String name, String price, String base) {
        jdbc.update("""
                INSERT INTO price_histories (mapping_id, survey_date, fetched_at, price, base_quantity, base_unit, basis)
                VALUES ((SELECT id FROM price_mappings WHERE ingredient_id = ?), ?, ?, ?, ?, ?, ?)
                """,
                ingredients.get(name).getId(),
                WEEK.plusDays(2),
                Timestamp.from(NOW),
                new BigDecimal(price),
                new BigDecimal(base),
                ingredients.get(name).getUnit().name(),
                priceBasis
        );
    }

    // 실제 재고 행의 현재 수량 확인
    private BigDecimal 보유량(String name) {
        return jdbc.queryForObject("SELECT quantity FROM inventory_items WHERE user_id = ? AND ingredient_id = ?",
                BigDecimal.class, user.getId(), ingredients.get(name).getId());
    }

    // 실제 변경 시 한 번 증가한 사용자 재고 버전 확인
    private long 버전() {
        return jdbc.queryForObject("SELECT inventory_version FROM users WHERE id = ?", Long.class, user.getId());
    }

    // 현재 사용자의 완료 기록 수 확인
    private long 기록_수() {
        return jdbc.queryForObject("SELECT count(*) FROM cooking_records WHERE user_id = ?", Long.class, user.getId());
    }

    // 동시 처리 순서를 결정하고 대기 실패를 테스트 실패로 전파
    private void 대기(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }
}
