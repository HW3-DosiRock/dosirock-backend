package com.dosirock.mealplan.service;

import com.dosirock.auth.domain.RefreshToken;
import com.dosirock.auth.repository.RefreshTokenRepository;
import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.inventory.domain.InventoryItem;
import com.dosirock.inventory.repository.InventoryItemRepository;
import com.dosirock.mealplan.MealPlanTestData;
import com.dosirock.mealplan.domain.MealPlanStatus;
import com.dosirock.mealplan.domain.MealPlanUsageScope;
import com.dosirock.mealplan.dto.AiMealPlanDayRequest;
import com.dosirock.mealplan.dto.CreateMealPlanRequest;
import com.dosirock.mealplan.dto.MealPlanResponse;
import com.dosirock.mealplan.repository.MealPlanMenuRepository;
import com.dosirock.mealplan.repository.MealPlanRepository;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// 실제 DB의 생성 저장과 조회, 확정 및 동시 처리와 저장 전 상태 재확인 검증
@SpringBootTest
class MealPlanStorageServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-20T02:00:00Z");
    private static final LocalDate WEEK = LocalDate.of(2026, 11, 16);

    @Autowired
    private MealPlanService service;
    @Autowired
    private MealPlanStorageService storage;
    @Autowired
    private MealPlanUsageService usage;
    @Autowired
    private MealPlanRepository planRepository;
    @MockitoSpyBean
    private MealPlanMenuRepository menuRepository;
    @MockitoSpyBean
    private UserRepository userRepository;
    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private InventoryItemRepository inventoryRepository;
    @Autowired
    private RefreshTokenRepository tokenRepository;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @MockitoBean
    private AiMealPlanGenerationService generation;
    @MockitoBean
    private Clock clock;

    private final AtomicReference<Instant> now = new AtomicReference<>();
    private final List<Long> createdUsers = new ArrayList<>();
    private User user;
    private UUID session;

    // 실제 트랜잭션에서 조회할 계정과 세션 및 기본 재료 보유 준비
    @BeforeEach
    void 계정과_세션_및_재료_준비() {
        now.set(NOW);
        when(clock.instant()).thenAnswer(invocation -> now.get());
        user = 사용자();
        session = UUID.randomUUID();
        tokenRepository.saveAndFlush(new RefreshToken(
                user,
                UUID.randomUUID().toString().replace("-", "").repeat(2),
                session,
                NOW.plus(Duration.ofDays(14))
        ));
        inventoryRepository.saveAndFlush(new InventoryItem(user, 재료("소금")));
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return MealPlanTestData.result(invocation.getArgument(0));
        }).when(generation).generate(any());
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return MealPlanTestData.regenerated(invocation.getArgument(0));
        }).when(generation).regenerate(any(), any());
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return MealPlanTestData.regeneratedDay(invocation.getArgument(0));
        }).when(generation).generateDay(any());
    }

    // 생성한 계정만 삭제하고 연결된 계획과 이용 기록 정리
    @AfterEach
    void 테스트_계정_정리() {
        for (Long userId : createdUsers) {
            jdbc.update("DELETE FROM users WHERE id = ?", userId);
        }
    }

    // 계획 없음 조회의 날짜와 보유 상태 및 이용 횟수, 조회 중 기록 미생성 검증
    @Test
    @DisplayName("계획 없음과 기본 재료 보유의 조회")
    void 계획_없음과_기본_재료_보유의_조회() {
        var result = service.getCurrent(user.getId());

        assertThat(result.status()).isEqualTo(MealPlanStatus.NONE);
        assertThat(result.plan()).isNull();
        assertThat(result.hasInventory()).isTrue();
        assertThat(result.weekStartDate()).isEqualTo(WEEK);
        assertThat(result.defaultSelectedDate()).isEqualTo(LocalDate.of(2026, 11, 20));
        assertThat(result.remainingDailyCount()).isEqualTo(15);
        assertThat(planRepository.findByUserIdAndWeekStartDate(user.getId(), WEEK)).isEmpty();
        assertThat(service.getCurrent(사용자().getId()).hasInventory()).isFalse();
    }

    // 기본 재료만 있어도 생성하고 국과 조리 요리만 합산, 저장본과 추천 조건 재조회 검증
    @Test
    @DisplayName("기본 재료 보유의 생성과 조리 시간 합산 및 재조회")
    void 기본_재료_보유의_생성과_조리_시간_합산_및_재조회() {
        var request = new CreateMealPlanRequest(
                List.of(재료("양파").getId()),
                List.of(재료("김치").getId()),
                true
        );
        var created = service.create(user.getId(), session, request);
        var found = service.getCurrent(user.getId());

        assertThat(found).isEqualTo(created);
        assertThat(created.status()).isEqualTo(MealPlanStatus.DRAFT);
        assertThat(created.remainingDailyCount()).isEqualTo(14);
        assertThat(created.plan().mealPlanId()).isPositive();
        assertThat(created.plan().priorityIngredientIds()).isEqualTo(request.priorityIngredientIds());
        assertThat(created.plan().preferredIngredientIds()).isEqualTo(request.preferredIngredientIds());
        assertThat(created.plan().days()).hasSize(5);
        var monday = created.plan().days().get(0);
        assertThat(monday.totalCookMinutes()).isEqualTo(17);
        assertThat(monday.soup().menuId()).isPositive();
        assertThat(monday.dishes()).hasSize(1);
        assertThat(monday.readySides()).hasSize(1);
        assertThat(created.plan().days().get(1).totalCookMinutes()).isEqualTo(7);
        assertThat(userRepository.findById(user.getId()).orElseThrow().getInventoryVersion()).isZero();
        assertThat(inventoryRepository
                .findAllByUserIdOrderByIngredientCategoryAscIngredientDisplayOrderAsc(user.getId())
        ).hasSize(1);
    }

    // 대상 주 전환의 새 계획 미생성과 기존 계획 보관 및 사용자별 조회 검증
    @Test
    @DisplayName("주 전환의 계획 없음과 기존 계획 보관 및 사용자별 조회")
    void 주_전환의_계획_없음과_기존_계획_보관_및_사용자별_조회() {
        var created = service.create(user.getId(), session, 요청());
        assertThat(service.getCurrent(사용자().getId()).plan()).isNull();
        now.set(Instant.parse("2026-11-20T15:00:00Z"));

        var next = service.getCurrent(user.getId());

        assertThat(next.status()).isEqualTo(MealPlanStatus.NONE);
        assertThat(next.plan()).isNull();
        assertThat(next.weekStartDate()).isEqualTo(WEEK.plusWeeks(1));
        assertThat(next.defaultSelectedDate()).isEqualTo(WEEK.plusWeeks(1));
        assertThat(planRepository.findByUserIdAndWeekStartDate(user.getId(), WEEK.plusWeeks(1))).isEmpty();
        assertThat(planRepository.findByUserIdAndWeekStartDate(user.getId(), WEEK)
                .orElseThrow().getId()).isEqualTo(created.plan().mealPlanId());
    }

    // 생성 중 재고 변경이 있어도 입력 시점 버전을 유지하고 응답은 현재 보유 상태로 구성
    @Test
    @DisplayName("생성 중 재고 삭제 후 입력 버전 유지와 현재 보유 여부 반환")
    void 생성_중_재고_삭제_후_입력_버전_유지와_현재_보유_여부_반환() {
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                var locked = userRepository.findByIdForUpdate(user.getId()).orElseThrow();
                inventoryRepository.deleteAll(
                        inventoryRepository
                                .findAllByUserIdOrderByIngredientCategoryAscIngredientDisplayOrderAsc(user.getId())
                );
                locked.increaseInventoryVersion();
            });
            return MealPlanTestData.result(invocation.getArgument(0));
        }).when(generation).generate(any());

        var result = service.create(user.getId(), session, 요청());

        assertThat(result.hasInventory()).isFalse();
        assertThat(result.plan()).isNotNull();
        assertThat(service.getCurrent(user.getId()).plan()).isEqualTo(result.plan());
        assertThat(userRepository.findById(user.getId()).orElseThrow().getInventoryVersion()).isEqualTo(1);
        assertThat(planRepository.findByUserIdAndWeekStartDate(user.getId(), WEEK)
                .orElseThrow().getInventoryVersion()).isZero();
    }

    // AI 호출이 끝나기 전에 종료된 세션 또는 변경된 대상 주의 저장 차단
    @ParameterizedTest
    @ValueSource(strings = {"session", "expired", "week"})
    @DisplayName("AI 호출 중 세션 종료와 만료 및 대상 주 변경의 저장 거부")
    void AI_호출_중_세션_종료와_만료_및_대상_주_변경의_저장_거부(String change) {
        doAnswer(invocation -> {
            if (change.equals("session")) {
                jdbc.update("DELETE FROM refresh_tokens WHERE user_id = ?", user.getId());
            } else if (change.equals("expired")) {
                var token = tokenRepository.findByUserId(user.getId()).orElseThrow();
                token.rotate(token.getTokenHash(), NOW);
                tokenRepository.saveAndFlush(token);
            } else {
                now.set(Instant.parse("2026-11-20T15:00:00Z"));
            }
            return MealPlanTestData.result(invocation.getArgument(0));
        }).when(generation).generate(any());

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.create(user.getId(), session, 요청()));

        assertThat(exception.getErrorCode()).isEqualTo(change.equals("week")
                ? ErrorCode.MEALPLAN_WEEK_CHANGED
                : ErrorCode.AUTH_ACCESS_TOKEN_INVALID);
        assertThat(planRepository.findByUserIdAndWeekStartDate(user.getId(), WEEK)).isEmpty();
        assertThat(usage.findUsages(
                user.getId(),
                LocalDate.of(2026, 11, 20)
        ).get(MealPlanUsageScope.TOTAL).remainingCount()).isEqualTo(15);
    }

    // 생성 요청 시작 날짜보다 저장 성공 날짜를 기준으로 집계하고 대상 주는 동일하게 유지
    @Test
    @DisplayName("AI 호출 중 한국 자정 경과의 성공 날짜 집계")
    void AI_호출_중_한국_자정_경과의_성공_날짜_집계() {
        now.set(Instant.parse("2026-11-18T14:59:59Z"));
        doAnswer(invocation -> {
            now.set(Instant.parse("2026-11-18T15:00:00Z"));
            return MealPlanTestData.result(invocation.getArgument(0));
        }).when(generation).generate(any());

        var result = service.create(user.getId(), session, 요청());

        assertThat(result.defaultSelectedDate()).isEqualTo(LocalDate.of(2026, 11, 19));
        assertThat(usage.findUsages(
                user.getId(),
                LocalDate.of(2026, 11, 18)
        ).get(MealPlanUsageScope.TOTAL).remainingCount()).isEqualTo(15);
        assertThat(usage.findUsages(
                user.getId(),
                LocalDate.of(2026, 11, 19)
        ).get(MealPlanUsageScope.TOTAL).remainingCount()).isEqualTo(14);
    }

    // 생성 중 다른 성공 요청이 한도를 채우면 저장 직전 다시 거부
    @Test
    @DisplayName("AI 호출 이후 이용 한도 재확인")
    void AI_호출_이후_이용_한도_재확인() {
        doAnswer(invocation -> {
            한도_사용(15);
            return MealPlanTestData.result(invocation.getArgument(0));
        }).when(generation).generate(any());

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.create(user.getId(), session, 요청()));

        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.MEALPLAN_DAILY_LIMIT_EXCEEDED);
        assertThat(planRepository.findByUserIdAndWeekStartDate(user.getId(), WEEK)).isEmpty();
        assertThat(usage.findUsages(
                user.getId(),
                LocalDate.of(2026, 11, 20)
        ).get(MealPlanUsageScope.TOTAL).remainingCount()).isZero();
    }

    // 저장과 횟수 증가를 DB에 반영한 뒤 예외를 발생시켜 같은 트랜잭션의 전체 롤백 검증
    @ParameterizedTest
    @ValueSource(ints = {0, 3})
    @DisplayName("저장 실패 시 계획과 최초 또는 기존 이용 기록의 전체 롤백")
    void 저장_실패_시_계획과_최초_또는_기존_이용_기록의_전체_롤백(int used) {
        if (used > 0) {
            한도_사용(used);
        }
        doAnswer(invocation -> {
            entityManager.flush();
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM meal_plans WHERE user_id = ?",
                    Integer.class,
                    user.getId())
            ).isEqualTo(1);
            assertThat(jdbc.queryForObject(
                    "SELECT success_count FROM meal_plan_usage_counts WHERE user_id = ?",
                    Integer.class,
                    user.getId())
            ).isEqualTo(used + 1);
            throw new IllegalStateException("저장 후 실패");
        }).when(menuRepository).findAllWithIngredientsByMealPlanId(any());

        assertThrows(IllegalStateException.class, () -> service.create(user.getId(), session, 요청()));

        assertThat(planRepository.findByUserIdAndWeekStartDate(user.getId(), WEEK)).isEmpty();
        assertThat(usage.findUsages(
                user.getId(),
                LocalDate.of(2026, 11, 20)
        ).get(MealPlanUsageScope.TOTAL).remainingCount()).isEqualTo(15 - used);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM meal_plan_days d
                JOIN meal_plans p ON p.id = d.meal_plan_id WHERE p.user_id = ?
                """, Integer.class, user.getId())).isZero();
    }

    // 두 저장 요청이 사용자 행 락 앞에서 만난 뒤 실제 DB 락으로 직렬화되는지 검증
    @Test
    @DisplayName("동일 대상 주의 동시 저장 한 건 성공")
    void 동일_대상_주의_동시_저장_한_건_성공() throws Exception {
        var snapshot = storage.prepare(user.getId(), session, 요청());
        var result = MealPlanTestData.result(snapshot.input());
        CyclicBarrier barrier = new CyclicBarrier(2);
        doAnswer(invocation -> {
            barrier.await(5, TimeUnit.SECONDS);
            return 사용자_행_락_원본_조회(invocation);
        }).when(userRepository).findByIdForUpdate(user.getId());
        var executor = Executors.newFixedThreadPool(2);
        try {
            Callable<ErrorCode> save = () -> {
                try {
                    storage.save(user.getId(), session, snapshot, result);
                    return null;
                } catch (BusinessException exception) {
                    return exception.getErrorCode();
                }
            };
            var first = executor.submit(save);
            var second = executor.submit(save);
            assertThat(Arrays.asList(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(null, ErrorCode.MEALPLAN_ALREADY_EXISTS);
        } finally {
            executor.shutdownNow();
        }
        assertThat(usage.findUsages(
                user.getId(),
                LocalDate.of(2026, 11, 20)
        ).get(MealPlanUsageScope.TOTAL).remainingCount()).isEqualTo(14);
    }

    // 소유 계획만 확정하고 반복 요청에서 상태와 시간 및 재고와 횟수 유지
    @Test
    @DisplayName("본인 계획 확정과 반복 확정의 변경 없는 성공")
    void 본인_계획_확정과_반복_확정의_변경_없는_성공() {
        var created = service.create(user.getId(), session, 요청());
        Long id = created.plan().mealPlanId();
        service.confirm(user.getId(), session, id);
        Instant updated = planRepository.findById(id).orElseThrow().getUpdatedAt();

        service.confirm(user.getId(), session, id);

        assertThat(service.getCurrent(user.getId()).status()).isEqualTo(MealPlanStatus.CONFIRMED);
        assertThat(service.getCurrent(user.getId()).plan()).isEqualTo(created.plan());
        assertThat(planRepository.findById(id).orElseThrow().getUpdatedAt()).isEqualTo(updated);
        assertThat(service.getCurrent(user.getId()).remainingDailyCount()).isEqualTo(14);
        assertThat(inventoryRepository.existsAvailableByUserId(user.getId())).isTrue();
        BusinessException exception = assertThrows(BusinessException.class,
                () -> storage.confirm(사용자().getId(), session, id));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.AUTH_ACCESS_TOKEN_INVALID);
    }

    // AI 호출 전체를 이미 열린 DB 트랜잭션 안에서 실행하는 잘못된 호출 차단
    @Test
    @DisplayName("열린 트랜잭션에서 생성 흐름 호출 거부")
    void 열린_트랜잭션에서_생성_흐름_호출_거부() {
        assertThrows(IllegalTransactionStateException.class,
                () -> new TransactionTemplate(transactionManager).execute(status ->
                        service.create(user.getId(), session, 요청())));
        verifyNoInteractions(generation);
    }

    // 잘못된 입력과 재고 부재 및 이용 한도 초과는 유료 호출 전에 차단
    @ParameterizedTest
    @ValueSource(strings = {"empty", "limit", "duplicate", "unknown"})
    @DisplayName("생성 사전 조건 오류의 AI 호출 방지")
    void 생성_사전_조건_오류의_AI_호출_방지(String fault) {
        CreateMealPlanRequest request = 요청();
        if (fault.equals("empty")) {
            inventoryRepository.deleteAll(
                    inventoryRepository
                            .findAllByUserIdOrderByIngredientCategoryAscIngredientDisplayOrderAsc(user.getId())
            );
        } else if (fault.equals("limit")) {
            한도_사용(15);
        } else if (fault.equals("duplicate")) {
            request = new CreateMealPlanRequest(List.of(1L, 1L), List.of(), false);
        } else {
            request = new CreateMealPlanRequest(List.of(-1L), List.of(), false);
        }
        CreateMealPlanRequest invalid = request;

        assertThrows(BusinessException.class, () -> service.create(user.getId(), session, invalid));
        verifyNoInteractions(generation);
    }

    // 계획과 요일을 유지하면서 조건과 메뉴 및 기능별 횟수만 교체하는지 확인
    @Test
    @DisplayName("주간 계획 교체의 조건과 식별자 및 횟수 반영")
    void 주간_계획_교체의_조건과_식별자_및_횟수_반영() {
        var before = service.create(user.getId(), session, 요청());
        Long planId = before.plan().mealPlanId();
        List<Long> dayIds = jdbc.queryForList(
                "SELECT id FROM meal_plan_days WHERE meal_plan_id = ? ORDER BY id",
                Long.class,
                planId
        );
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            var locked = userRepository.findByIdForUpdate(user.getId()).orElseThrow();
            usage.increaseResuggestion(
                    locked,
                    LocalDate.of(2026, 11, 20),
                    MealPlanUsageScope.DAY_RESUGGESTION_MONDAY
            );
        });
        jdbc.update("UPDATE users SET inventory_version = 3 WHERE id = ?", user.getId());
        var request = new CreateMealPlanRequest(
                List.of(재료("양파").getId()),
                List.of(재료("김치").getId()),
                true
        );

        var changed = service.regenerate(user.getId(), session, planId, request);

        assertThat(changed.plan().mealPlanId()).isEqualTo(planId);
        assertThat(changed.plan().priorityIngredientIds()).isEqualTo(request.priorityIngredientIds());
        assertThat(changed.plan().preferredIngredientIds()).isEqualTo(request.preferredIngredientIds());
        assertThat(changed.plan().includeSoup()).isTrue();
        assertThat(changed.plan().days().get(0).totalCookMinutes()).isEqualTo(17);
        assertThat(changed.plan().days().get(0).remainingResuggestionCount()).isEqualTo(1);
        assertThat(changed.plan().days().get(1).remainingResuggestionCount()).isEqualTo(2);
        assertThat(changed.remainingDailyCount()).isEqualTo(12);
        assertThat(changed.remainingWeeklyResuggestionCount()).isEqualTo(1);
        assertThat(service.getCurrent(user.getId())).isEqualTo(changed);
        assertThat(jdbc.queryForList(
                "SELECT id FROM meal_plan_days WHERE meal_plan_id = ? ORDER BY id",
                Long.class,
                planId
        )).isEqualTo(dayIds);
        assertThat(menuRepository.findAllById(before.plan().days().stream()
                .map(day -> day.dishes().get(0).menuId())
                .toList())).isEmpty();
        assertThat(planRepository.findById(planId).orElseThrow().getInventoryVersion()).isEqualTo(3);
        assertThat(userRepository.findById(user.getId()).orElseThrow().getInventoryVersion()).isEqualTo(3);
        assertThat(inventoryRepository.existsAvailableByUserId(user.getId())).isTrue();
    }

    // 입력 확보와 저장 사이의 재고 변경을 생성 입력 버전과 구분
    @Test
    @DisplayName("다시 제안 입력 재고 버전 유지와 현재 보유 상태 반환")
    void 다시_제안_입력_재고_버전_유지와_현재_보유_상태_반환() {
        Long id = service.create(user.getId(), session, 요청()).plan().mealPlanId();
        var snapshot = storage.prepareRegeneration(user.getId(), session, id, 요청());
        jdbc.update("UPDATE users SET inventory_version = 7 WHERE id = ?", user.getId());
        jdbc.update("DELETE FROM inventory_items WHERE user_id = ?", user.getId());

        var changed = storage.saveRegeneration(
                user.getId(),
                session,
                id,
                snapshot,
                MealPlanTestData.regenerated(snapshot.input())
        );

        assertThat(changed.hasInventory()).isFalse();
        assertThat(changed.plan()).isNotNull();
        assertThat(planRepository.findById(id)
                .orElseThrow().getInventoryVersion()).isEqualTo(snapshot.inventoryVersion());
        assertThat(userRepository.findById(user.getId()).orElseThrow().getInventoryVersion()).isEqualTo(7);
    }

    // 2회 경계와 전체 제안 한도 및 보유 재료와 상태 오류는 외부 호출 전 거부
    @ParameterizedTest
    @ValueSource(strings = {"confirmed", "empty", "weekly", "total", "week", "duplicate", "unknown"})
    @DisplayName("주간 계획 다시 제안 사전 조건의 거부와 기존 계획 유지")
    void 주간_계획_다시_제안_사전_조건의_거부와_기존_계획_유지(String fault) {
        Long id = service.create(user.getId(), session, 요청()).plan().mealPlanId();
        CreateMealPlanRequest request = 요청();
        ErrorCode expected;
        switch (fault) {
            case "confirmed" -> {
                service.confirm(user.getId(), session, id);
                expected = ErrorCode.MEALPLAN_ALREADY_CONFIRMED;
            }
            case "empty" -> {
                jdbc.update("DELETE FROM inventory_items WHERE user_id = ?", user.getId());
                expected = ErrorCode.MEALPLAN_INVENTORY_EMPTY;
            }
            case "weekly" -> {
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    var locked = userRepository.findByIdForUpdate(user.getId()).orElseThrow();
                    usage.increaseResuggestion(
                            locked,
                            LocalDate.of(2026, 11, 20),
                            MealPlanUsageScope.WEEKLY_RESUGGESTION
                    );
                    usage.increaseResuggestion(
                            locked,
                            LocalDate.of(2026, 11, 20),
                            MealPlanUsageScope.WEEKLY_RESUGGESTION
                    );
                });
                expected = ErrorCode.MEALPLAN_RESUGGESTION_LIMIT_EXCEEDED;
            }
            case "total" -> {
                한도_사용(14);
                expected = ErrorCode.MEALPLAN_DAILY_LIMIT_EXCEEDED;
            }
            case "week" -> {
                now.set(Instant.parse("2026-11-20T15:00:00Z"));
                expected = ErrorCode.MEALPLAN_WEEK_CHANGED;
            }
            case "duplicate" -> {
                request = new CreateMealPlanRequest(List.of(1L, 1L), List.of(), false);
                expected = ErrorCode.VALIDATION_ERROR;
            }
            default -> {
                request = new CreateMealPlanRequest(List.of(-1L), List.of(), false);
                expected = ErrorCode.INGREDIENT_NOT_FOUND;
            }
        }
        var invalid = request;
        var before = service.getCurrent(user.getId());
        var exception = assertThrows(BusinessException.class,
                () -> service.regenerate(user.getId(), session, id, invalid));
        assertThat(exception.getErrorCode()).isEqualTo(expected);
        assertThat(service.getCurrent(user.getId())).isEqualTo(before);
        verify(generation, never()).regenerate(any(), any());
    }

    // AI 호출 후 사용자 상태와 이용 한도를 저장 직전에 다시 확인
    @ParameterizedTest
    @ValueSource(strings = {"session", "expired", "confirmed", "week", "weekly", "total"})
    @DisplayName("AI 처리 중 상태 변경의 다시 제안 저장 거부")
    void AI_처리_중_상태_변경의_다시_제안_저장_거부(String fault) {
        Long id = service.create(user.getId(), session, 요청()).plan().mealPlanId();
        var snapshot = storage.prepareRegeneration(user.getId(), session, id, 요청());
        ErrorCode expected;
        switch (fault) {
            case "session" -> {
                jdbc.update("DELETE FROM refresh_tokens WHERE user_id = ?", user.getId());
                expected = ErrorCode.AUTH_ACCESS_TOKEN_INVALID;
            }
            case "expired" -> {
                jdbc.update(
                        "UPDATE refresh_tokens SET expires_at = ? WHERE user_id = ?",
                        java.sql.Timestamp.from(NOW),
                        user.getId()
                );
                expected = ErrorCode.AUTH_ACCESS_TOKEN_INVALID;
            }
            case "confirmed" -> {
                service.confirm(user.getId(), session, id);
                expected = ErrorCode.MEALPLAN_ALREADY_CONFIRMED;
            }
            case "week" -> {
                now.set(Instant.parse("2026-11-20T15:00:00Z"));
                expected = ErrorCode.MEALPLAN_WEEK_CHANGED;
            }
            case "weekly" -> {
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    var locked = userRepository.findByIdForUpdate(user.getId()).orElseThrow();
                    usage.increaseResuggestion(
                            locked,
                            LocalDate.of(2026, 11, 20),
                            MealPlanUsageScope.WEEKLY_RESUGGESTION
                    );
                    usage.increaseResuggestion(
                            locked,
                            LocalDate.of(2026, 11, 20),
                            MealPlanUsageScope.WEEKLY_RESUGGESTION
                    );
                });
                expected = ErrorCode.MEALPLAN_RESUGGESTION_LIMIT_EXCEEDED;
            }
            default -> {
                한도_사용(14);
                expected = ErrorCode.MEALPLAN_DAILY_LIMIT_EXCEEDED;
            }
        }
        var before = service.getCurrent(user.getId());
        var exception = assertThrows(BusinessException.class,
                () -> storage.saveRegeneration(
                        user.getId(),
                        session,
                        id,
                        snapshot,
                        MealPlanTestData.regenerated(snapshot.input())
                ));
        assertThat(exception.getErrorCode()).isEqualTo(expected);
        assertThat(service.getCurrent(user.getId())).isEqualTo(before);
    }

    // 같은 입력을 확보한 두 요청은 사용자 락과 메뉴 ID 대조로 하나만 반영
    @Test
    @DisplayName("동시 다시 제안의 한 건 교체와 한 번 집계")
    void 동시_다시_제안의_한_건_교체와_한_번_집계() throws Exception {
        Long id = service.create(user.getId(), session, 요청()).plan().mealPlanId();
        var snapshot = storage.prepareRegeneration(user.getId(), session, id, 요청());
        var result = MealPlanTestData.regenerated(snapshot.input());
        CyclicBarrier barrier = new CyclicBarrier(2);
        doAnswer(invocation -> {
            barrier.await(5, TimeUnit.SECONDS);
            return 사용자_행_락_원본_조회(invocation);
        }).when(userRepository).findByIdForUpdate(user.getId());
        var executor = Executors.newFixedThreadPool(2);
        try {
            Callable<ErrorCode> save = () -> {
                try {
                    storage.saveRegeneration(user.getId(), session, id, snapshot, result);
                    return null;
                } catch (BusinessException exception) {
                    return exception.getErrorCode();
                }
            };
            var first = executor.submit(save);
            var second = executor.submit(save);
            assertThat(Arrays.asList(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(null, ErrorCode.MEALPLAN_CONCURRENTLY_MODIFIED);
        } finally {
            executor.shutdownNow();
        }
        assertThat(service.getCurrent(user.getId()).remainingWeeklyResuggestionCount()).isEqualTo(1);
        assertThat(service.getCurrent(user.getId()).remainingDailyCount()).isEqualTo(13);
    }

    // 기존 메뉴 삭제와 새 구성 및 횟수의 DB 반영 후 실패 시 전체 복구 확인
    @Test
    @DisplayName("다시 제안 저장 실패의 구성과 조건 및 횟수 전체 복구")
    void 다시_제안_저장_실패의_구성과_조건_및_횟수_전체_복구() {
        var before = service.create(user.getId(), session, 요청());
        Long id = before.plan().mealPlanId();
        var changedRequest = new CreateMealPlanRequest(
                List.of(재료("양파").getId()),
                List.of(),
                true
        );
        var snapshot = storage.prepareRegeneration(user.getId(), session, id, changedRequest);
        doAnswer(invocation -> {
            if (TransactionSynchronizationManager.isActualTransactionActive()
                    && jdbc.queryForObject(
                            "SELECT COUNT(*) FROM meal_plan_usage_counts WHERE user_id = ? AND scope = 'WEEKLY_RESUGGESTION'",
                            Integer.class,
                            user.getId()
                    ) > 0) {
                entityManager.flush();
                throw new IllegalStateException("교체 후 응답 실패");
            }
            return mockingDetails(menuRepository).getMockCreationSettings()
                    .getDefaultAnswer().answer(invocation);
        }).when(menuRepository).findAllWithIngredientsByMealPlanId(any());

        assertThrows(IllegalStateException.class,
                () -> storage.saveRegeneration(
                        user.getId(),
                        session,
                        id,
                        snapshot,
                        MealPlanTestData.regenerated(snapshot.input())
                ));
        assertThat(service.getCurrent(user.getId())).isEqualTo(before);
    }

    // 저장 날짜를 집계 기준으로 사용하고 한국 자정 뒤 새 한도 반환
    @Test
    @DisplayName("다시 제안의 자정 이후 저장과 새 날짜 집계")
    void 다시_제안의_자정_이후_저장과_새_날짜_집계() {
        now.set(Instant.parse("2026-11-19T14:59:00Z"));
        Long id = service.create(user.getId(), session, 요청()).plan().mealPlanId();
        var snapshot = storage.prepareRegeneration(user.getId(), session, id, 요청());
        now.set(Instant.parse("2026-11-19T15:00:00Z"));
        var changed = storage.saveRegeneration(
                user.getId(),
                session,
                id,
                snapshot,
                MealPlanTestData.regenerated(snapshot.input())
        );
        assertThat(changed.remainingWeeklyResuggestionCount()).isEqualTo(1);
        assertThat(changed.remainingDailyCount()).isEqualTo(14);
        assertThat(changed.resetsAt()).isEqualTo(Instant.parse("2026-11-20T15:00:00Z"));
    }

    // 월~금 각각의 교체에서 선택하지 않은 요일과 추천 조건 및 주간 횟수 유지
    @ParameterizedTest
    @EnumSource(value = DayOfWeek.class, names = {"MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY"})
    @DisplayName("요일별 교체의 다른 요일과 식별자 및 조건 유지")
    void 요일별_교체의_다른_요일과_식별자_및_조건_유지(DayOfWeek dayOfWeek) {
        var request = new CreateMealPlanRequest(
                List.of(재료("양파").getId()),
                List.of(재료("김치").getId()),
                true
        );
        var before = service.create(user.getId(), session, request);
        Long id = before.plan().mealPlanId();
        var dayIds = jdbc.queryForList(
                "SELECT id FROM meal_plan_days WHERE meal_plan_id = ? ORDER BY id",
                Long.class,
                id
        );
        jdbc.update("UPDATE users SET inventory_version = 3 WHERE id = ?", user.getId());

        var changed = service.regenerateDay(user.getId(), session, id, dayOfWeek);

        assertThat(changed.plan().mealPlanId()).isEqualTo(id);
        assertThat(changed.plan().priorityIngredientIds()).isEqualTo(request.priorityIngredientIds());
        assertThat(changed.plan().preferredIngredientIds()).isEqualTo(request.preferredIngredientIds());
        assertThat(changed.plan().includeSoup()).isTrue();
        assertThat(changed.remainingDailyCount()).isEqualTo(13);
        assertThat(changed.remainingWeeklyResuggestionCount()).isEqualTo(2);
        for (int index = 0; index < 5; index++) {
            var day = changed.plan().days().get(index);
            if (day.dayOfWeek() != dayOfWeek) {
                assertThat(day).isEqualTo(before.plan().days().get(index));
                continue;
            }
            assertThat(day.totalCookMinutes()).isEqualTo(18);
            assertThat(day.soup().name()).isEqualTo("교체 달걀국");
            assertThat(day.readySides().get(0).amount()).isEqualByComparingTo("30");
            assertThat(day.remainingResuggestionCount()).isEqualTo(1);
            var oldIds = 메뉴_ID(before.plan().days().get(index));
            assertThat(메뉴_ID(day)).doesNotContainAnyElementsOf(oldIds);
            assertThat(menuRepository.findAllById(oldIds)).isEmpty();
        }
        assertThat(jdbc.queryForList(
                "SELECT id FROM meal_plan_days WHERE meal_plan_id = ? ORDER BY id",
                Long.class,
                id
        )).isEqualTo(dayIds);
        assertThat(service.getCurrent(user.getId())).isEqualTo(changed);
        assertThat(planRepository.findById(id).orElseThrow().getInventoryVersion()).isEqualTo(3);
        assertThat(userRepository.findById(user.getId()).orElseThrow().getInventoryVersion()).isEqualTo(3);
        assertThat(inventoryRepository.existsAvailableByUserId(user.getId())).isTrue();
    }

    // 보유 상태가 AI 처리 중 달라져도 입력 시점 버전과 저장된 추천 조건 유지
    @Test
    @DisplayName("요일별 저장의 입력 재고 버전과 추천 조건 유지")
    void 요일별_저장의_입력_재고_버전과_추천_조건_유지() {
        var request = new CreateMealPlanRequest(
                List.of(재료("양파").getId()), List.of(재료("김치").getId()), true);
        var before = service.create(user.getId(), session, request);
        Long id = before.plan().mealPlanId();
        jdbc.update("UPDATE users SET inventory_version = 4 WHERE id = ?", user.getId());
        var snapshot = storage.prepareDayRegeneration(user.getId(), session, id, DayOfWeek.WEDNESDAY);
        jdbc.update("UPDATE users SET inventory_version = 7 WHERE id = ?", user.getId());
        jdbc.update("DELETE FROM inventory_items WHERE user_id = ?", user.getId());
        var input = new AiMealPlanDayRequest(snapshot.input(), snapshot.previousPlan(), DayOfWeek.WEDNESDAY);

        var changed = storage.saveDayRegeneration(
                user.getId(),
                session,
                id,
                DayOfWeek.WEDNESDAY,
                snapshot,
                MealPlanTestData.regeneratedDay(input)
        );

        assertThat(changed.hasInventory()).isFalse();
        assertThat(changed.plan().priorityIngredientIds()).isEqualTo(before.plan().priorityIngredientIds());
        assertThat(changed.plan().preferredIngredientIds()).isEqualTo(before.plan().preferredIngredientIds());
        assertThat(changed.plan().includeSoup()).isEqualTo(before.plan().includeSoup());
        assertThat(planRepository.findById(id).orElseThrow().getInventoryVersion()).isEqualTo(4);
        assertThat(userRepository.findById(user.getId()).orElseThrow().getInventoryVersion()).isEqualTo(7);
    }

    // 같은 요일 2회 제한은 다른 요일 및 주간 계획 다시 제안과 독립
    @Test
    @DisplayName("요일별 횟수 제한과 주간 계획 횟수의 독립 유지")
    void 요일별_횟수_제한과_주간_계획_횟수의_독립_유지() {
        Long id = service.create(user.getId(), session, 요청()).plan().mealPlanId();
        service.regenerateDay(user.getId(), session, id, DayOfWeek.MONDAY);
        var second = service.regenerateDay(user.getId(), session, id, DayOfWeek.MONDAY);
        assertThat(second.plan().days().get(0).remainingResuggestionCount()).isZero();
        var exception = assertThrows(BusinessException.class,
                () -> service.regenerateDay(user.getId(), session, id, DayOfWeek.MONDAY));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.MEALPLAN_RESUGGESTION_LIMIT_EXCEEDED);
        assertThat(exception.getMessage()).isEqualTo("오늘은 월요일 메뉴를 더 바꿀 수 없습니다. 내일 다시 이용해 주세요.");
        var tuesday = service.regenerateDay(user.getId(), session, id, DayOfWeek.TUESDAY);
        assertThat(tuesday.remainingDailyCount()).isEqualTo(11);
        assertThat(tuesday.remainingWeeklyResuggestionCount()).isEqualTo(2);
        assertThat(tuesday.plan().days().get(1).remainingResuggestionCount()).isEqualTo(1);
        assertThat(tuesday.plan().days().get(0)).isEqualTo(second.plan().days().get(0));
    }

    // 저장 직전의 세션과 주, 계획 상태 및 해당 요일과 전체 한도 재확인
    @ParameterizedTest
    @ValueSource(strings = {"session", "expired", "confirmed", "week", "day", "total"})
    @DisplayName("요일별 AI 처리 중 상태 변경의 저장 거부")
    void 요일별_AI_처리_중_상태_변경의_저장_거부(String fault) {
        Long id = service.create(user.getId(), session, 요청()).plan().mealPlanId();
        var snapshot = storage.prepareDayRegeneration(user.getId(), session, id, DayOfWeek.WEDNESDAY);
        ErrorCode expected;
        switch (fault) {
            case "session" -> {
                jdbc.update("DELETE FROM refresh_tokens WHERE user_id = ?", user.getId());
                expected = ErrorCode.AUTH_ACCESS_TOKEN_INVALID;
            }
            case "expired" -> {
                jdbc.update(
                        "UPDATE refresh_tokens SET expires_at = ? WHERE user_id = ?",
                        java.sql.Timestamp.from(NOW),
                        user.getId()
                );
                expected = ErrorCode.AUTH_ACCESS_TOKEN_INVALID;
            }
            case "confirmed" -> {
                service.confirm(user.getId(), session, id);
                expected = ErrorCode.MEALPLAN_ALREADY_CONFIRMED;
            }
            case "week" -> {
                now.set(Instant.parse("2026-11-20T15:00:00Z"));
                expected = ErrorCode.MEALPLAN_WEEK_CHANGED;
            }
            case "day" -> {
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    var locked = userRepository.findByIdForUpdate(user.getId()).orElseThrow();
                    usage.increaseResuggestion(
                            locked,
                            LocalDate.of(2026, 11, 20),
                            MealPlanUsageScope.DAY_RESUGGESTION_WEDNESDAY
                    );
                    usage.increaseResuggestion(
                            locked,
                            LocalDate.of(2026, 11, 20),
                            MealPlanUsageScope.DAY_RESUGGESTION_WEDNESDAY
                    );
                });
                expected = ErrorCode.MEALPLAN_RESUGGESTION_LIMIT_EXCEEDED;
            }
            default -> {
                한도_사용(14);
                expected = ErrorCode.MEALPLAN_DAILY_LIMIT_EXCEEDED;
            }
        }
        var before = service.getCurrent(user.getId());
        var input = new AiMealPlanDayRequest(snapshot.input(), snapshot.previousPlan(), DayOfWeek.WEDNESDAY);
        var exception = assertThrows(BusinessException.class,
                () -> storage.saveDayRegeneration(
                        user.getId(),
                        session,
                        id,
                        DayOfWeek.WEDNESDAY,
                        snapshot,
                        MealPlanTestData.regeneratedDay(input)
                ));
        assertThat(exception.getErrorCode()).isEqualTo(expected);
        assertThat(service.getCurrent(user.getId())).isEqualTo(before);
    }

    // 주말과 요일 누락은 AI 호출 전에 필드별 오류로 거부
    @ParameterizedTest
    @EnumSource(value = DayOfWeek.class, names = {"SATURDAY", "SUNDAY"})
    @DisplayName("요일별 입력의 주말 거부와 필드 안내")
    void 요일별_입력의_주말_거부와_필드_안내(DayOfWeek dayOfWeek) {
        var exception = assertThrows(BusinessException.class,
                () -> service.regenerateDay(user.getId(), session, 1L, dayOfWeek));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
        assertThat(exception.getDetails()).isEqualTo(Map.of("dayOfWeek", "월요일부터 금요일까지 선택해 주세요."));
        verifyNoInteractions(generation);
    }

    // 요일 누락이 주간 계획 전체 교체나 횟수 증가로 이어지지 않는지 확인
    @Test
    @DisplayName("요일별 저장의 요일 누락 거부와 기존 구성 유지")
    void 요일별_저장의_요일_누락_거부와_기존_구성_유지() {
        var before = service.create(user.getId(), session, 요청());
        Long id = before.plan().mealPlanId();
        var snapshot = storage.prepareDayRegeneration(user.getId(), session, id, DayOfWeek.WEDNESDAY);
        var input = new AiMealPlanDayRequest(snapshot.input(), snapshot.previousPlan(), DayOfWeek.WEDNESDAY);

        var exception = assertThrows(BusinessException.class, () -> storage.saveDayRegeneration(
                user.getId(),
                session,
                id,
                null,
                snapshot,
                MealPlanTestData.regeneratedDay(input)
        ));

        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
        assertThat(exception.getDetails()).isEqualTo(Map.of("dayOfWeek", "월요일부터 금요일까지 선택해 주세요."));
        assertThat(service.getCurrent(user.getId())).isEqualTo(before);
    }

    // 부적합한 상태의 요일별 요청은 유료 호출 전에 거부하고 기존 구성 유지
    @ParameterizedTest
    @ValueSource(strings = {"empty", "confirmed", "day", "total", "week"})
    @DisplayName("요일별 사전 조건 오류의 AI 호출 방지")
    void 요일별_사전_조건_오류의_AI_호출_방지(String fault) {
        Long id = service.create(user.getId(), session, 요청()).plan().mealPlanId();
        ErrorCode expected;
        switch (fault) {
            case "empty" -> {
                jdbc.update("DELETE FROM inventory_items WHERE user_id = ?", user.getId());
                expected = ErrorCode.MEALPLAN_INVENTORY_EMPTY;
            }
            case "confirmed" -> {
                service.confirm(user.getId(), session, id);
                expected = ErrorCode.MEALPLAN_ALREADY_CONFIRMED;
            }
            case "day" -> {
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    var locked = userRepository.findByIdForUpdate(user.getId()).orElseThrow();
                    usage.increaseResuggestion(
                            locked,
                            LocalDate.of(2026, 11, 20),
                            MealPlanUsageScope.DAY_RESUGGESTION_WEDNESDAY
                    );
                    usage.increaseResuggestion(
                            locked,
                            LocalDate.of(2026, 11, 20),
                            MealPlanUsageScope.DAY_RESUGGESTION_WEDNESDAY
                    );
                });
                expected = ErrorCode.MEALPLAN_RESUGGESTION_LIMIT_EXCEEDED;
            }
            case "total" -> {
                한도_사용(14);
                expected = ErrorCode.MEALPLAN_DAILY_LIMIT_EXCEEDED;
            }
            default -> {
                now.set(Instant.parse("2026-11-20T15:00:00Z"));
                expected = ErrorCode.MEALPLAN_WEEK_CHANGED;
            }
        }
        var before = service.getCurrent(user.getId());
        var exception = assertThrows(BusinessException.class,
                () -> service.regenerateDay(user.getId(), session, id, DayOfWeek.WEDNESDAY));
        assertThat(exception.getErrorCode()).isEqualTo(expected);
        assertThat(service.getCurrent(user.getId())).isEqualTo(before);
        verify(generation, never()).generateDay(any());
    }

    // 다른 요일 요청도 같은 이전 주간 구성을 바탕으로 시작했다면 하나만 반영
    @Test
    @DisplayName("서로 다른 요일의 동시 저장 중 한 건 반영")
    void 서로_다른_요일의_동시_저장_중_한_건_반영() throws Exception {
        Long id = service.create(user.getId(), session, 요청()).plan().mealPlanId();
        var snapshot = storage.prepareDayRegeneration(user.getId(), session, id, DayOfWeek.MONDAY);
        CyclicBarrier barrier = new CyclicBarrier(2);
        doAnswer(invocation -> {
            barrier.await(5, TimeUnit.SECONDS);
            return 사용자_행_락_원본_조회(invocation);
        }).when(userRepository).findByIdForUpdate(user.getId());
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> 요일별_저장_결과(id, DayOfWeek.MONDAY, snapshot));
            var second = executor.submit(() -> 요일별_저장_결과(id, DayOfWeek.TUESDAY, snapshot));
            assertThat(Arrays.asList(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(null, ErrorCode.MEALPLAN_CONCURRENTLY_MODIFIED);
        } finally {
            executor.shutdownNow();
        }
        var found = service.getCurrent(user.getId());
        assertThat(found.remainingDailyCount()).isEqualTo(13);
        assertThat(found.remainingWeeklyResuggestionCount()).isEqualTo(2);
        assertThat(found.plan().days().get(0).remainingResuggestionCount()
                + found.plan().days().get(1).remainingResuggestionCount()).isEqualTo(3);
    }

    // SQL 반영 이후 실패도 선택한 요일의 기존 메뉴 ID와 두 횟수 모두 복구
    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    @DisplayName("요일별 저장 실패의 원본 메뉴와 조건 및 횟수 복구")
    void 요일별_저장_실패의_원본_메뉴와_조건_및_횟수_복구(int used) {
        Long id = service.create(user.getId(), session, 요청()).plan().mealPlanId();
        if (used > 0) {
            service.regenerateDay(user.getId(), session, id, DayOfWeek.WEDNESDAY);
        }
        var before = service.getCurrent(user.getId());
        var snapshot = storage.prepareDayRegeneration(user.getId(), session, id, DayOfWeek.WEDNESDAY);
        var input = new AiMealPlanDayRequest(snapshot.input(), snapshot.previousPlan(), DayOfWeek.WEDNESDAY);
        doAnswer(invocation -> {
            int count = jdbc.queryForObject(
                    "SELECT COALESCE(SUM(success_count), 0) FROM meal_plan_usage_counts WHERE user_id = ? AND scope = 'DAY_RESUGGESTION_WEDNESDAY'",
                    Integer.class,
                    user.getId()
            );
            if (count > used) {
                entityManager.flush();
                assertThat(menuRepository.findAllById(메뉴_ID(before.plan().days().get(2)))).isEmpty();
                throw new IllegalStateException("요일별 교체 후 실패");
            }
            return mockingDetails(menuRepository).getMockCreationSettings().getDefaultAnswer().answer(invocation);
        }).when(menuRepository).findAllWithIngredientsByMealPlanId(any());

        assertThrows(IllegalStateException.class,
                () -> storage.saveDayRegeneration(
                        user.getId(),
                        session,
                        id,
                        DayOfWeek.WEDNESDAY,
                        snapshot,
                        MealPlanTestData.regeneratedDay(input)
                ));
        assertThat(service.getCurrent(user.getId())).isEqualTo(before);
    }

    // 날짜가 바뀐 뒤 성공하면 저장 날짜의 전체 제안과 요일별 횟수만 사용
    @Test
    @DisplayName("요일별 저장의 한국 자정 이후 새 날짜 집계")
    void 요일별_저장의_한국_자정_이후_새_날짜_집계() {
        now.set(Instant.parse("2026-11-19T14:59:00Z"));
        Long id = service.create(user.getId(), session, 요청()).plan().mealPlanId();
        var snapshot = storage.prepareDayRegeneration(user.getId(), session, id, DayOfWeek.WEDNESDAY);
        now.set(Instant.parse("2026-11-19T15:00:00Z"));
        var input = new AiMealPlanDayRequest(snapshot.input(), snapshot.previousPlan(), DayOfWeek.WEDNESDAY);
        var changed = storage.saveDayRegeneration(user.getId(),
                session,
                id,
                DayOfWeek.WEDNESDAY,
                snapshot,
                MealPlanTestData.regeneratedDay(input)
        );
        assertThat(changed.remainingDailyCount()).isEqualTo(14);
        assertThat(changed.remainingWeeklyResuggestionCount()).isEqualTo(2);
        assertThat(changed.plan().days().get(2).remainingResuggestionCount()).isEqualTo(1);
        assertThat(changed.resetsAt()).isEqualTo(Instant.parse("2026-11-20T15:00:00Z"));
    }

    // 완료 여부는 저장 기록으로 구분하고 미완료 요일과 이용 횟수 유지
    @Test
    @DisplayName("계획 응답의 완료와 미완료 요일 구분")
    void 계획_응답의_완료와_미완료_요일_구분() {
        var created = service.create(user.getId(), session, 요청());
        assertThat(created.plan().days()).allSatisfy(day -> assertThat(day.completed()).isFalse());
        Long dayId = jdbc.queryForObject(
                "SELECT id FROM meal_plan_days WHERE meal_plan_id = ? AND weekday = 'MONDAY'",
                Long.class, created.plan().mealPlanId());
        jdbc.update("""
                INSERT INTO cooking_records
                (user_id, meal_plan_day_id, plan_date, completed_at, servings,
                 estimated_cost, estimation_status, dining_out_cost, estimated_savings)
                VALUES (?, ?, ?, ?, 1, 0, 'COMPLETE', 12000, 12000)
                """, user.getId(), dayId, WEEK, java.sql.Timestamp.from(NOW));
        var found = service.getCurrent(user.getId());
        assertThat(found.plan().days().get(0).completed()).isTrue();
        assertThat(found.plan().days().subList(1, 5)).allSatisfy(day -> assertThat(day.completed()).isFalse());
        assertThat(found.remainingDailyCount()).isEqualTo(created.remainingDailyCount());
    }

    // 테스트의 동시 저장 예외를 공개 오류 코드로 수집
    private ErrorCode 요일별_저장_결과(
            Long id,
            DayOfWeek dayOfWeek,
            MealPlanStorageService.RegenerationSnapshot snapshot
    ) {
        try {
            var input = new AiMealPlanDayRequest(snapshot.input(), snapshot.previousPlan(), dayOfWeek);
            storage.saveDayRegeneration(
                    user.getId(),
                    session,
                    id,
                    dayOfWeek,
                    snapshot,
                    MealPlanTestData.regeneratedDay(input)
            );
            return null;
        } catch (BusinessException exception) {
            return exception.getErrorCode();
        }
    }

    // 국과 요리의 기존 메뉴 ID를 비교와 삭제 확인에 사용
    private List<Long> 메뉴_ID(MealPlanResponse.DayPlan day) {
        List<Long> ids = new ArrayList<>(day.dishes().stream().map(MealPlanResponse.Menu::menuId).toList());
        if (day.soup() != null) {
            ids.add(day.soup().menuId());
        }
        return ids;
    }

    // 실제 Spring Data 프록시의 행 락 조회로 위임
    private Object 사용자_행_락_원본_조회(InvocationOnMock invocation) throws Throwable {
        return mockingDetails(userRepository).getMockCreationSettings().getDefaultAnswer().answer(invocation);
    }

    // 사용자 락 안에서 집계 기준 날짜의 이용 횟수 준비
    private void 한도_사용(int count) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            var locked = userRepository.findByIdForUpdate(user.getId()).orElseThrow();
            for (int index = 0; index < count; index++) {
                usage.increaseTotal(locked, LocalDate.of(2026, 11, 20));
            }
        });
    }

    // 조건을 선택하지 않은 생성 요청
    private CreateMealPlanRequest 요청() {
        return new CreateMealPlanRequest(List.of(), List.of(), false);
    }

    // 직접 생성한 테스트 계정만 추적
    private User 사용자() {
        User created = userRepository.saveAndFlush(new User(
                "mealplan-store-" + UUID.randomUUID() + "@example.com",
                "encoded-password",
                "계획테스트",
                NOW
        ));
        createdUsers.add(created.getId());
        return created;
    }

    // 공통 초기 재료의 기준 정보 조회
    private Ingredient 재료(String name) {
        return ingredientRepository.findAll().stream()
                .filter(item -> item.getName().equals(name))
                .findFirst()
                .orElseThrow();
    }
}
