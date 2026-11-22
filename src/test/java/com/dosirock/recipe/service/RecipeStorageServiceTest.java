package com.dosirock.recipe.service;

import com.dosirock.auth.domain.RefreshToken;
import com.dosirock.auth.repository.RefreshTokenRepository;
import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.inventory.domain.InventoryItem;
import com.dosirock.inventory.repository.InventoryItemRepository;
import com.dosirock.mealplan.domain.MealPlan;
import com.dosirock.mealplan.domain.MealPlanDay;
import com.dosirock.mealplan.domain.MealPlanDayType;
import com.dosirock.mealplan.domain.MealPlanIngredient;
import com.dosirock.mealplan.domain.MealPlanMenu;
import com.dosirock.mealplan.repository.MealPlanRepository;
import com.dosirock.mealplan.repository.MealPlanMenuRepository;
import com.dosirock.price.domain.CostEstimationStatus;
import com.dosirock.price.service.PriceService;
import com.dosirock.recipe.dto.AiRecipeRequest;
import com.dosirock.recipe.dto.AiRecipeResponse;
import com.dosirock.recipe.dto.RecipeResponse;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import com.dosirock.user.service.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// 실제 PostgreSQL에서 레시피 저장과 재사용, 재고 배분 및 저장 전 재확인과 롤백 검증
@SpringBootTest
class RecipeStorageServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-21T02:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 21);
    @Autowired
    private RecipeService service;
    @Autowired
    private RecipeStorageService storage;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private RefreshTokenRepository tokenRepository;
    @Autowired
    private MealPlanRepository planRepository;
    @Autowired
    private MealPlanMenuRepository menuRepository;
    @Autowired
    private UserService userService;
    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private InventoryItemRepository inventoryRepository;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @MockitoBean
    private AiRecipeGenerationService generation;
    @MockitoBean
    private Clock clock;
    @MockitoSpyBean
    private PriceService priceService;

    private final List<Long> users = new ArrayList<>();
    private final String priceBasis = "recipe-test-" + UUID.randomUUID();
    private User user;
    private UUID session;
    private MealPlan plan;
    private MealPlanMenu soup;
    private MealPlanMenu menu;
    private Map<String, Ingredient> ingredients;

    // 재고 배분 검증을 위한 월요일 국과 요리, 금요일 메뉴 및 보유 재료 준비
    @BeforeEach
    void 사용자와_세션_및_주간_사용량_준비() {
        when(clock.instant()).thenReturn(NOW);
        user = 사용자();
        session = 세션(user);
        ingredients = ingredientRepository.findAll().stream()
                .collect(Collectors.toMap(Ingredient::getName, item -> item));
        plan = new MealPlan(
                user,
                LocalDate.of(2026, 11, 16),
                false,
                0,
                Set.of(),
                Set.of()
        );
        var monday = new MealPlanDay(
                plan,
                DayOfWeek.MONDAY,
                MealPlanDayType.SOUP,
                List.of(양("김치", "30"))
        );
        plan.addDay(monday);
        soup = new MealPlanMenu(
                monday,
                "닭고기국",
                10,
                true,
                0,
                List.of(양("닭고기", "100"), 양("간장", "10"))
        );
        monday.addMenu(soup);
        monday.addMenu(new MealPlanMenu(
                monday,
                "닭고기볶음",
                10,
                false,
                1,
                List.of(양("닭고기", "50"))
        ));
        var friday = new MealPlanDay(plan, DayOfWeek.FRIDAY, MealPlanDayType.ONE, List.of());
        plan.addDay(friday);
        menu = new MealPlanMenu(
                friday,
                "닭고기조림",
                10,
                false,
                0,
                List.of(양("닭고기", "120"), 양("간장", "10"), 양("깨", "2"))
        );
        friday.addMenu(menu);
        planRepository.saveAndFlush(plan);
        inventoryRepository.saveAndFlush(new InventoryItem(
                user,
                ingredients.get("닭고기"),
                new BigDecimal("200"),
                TODAY.plusDays(3)
        ));
        inventoryRepository.saveAndFlush(new InventoryItem(user, ingredients.get("간장")));
        when(generation.generate(any())).thenAnswer(invocation -> 응답(invocation.getArgument(0)));
    }

    // 테스트에서 만든 가격과 계정을 제거하고 연쇄 삭제로 계획과 레시피 정리
    @AfterEach
    void 테스트_데이터_정리() {
        jdbc.update("DELETE FROM price_histories WHERE basis = ?", priceBasis);
        users.forEach(id -> jdbc.update("DELETE FROM users WHERE id = ?", id));
    }

    // 첫 생성 이후 조리 단계는 재사용하고 재고와 가격 변경만 응답에 반영
    @Test
    @DisplayName("최초 저장과 재조회 및 현재 재고와 가격 갱신")
    void 최초_저장과_재조회_및_현재_재고와_가격_갱신() {
        가격("닭고기", "1000", "100");
        가격("간장", "1800", "100");
        가격("깨", "1000", "100");

        var created = service.getOrCreate(user.getId(), session, menu.getId());

        assertThat(created.created()).isTrue();
        assertThat(created.response().estimatedCost()).isEqualByComparingTo("1400");
        assertThat(created.response().estimationStatus()).isEqualTo(CostEstimationStatus.COMPLETE);
        assertThat(재료(created.response(), "닭고기").quantity()).isEqualByComparingTo("120");
        assertThat(재료(created.response(), "닭고기").availableQuantity()).isEqualByComparingTo("50");
        assertThat(재료(created.response(), "닭고기").shortageQuantity()).isEqualByComparingTo("70");
        assertThat(재료(created.response(), "간장").measurementHint()).isEqualTo("2작은술(10ml)");
        assertThat(재료(created.response(), "깨").measurementHint()).isNull();
        assertThat(재료(created.response(), "깨").shortageQuantity()).isEqualByComparingTo("2");

        jdbc.update("UPDATE inventory_items SET quantity = 300 WHERE user_id = ? AND ingredient_id = ?",
                user.getId(), ingredients.get("닭고기").getId());
        jdbc.update("UPDATE price_histories SET price = 2000 WHERE basis = ? AND mapping_id = (SELECT id FROM price_mappings WHERE ingredient_id = ?)",
                priceBasis, ingredients.get("닭고기").getId());
        var saved = service.getOrCreate(user.getId(), session, menu.getId());

        assertThat(saved.created()).isFalse();
        assertThat(saved.response().steps()).isEqualTo(created.response().steps());
        assertThat(saved.response().estimatedCost()).isEqualByComparingTo("2600");
        assertThat(재료(saved.response(), "닭고기").shortageQuantity()).isEqualByComparingTo("0");
        verify(generation).generate(any());
    }

    // 기본 재료 보유를 지워도 저장된 조리법은 유지하고 부족량만 다시 계산
    @Test
    @DisplayName("냉장고를 비운 뒤 저장본 유지와 기본 재료 부족량 갱신")
    void 냉장고를_비운_뒤_저장본_유지와_기본_재료_부족량_갱신() {
        var created = service.getOrCreate(user.getId(), session, menu.getId());
        jdbc.update("DELETE FROM inventory_items WHERE user_id = ?", user.getId());

        var saved = service.getOrCreate(user.getId(), session, menu.getId()).response();

        assertThat(saved.steps()).isEqualTo(created.response().steps());
        assertThat(재료(saved, "간장").availableQuantity()).isEqualByComparingTo("0");
        assertThat(재료(saved, "간장").shortageQuantity()).isEqualByComparingTo("10");
        assertThat(재료(saved, "닭고기").shortageQuantity()).isEqualByComparingTo("120");
    }

    // 같은 요일의 국을 먼저 배분하고 앞선 요일의 상비 반찬 사용량도 반영
    @Test
    @DisplayName("같은 요일의 국 우선 배분과 상비 반찬 사용량 반영")
    void 같은_요일의_국_우선_배분과_상비_반찬_사용량_반영() {
        jdbc.update("UPDATE inventory_items SET quantity = 125 WHERE user_id = ? AND ingredient_id = ?",
                user.getId(), ingredients.get("닭고기").getId());
        long mondayMenuId = jdbc.queryForObject("""
                SELECT m.id FROM meal_plan_menus m JOIN meal_plan_days d ON d.id = m.meal_plan_day_id
                WHERE d.meal_plan_id = ? AND m.name = '닭고기볶음'
                """, Long.class, plan.getId());
        var monday = service.getOrCreate(user.getId(), session, mondayMenuId).response();
        assertThat(재료(monday, "닭고기").availableQuantity()).isEqualByComparingTo("25");
        assertThat(재료(monday, "닭고기").shortageQuantity()).isEqualByComparingTo("25");

        inventoryRepository.saveAndFlush(new InventoryItem(
                user,
                ingredients.get("김치"),
                new BigDecimal("50"),
                TODAY.plusDays(3)
        ));
        jdbc.update("INSERT INTO meal_plan_menu_ingredients (meal_plan_menu_id, ingredient_id, quantity) VALUES (?, ?, ?)",
                menu.getId(), ingredients.get("김치").getId(), new BigDecimal("40"));
        var friday = service.getOrCreate(user.getId(), session, menu.getId()).response();
        assertThat(재료(friday, "김치").availableQuantity()).isEqualByComparingTo("20");
        assertThat(재료(friday, "김치").shortageQuantity()).isEqualByComparingTo("20");
    }

    // 선택 메뉴가 유지돼도 앞선 요일 구성이 달라지면 저장본의 배분 정보는 갱신
    @Test
    @DisplayName("앞선 구성 변경 후 조리 단계 유지와 부족량 갱신")
    void 앞선_구성_변경_후_조리_단계_유지와_부족량_갱신() {
        var created = service.getOrCreate(user.getId(), session, menu.getId()).response();
        jdbc.update("UPDATE meal_plan_menu_ingredients SET quantity = 200 WHERE meal_plan_menu_id = ? AND ingredient_id = ?",
                soup.getId(), ingredients.get("닭고기").getId());

        var saved = service.getOrCreate(user.getId(), session, menu.getId()).response();

        assertThat(saved.steps()).isEqualTo(created.steps());
        assertThat(재료(saved, "닭고기").availableQuantity()).isEqualByComparingTo("0");
        assertThat(재료(saved, "닭고기").shortageQuantity()).isEqualByComparingTo("120");
        verify(generation).generate(any());
    }

    // 확정 전후 국과 요리를 허용하고 메뉴 단위의 저장본을 분리
    @Test
    @DisplayName("확정 전후 국과 조리 요리의 독립 생성")
    void 확정_전후_국과_조리_요리의_독립_생성() {
        assertThat(service.getOrCreate(user.getId(), session, soup.getId()).created()).isTrue();
        jdbc.update("UPDATE meal_plans SET status = 'CONFIRMED' WHERE id = ?", plan.getId());

        assertThat(service.getOrCreate(user.getId(), session, menu.getId()).created()).isTrue();
        assertThat(service.getOrCreate(user.getId(), session, soup.getId()).created()).isFalse();
    }

    // 다른 계정과 없는 메뉴의 접근은 AI 호출 전에 동일한 오류로 거부
    @Test
    @DisplayName("다른 계정과 없는 메뉴의 조회 거부")
    void 다른_계정과_없는_메뉴의_조회_거부() {
        User other = 사용자();
        UUID otherSession = 세션(other);

        assertThat(assertThrows(BusinessException.class,
                () -> service.getOrCreate(other.getId(), otherSession, menu.getId())).getErrorCode())
                .isEqualTo(ErrorCode.MEALPLAN_MENU_NOT_FOUND);
        assertThat(assertThrows(BusinessException.class,
                () -> service.getOrCreate(user.getId(), session, Long.MAX_VALUE)).getErrorCode())
                .isEqualTo(ErrorCode.MEALPLAN_MENU_NOT_FOUND);
        verify(generation, never()).generate(any());
    }

    // AI를 호출할 때 사용자 락과 DB 트랜잭션이 종료되고 세션 종료를 저장 전에 거부
    @Test
    @DisplayName("AI 호출 중 트랜잭션 부재와 종료된 세션의 저장 거부")
    void AI_호출_중_트랜잭션_부재와_종료된_세션의_저장_거부() {
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            jdbc.update("DELETE FROM refresh_tokens WHERE user_id = ?", user.getId());
            return 응답(invocation.getArgument(0));
        }).when(generation).generate(any());

        assertThat(assertThrows(BusinessException.class,
                () -> service.getOrCreate(user.getId(), session, menu.getId())).getErrorCode())
                .isEqualTo(ErrorCode.AUTH_ACCESS_TOKEN_INVALID);
        assertThat(레시피_수()).isZero();
    }

    // 생성 중 메뉴가 교체돼 삭제되면 새 조리법을 보관하지 않음
    @Test
    @DisplayName("AI 호출 중 삭제된 메뉴의 저장 거부")
    void AI_호출_중_삭제된_메뉴의_저장_거부() {
        doAnswer(invocation -> {
            jdbc.update("DELETE FROM meal_plan_menus WHERE id = ?", menu.getId());
            return 응답(invocation.getArgument(0));
        }).when(generation).generate(any());

        assertThat(assertThrows(BusinessException.class,
                () -> service.getOrCreate(user.getId(), session, menu.getId())).getErrorCode())
                .isEqualTo(ErrorCode.MEALPLAN_MENU_NOT_FOUND);
        assertThat(레시피_수()).isZero();
    }

    // 응답 구성에서 실패하더라도 레시피와 조리 단계는 함께 롤백되고 재시도 가능
    @Test
    @DisplayName("저장 후 실패의 전체 롤백과 재시도")
    void 저장_후_실패의_전체_롤백과_재시도() {
        doThrow(new IllegalStateException("가격 조회 실패")).doCallRealMethod()
                .when(priceService).estimateRecipeCost(any());

        assertThrows(IllegalStateException.class, () -> service.getOrCreate(user.getId(), session, menu.getId()));

        assertThat(레시피_수()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM recipe_steps", Long.class)).isZero();
        assertThat(service.getOrCreate(user.getId(), session, menu.getId()).created()).isTrue();
    }

    // 동시 저장 요청 중 한 건만 저장하고 나머지는 저장된 레시피 재사용
    @Test
    @DisplayName("동시 저장의 중복 방지와 먼저 저장한 결과 재사용")
    void 동시_저장의_중복_방지와_먼저_저장한_결과_재사용() throws Exception {
        var input = storage.prepare(user.getId(), session, menu.getId()).input();
        var result = 응답(input);
        var barrier = new CyclicBarrier(2);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return storage.save(user.getId(), session, menu.getId(), result);
            });
            var second = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return storage.save(user.getId(), session, menu.getId(), result);
            });
            assertThat(List.of(
                    first.get(10, TimeUnit.SECONDS).created(),
                    second.get(10, TimeUnit.SECONDS).created())
            ).containsExactlyInAnyOrder(true, false);
            assertThat(레시피_수()).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    // 메뉴 교체로 기존 메뉴가 삭제되면 연결된 레시피와 조리 단계도 함께 삭제
    @Test
    @DisplayName("다시 제안의 메뉴 교체와 레시피 연쇄 삭제")
    void 다시_제안의_메뉴_교체와_레시피_연쇄_삭제() {
        service.getOrCreate(user.getId(), session, menu.getId());
        Long recipeId = jdbc.queryForObject("SELECT id FROM recipes WHERE meal_plan_menu_id = ?", Long.class, menu.getId());
        var stepIds = jdbc.queryForList("SELECT id FROM recipe_steps WHERE recipe_id = ?", Long.class, recipeId);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            userService.lockCurrentSessionUser(user.getId(), session);
            var day = menuRepository.findWithIngredientsByIdAndUserId(menu.getId(), user.getId()).orElseThrow().getDay();
            day.replaceContents(MealPlanDayType.ONE, List.of());
            menuRepository.flush();
            day.addMenu(new MealPlanMenu(
                    day,
                    "새 닭고기조림",
                    10,
                    false,
                    0,
                    List.of(양("닭고기", "100"))
            ));
        });

        assertThat(레시피_수()).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM recipe_steps WHERE recipe_id = ?",
                Long.class, recipeId)
        ).isZero();
        for (Long stepId : stepIds) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM recipe_step_ingredients WHERE recipe_step_id = ?", Long.class, stepId))
                    .isZero();
        }
    }

    // 같은 저장본에 대해 가격 누락 범위를 바꿔 부분 산정과 미산정을 확인하고 이력 복원
    @Test
    @DisplayName("가격 일부와 전체 누락의 산정 상태 갱신")
    void 가격_일부와_전체_누락의_산정_상태_갱신() {
        var created = service.getOrCreate(user.getId(), session, menu.getId()).response();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            try {
                jdbc.update("""
                        DELETE FROM price_histories WHERE mapping_id IN
                        (SELECT id FROM price_mappings WHERE ingredient_id IN (?, ?, ?))
                        """, ingredients.get("닭고기").getId(), ingredients.get("간장").getId(), ingredients.get("깨").getId());
                가격("닭고기", "1000", "100");
                var partial = storage.findSaved(user.getId(), session, menu.getId()).orElseThrow();
                assertThat(partial.estimationStatus()).isEqualTo(CostEstimationStatus.PARTIAL);
                assertThat(partial.estimatedCost()).isEqualByComparingTo("1200");
                assertThat(partial.missingPriceIngredientIds()).containsExactlyInAnyOrder(
                        ingredients.get("간장").getId(), ingredients.get("깨").getId());
                jdbc.update("DELETE FROM price_histories WHERE basis = ?", priceBasis);
                var unavailable = storage.findSaved(user.getId(), session, menu.getId()).orElseThrow();
                assertThat(unavailable.estimationStatus()).isEqualTo(CostEstimationStatus.UNAVAILABLE);
                assertThat(unavailable.estimatedCost()).isEqualByComparingTo("0");
                assertThat(unavailable.missingPriceIngredientIds()).hasSize(3);
                assertThat(unavailable.steps()).isEqualTo(created.steps());
            } finally {
                status.setRollbackOnly();
            }
        });
    }

    // 조회와 생성은 계획 상태와 재고 버전, 실제 재고 및 이용 횟수를 변경하지 않음
    @Test
    @DisplayName("레시피 처리 전후 계획과 재고 및 이용 횟수 미변경")
    void 레시피_처리_전후_계획과_재고_및_이용_횟수_미변경() {
        var inventory = jdbc.queryForList("SELECT * FROM inventory_items WHERE user_id = ? ORDER BY id", user.getId());
        var version = jdbc.queryForObject("SELECT inventory_version FROM users WHERE id = ?", Long.class, user.getId());
        service.getOrCreate(user.getId(), session, menu.getId());
        service.getOrCreate(user.getId(), session, menu.getId());

        assertThat(jdbc.queryForList("SELECT * FROM inventory_items WHERE user_id = ? ORDER BY id", user.getId()))
                .isEqualTo(inventory);
        assertThat(jdbc.queryForObject("SELECT inventory_version FROM users WHERE id = ?", Long.class, user.getId()))
                .isEqualTo(version);
        assertThat(jdbc.queryForObject("SELECT status FROM meal_plans WHERE id = ?", String.class, plan.getId()))
                .isEqualTo("DRAFT");
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM meal_plan_usage_counts WHERE user_id = ?",
                Long.class,
                user.getId())
        ).isZero();
    }

    // 완료 전후 뒤 요일의 배분량은 같고 저장된 조리 단계는 재사용
    @Test
    @DisplayName("완료 요일 제외 후 뒤 요일의 중복 배분 방지")
    void 완료_요일_제외_후_뒤_요일의_중복_배분_방지() {
        var before = service.getOrCreate(user.getId(), session, menu.getId()).response();
        완료_표시(soup.getDay().getId());
        jdbc.update("UPDATE inventory_items SET quantity = 50 WHERE user_id = ? AND ingredient_id = ?",
                user.getId(), ingredients.get("닭고기").getId());

        var after = service.getOrCreate(user.getId(), session, menu.getId()).response();

        assertThat(재료(after, "닭고기").availableQuantity()).isEqualByComparingTo("50");
        assertThat(재료(after, "닭고기").shortageQuantity()).isEqualByComparingTo("70");
        assertThat(after.steps()).isEqualTo(before.steps());
        verify(generation).generate(any());
    }

    // 완료 여부가 현재 재고의 의미를 바꾸지 않도록 같은 요일의 앞선 사용량도 제외
    @Test
    @DisplayName("완료 메뉴의 현재 재고 기준 계산과 같은 요일 중복 배분 제외")
    void 완료_메뉴의_현재_재고_기준_계산과_같은_요일_중복_배분_제외() {
        Long dishId = jdbc.queryForObject(
                "SELECT id FROM meal_plan_menus WHERE meal_plan_day_id = ? AND soup = false",
                Long.class, soup.getDay().getId());
        var before = service.getOrCreate(user.getId(), session, dishId).response();
        완료_표시(soup.getDay().getId());
        jdbc.update("UPDATE inventory_items SET quantity = 20 WHERE user_id = ? AND ingredient_id = ?",
                user.getId(), ingredients.get("닭고기").getId());
        var after = service.getOrCreate(user.getId(), session, dishId).response();
        assertThat(재료(after, "닭고기").availableQuantity()).isEqualByComparingTo("20");
        assertThat(재료(after, "닭고기").shortageQuantity()).isEqualByComparingTo("30");
        assertThat(after.steps()).isEqualTo(before.steps());
        verify(generation).generate(any());
    }

    // 조회 제외 검증용 완료 기록, 실제 차감과 기록의 일치는 CookingServiceTest에서 검증
    private void 완료_표시(Long dayId) {
        jdbc.update("""
                INSERT INTO cooking_records
                (user_id, meal_plan_day_id, plan_date, completed_at, servings,
                 estimated_cost, estimation_status, dining_out_cost, estimated_savings)
                VALUES (?, ?, ?, ?, 1, 0, 'COMPLETE', 12000, 12000)
                """, user.getId(), dayId, plan.getWeekStartDate(), Timestamp.from(NOW));
    }

    // 실제 재료 ID를 유지하는 비과금 조리법 응답
    private AiRecipeResponse 응답(AiRecipeRequest input) {
        return new AiRecipeResponse(AiRecipeResponse.Status.OK, null, List.of(
                new AiRecipeResponse.Step(
                        "입력 재료를 조리한다.",
                        input.ingredients().stream().map(item -> item.ingredientId()).toList()
                ),
                new AiRecipeResponse.Step("잠시 뜸을 들인다.", List.of())
        ));
    }

    // 계정별 테스트 행 정리 대상 등록
    private User 사용자() {
        User created = userRepository.saveAndFlush(new User(
                "recipe-storage-" + UUID.randomUUID() + "@example.com",
                "encoded-password",
                "레시피테스트",
                NOW
        ));
        users.add(created.getId());
        return created;
    }

    // 실제 세션 조회를 통과할 유효한 Refresh 토큰 저장
    private UUID 세션(User target) {
        UUID id = UUID.randomUUID();
        tokenRepository.saveAndFlush(new RefreshToken(
                target,
                UUID.randomUUID().toString().replace("-", "").repeat(2),
                id,
                NOW.plus(Duration.ofDays(14))
        ));
        return id;
    }

    // 재료의 기준 수량을 유지한 계획 사용량
    private MealPlanIngredient 양(String name, String quantity) {
        return new MealPlanIngredient(ingredients.get(name), new BigDecimal(quantity));
    }

    // 현재 날짜의 실제 가격 이력 추가, 기존 조사 이력은 보존
    private void 가격(String name, String price, String baseQuantity) {
        jdbc.update("""
                INSERT INTO price_histories (mapping_id, survey_date, fetched_at, price, base_quantity, base_unit, basis)
                VALUES ((SELECT id FROM price_mappings WHERE ingredient_id = ?), ?, ?, ?, ?, ?, ?)
                """, ingredients.get(name).getId(), TODAY, Timestamp.from(NOW), new BigDecimal(price),
                new BigDecimal(baseQuantity), ingredients.get(name).getUnit().name(), priceBasis);
    }

    // 특정 재료의 배분과 계량 결과 조회
    private RecipeResponse.Ingredient 재료(RecipeResponse response, String name) {
        return response.ingredients().stream().filter(item -> item.name().equals(name)).findFirst().orElseThrow();
    }

    // 해당 계정의 계획에 저장된 레시피 수 확인
    private long 레시피_수() {
        return jdbc.queryForObject("""
                SELECT count(*) FROM recipes r JOIN meal_plan_menus m ON m.id = r.meal_plan_menu_id
                JOIN meal_plan_days d ON d.id = m.meal_plan_day_id WHERE d.meal_plan_id = ?
                """, Long.class, plan.getId());
    }
}
