package com.dosirock.mealplan.service;

import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.ingredient.repository.CoupangLinkRepository;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.inventory.domain.InventoryItem;
import com.dosirock.inventory.repository.InventoryItemRepository;
import com.dosirock.mealplan.domain.MealPlan;
import com.dosirock.mealplan.domain.MealPlanDay;
import com.dosirock.mealplan.domain.MealPlanDayType;
import com.dosirock.mealplan.domain.MealPlanIngredient;
import com.dosirock.mealplan.domain.MealPlanMenu;
import com.dosirock.mealplan.dto.MealPlanShortageResponse.Item;
import com.dosirock.mealplan.repository.MealPlanRepository;
import com.dosirock.price.domain.CostEstimationStatus;
import com.dosirock.price.domain.PriceStatus;
import com.dosirock.price.service.PriceService;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// 실제 저장된 계획과 재고, 가격 및 제휴 링크를 사용하는 부족 재료 조회 검증
@SpringBootTest
@Transactional // 테스트에서 만든 사용자와 계획, 재고 및 가격 변경 롤백
class MealPlanShortageServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-20T02:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 20);
    private static final LocalDate WEEK = LocalDate.of(2026, 11, 16);

    @Autowired
    private MealPlanShortageService service;
    @Autowired
    private MealPlanRepository planRepository;
    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private InventoryItemRepository inventoryRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private JdbcTemplate jdbc;
    @MockitoSpyBean
    private PriceService priceService;
    @MockitoSpyBean
    private CoupangLinkRepository linkRepository;
    @MockitoBean
    private Clock clock;

    private User user;
    private Map<String, Ingredient> ingredients;

    // 실제 시드 재료와 고정한 한국 날짜, 다른 계정과 겹치지 않는 사용자 준비
    @BeforeEach
    void 재료와_기준시각_및_사용자_준비() {
        when(clock.instant()).thenReturn(NOW);
        user = userRepository.saveAndFlush(new User(
                "shortage-" + UUID.randomUUID() + "@example.com",
                "test-hash",
                "부족재료테스트",
                NOW
        ));
        ingredients = ingredientRepository.findAll().stream()
                .collect(Collectors.toMap(Ingredient::getName, ingredient -> ingredient));
    }

    // 요일 저장 순서와 무관하게 국과 요리 및 상비 반찬의 필요량과 메뉴 이름을 모으는지 확인
    @Test
    @DisplayName("국과 요리 및 상비 반찬의 주간 부족량과 사용 메뉴 조회")
    void 국과_요리_및_상비_반찬의_주간_부족량과_사용_메뉴_조회() {
        MealPlan plan = plan();
        MealPlanDay tuesday = day(plan, DayOfWeek.TUESDAY, MealPlanDayType.ONE, List.of());
        menu(tuesday, "양파조림", false, 0, List.of(amount("양파", "10")));
        MealPlanDay monday = day(plan, DayOfWeek.MONDAY, MealPlanDayType.SOUP, List.of(amount("김치", "20")));
        menu(monday, "양파국", true, 0, List.of(amount("양파", "50"), amount("소금", "2")));
        menu(monday, "양파볶음", false, 1, List.of(amount("양파", "30"), amount("달걀", "1")));
        planRepository.saveAndFlush(plan);
        stock("양파", "70");
        stock("김치", "5");
        inventoryRepository.saveAndFlush(new InventoryItem(user, ingredients.get("소금")));
        price("양파", "100.4", "100", TODAY);
        price("달걀", "150.4", "1", TODAY);
        price("김치", "500.4", "100", TODAY);
        entityManager.clear();

        var result = service.getShortages(user.getId(), plan.getId());

        assertThat(result.items()).extracting(Item::name).containsExactly("달걀", "김치", "양파");
        Item onion = item(result.items(), "양파");
        assertThat(onion.amount()).isEqualByComparingTo("20");
        assertThat(onion.menuNames()).containsExactly("양파국", "양파볶음", "양파조림");
        assertThat(onion.managementType()).isEqualTo(IngredientManagementType.QUANTITY);
        assertThat(onion.unit()).isEqualTo("g");
        assertThat(onion.priceInfo().price()).isEqualByComparingTo("100");
        assertThat(onion.priceInfo().baseQuantity()).isEqualByComparingTo("100");
        assertThat(onion.priceInfo().surveyDate()).isEqualTo(TODAY);
        assertThat(onion.purchaseUrl()).isEqualTo("https://link.coupang.com/a/iSBuV5gSrY");
        assertThat(item(result.items(), "김치").amount()).isEqualByComparingTo("15");
        assertThat(item(result.items(), "김치").menuNames()).containsExactly("김치");
        assertThat(result.totalCost()).isEqualByComparingTo("246");
        assertThat(result.costEstimationStatus()).isEqualTo(CostEstimationStatus.COMPLETE);
        assertThat(result.missingPriceIngredientIds()).isEmpty();
        verify(priceService, times(1)).findPrices(any());
        verify(priceService, never()).estimateShortageCost(any());
        verify(linkRepository, times(1)).findAllByIngredientIdIn(any());
    }

    // 기본 재료가 없으면 양수 부족량과 관리 방식을 주고 보유하면 목록에서 제외하는지 확인
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("기본 재료 보유 여부와 관리 방식 반환")
    void 기본_재료_보유_여부와_관리_방식_반환(boolean present) {
        MealPlan plan = planWith(List.of(amount("소금", "3")));
        if (present) {
            inventoryRepository.saveAndFlush(new InventoryItem(user, ingredients.get("소금")));
        }

        var result = service.getShortages(user.getId(), plan.getId());

        if (present) {
            assertThat(result.items()).isEmpty();
        } else {
            assertThat(result.items()).singleElement().satisfies(item -> {
                assertThat(item.amount()).isEqualByComparingTo("3");
                assertThat(item.managementType()).isEqualTo(IngredientManagementType.PRESENCE);
                assertThat(item.purchaseUrl()).isEqualTo("https://link.coupang.com/a/iPFjst16ey");
            });
        }
    }

    // 가격 일부 누락 시 알려진 가격만 합산하고 링크 유무는 별도로 유지하는지 확인
    @Test
    @DisplayName("부분 산정과 가격 없는 재료 및 구매 링크 반환")
    void 부분_산정과_가격_없는_재료_및_구매_링크_반환() {
        // 링크가 없는 재료의 응답 검증을 위해 양파 구매 링크 제거
        jdbc.update(
                "DELETE FROM coupang_links WHERE ingredient_id = ?",
                ingredients.get("양파").getId()
        );

        MealPlan plan = planWith(List.of(amount("양파", "1"), amount("소금", "2")));
        removePrice("양파");
        price("소금", "10", "1", TODAY);

        var result = service.getShortages(user.getId(), plan.getId());

        assertThat(result.costEstimationStatus()).isEqualTo(CostEstimationStatus.PARTIAL);
        assertThat(result.totalCost()).isEqualByComparingTo("20");
        assertThat(result.missingPriceIngredientIds()).containsExactly(ingredients.get("양파").getId());
        Item onion = item(result.items(), "양파");
        assertThat(onion.priceInfo().price()).isNull();
        assertThat(onion.priceInfo().baseQuantity()).isNull();
        assertThat(onion.priceInfo().unit()).isNull();
        assertThat(onion.priceInfo().surveyDate()).isNull();
        assertThat(onion.priceInfo().status()).isEqualTo(PriceStatus.UNAVAILABLE);
        assertThat(onion.priceInfo().source()).isNotNull();
        assertThat(onion.purchaseUrl()).isNull();
    }

    // 가격이 모두 없어도 부족량과 등록 링크는 유지하고 정상 0원과 구분하는지 확인
    @Test
    @DisplayName("전체 가격 누락의 미산정 0원과 등록 링크 유지")
    void 전체_가격_누락의_미산정_0원과_등록_링크_유지() {
        MealPlan plan = planWith(List.of(amount("양파", "1"), amount("소금", "2")));
        removePrice("양파");
        removePrice("소금");

        var result = service.getShortages(user.getId(), plan.getId());

        assertThat(result.items()).hasSize(2);
        assertThat(result.costEstimationStatus()).isEqualTo(CostEstimationStatus.UNAVAILABLE);
        assertThat(result.totalCost()).isEqualByComparingTo("0");
        assertThat(result.missingPriceIngredientIds())
                .containsExactly(ingredients.get("소금").getId(), ingredients.get("양파").getId());
        assertThat(item(result.items(), "소금").purchaseUrl()).isEqualTo("https://link.coupang.com/a/iPFjst16ey");
    }

    // 가격 나이에 따른 계산 포함 여부와 표시 상태를 기존 가격 Service에서 가져오는지 확인
    @ParameterizedTest
    @CsvSource({"30,AVAILABLE,50", "31,STALE,50", "365,STALE,50", "366,UNAVAILABLE,0"})
    @DisplayName("가격 조사일 경계별 상태와 비용 계산 포함")
    void 가격_조사일_경계별_상태와_비용_계산_포함(int elapsedDays, PriceStatus status, BigDecimal expected) {
        MealPlan plan = planWith(List.of(amount("양파", "50")));
        LocalDate surveyDate = TODAY.minusDays(elapsedDays);
        price("양파", "100", "100", surveyDate);

        var result = service.getShortages(user.getId(), plan.getId());

        assertThat(result.totalCost()).isEqualByComparingTo(expected);
        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.priceInfo().status()).isEqualTo(status);
            assertThat(item.priceInfo().surveyDate()).isEqualTo(surveyDate);
            if (status == PriceStatus.UNAVAILABLE) {
                assertThat(item.priceInfo().price()).isNull();
                assertThat(result.costEstimationStatus()).isEqualTo(CostEstimationStatus.UNAVAILABLE);
            }
        });
    }

    // 부족분이 없으면 가격과 링크를 조회하지 않고 정상 산정된 0원 반환 확인
    @Test
    @DisplayName("부족 재료 없음의 정상 0원과 가격 및 구매 링크 조회 생략")
    void 부족_재료_없음의_정상_0원과_가격_및_구매_링크_조회_생략() {
        MealPlan plan = planWith(List.of(amount("양파", "2")));
        stock("양파", "2");

        var result = service.getShortages(user.getId(), plan.getId());

        assertThat(result.items()).isEmpty();
        assertThat(result.totalCost()).isEqualByComparingTo("0");
        assertThat(result.costEstimationStatus()).isEqualTo(CostEstimationStatus.COMPLETE);
        assertThat(result.missingPriceIngredientIds()).isEmpty();
        verifyNoInteractions(priceService, linkRepository);
    }

    // 조리 사용량이 없는 저장 계획도 부족 재료 없음으로 처리하는지 확인
    @Test
    @DisplayName("비어 있는 계획 구성의 정상 0원")
    void 비어_있는_계획_구성의_정상_0원() {
        MealPlan plan = plan();

        var result = service.getShortages(user.getId(), plan.getId());

        assertThat(result.items()).isEmpty();
        assertThat(result.costEstimationStatus()).isEqualTo(CostEstimationStatus.COMPLETE);
        verifyNoInteractions(priceService, linkRepository);
    }

    // 저장된 계산 결과나 재고 버전으로 대체하지 않고 현재 보유량을 다시 읽는지 확인
    @Test
    @DisplayName("재고 수정 후 부족량 재계산")
    void 재고_수정_후_부족량_재계산() {
        MealPlan plan = planWith(List.of(amount("양파", "4")));
        InventoryItem inventory = stock("양파", "1");
        assertThat(service.getShortages(user.getId(), plan.getId()).items()).singleElement()
                .satisfies(item -> assertThat(item.amount()).isEqualByComparingTo("3"));
        inventory.changeQuantity(new BigDecimal("5"), TODAY.plusDays(7));
        inventoryRepository.flush();
        entityManager.clear();

        assertThat(service.getShortages(user.getId(), plan.getId()).items()).isEmpty();
    }

    // 메뉴 교체 후 같은 계획 ID 조회가 새 사용량과 메뉴 이름을 반영하는지 확인
    @Test
    @DisplayName("계획 교체 후 필요량과 메뉴 이름 재조회")
    void 계획_교체_후_필요량과_메뉴_이름_재조회() {
        MealPlan plan = planWith(List.of(amount("양파", "2")));
        assertThat(service.getShortages(user.getId(), plan.getId()).items()).singleElement()
                .satisfies(item -> assertThat(item.amount()).isEqualByComparingTo("2"));
        MealPlanDay day = plan.getDays().get(0);
        day.replaceContents(MealPlanDayType.ONE, List.of());
        planRepository.flush();
        menu(day, "교체 도시락", false, 0, List.of(amount("양파", "5")));
        planRepository.flush();
        entityManager.clear();

        assertThat(service.getShortages(user.getId(), plan.getId()).items()).singleElement().satisfies(item -> {
            assertThat(item.amount()).isEqualByComparingTo("5");
            assertThat(item.menuNames()).containsExactly("교체 도시락");
        });
    }

    // 확정은 조회를 제한하지 않고 읽기 처리로 기존 상태와 횟수가 달라지지 않는지 확인
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("확정 전후 부족량 조회와 재고 및 계획과 횟수 유지")
    void 확정_전후_부족량_조회와_재고_및_계획과_횟수_유지(boolean confirmed) {
        MealPlan plan = planWith(List.of(amount("양파", "4")));
        stock("양파", "1");
        if (confirmed) {
            plan.confirm();
            planRepository.flush();
        }
        jdbc.update(
                "INSERT INTO meal_plan_usage_counts (user_id, usage_date, scope, success_count) VALUES (?, ?, 'TOTAL', 3)",
                user.getId(),
                TODAY
        );
        var planBefore = jdbc.queryForMap(
                "SELECT status, inventory_version, updated_at FROM meal_plans WHERE id = ?",
                plan.getId()
        );
        var userBefore = jdbc.queryForMap(
                "SELECT inventory_version, updated_at FROM users WHERE id = ?",
                user.getId()
        );
        var inventoryBefore = jdbc.queryForList("SELECT * FROM inventory_items WHERE user_id = ?", user.getId());
        var usageBefore = jdbc.queryForList("SELECT * FROM meal_plan_usage_counts WHERE user_id = ?", user.getId());

        var result = service.getShortages(user.getId(), plan.getId());

        assertThat(result.items()).singleElement()
                .satisfies(item -> assertThat(item.amount()).isEqualByComparingTo("3"));
        assertThat(jdbc.queryForMap(
                "SELECT status, inventory_version, updated_at FROM meal_plans WHERE id = ?",
                plan.getId()
        )).isEqualTo(planBefore);
        assertThat(jdbc.queryForMap(
                "SELECT inventory_version, updated_at FROM users WHERE id = ?",
                user.getId()
        )).isEqualTo(userBefore);
        assertThat(jdbc.queryForList("SELECT * FROM inventory_items WHERE user_id = ?", user.getId()))
                .isEqualTo(inventoryBefore);
        assertThat(jdbc.queryForList("SELECT * FROM meal_plan_usage_counts WHERE user_id = ?", user.getId()))
                .isEqualTo(usageBefore);
    }

    // 존재 여부를 구분해 노출하지 않고 다른 계정과 미등록 계획을 같은 코드로 거부하는지 확인
    @Test
    @DisplayName("다른 계정과 미등록 계획의 조회 거부")
    void 다른_계정과_미등록_계획의_조회_거부() {
        MealPlan plan = planWith(List.of(amount("양파", "1")));

        assertThatThrownBy(() -> service.getShortages(Long.MAX_VALUE, plan.getId()))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.MEALPLAN_NOT_FOUND));
        assertThatThrownBy(() -> service.getShortages(user.getId(), Long.MAX_VALUE))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.MEALPLAN_NOT_FOUND));
        verifyNoInteractions(priceService, linkRepository);
    }

    // 완료한 요일은 국과 요리, 상비 반찬을 모두 제외하고 남은 요일만 합산
    @Test
    @DisplayName("완료 요일 제외와 전체 완료의 빈 목록 및 정상 0원")
    void 완료_요일_제외와_전체_완료의_빈_목록_및_정상_0원() {
        var plan = plan();
        var monday = day(plan, DayOfWeek.MONDAY, MealPlanDayType.SOUP, List.of(amount("김치", "20")));
        menu(monday, "양파국", true, 0, List.of(amount("양파", "50")));
        menu(monday, "양파볶음", false, 1, List.of(amount("양파", "30")));
        var friday = day(plan, DayOfWeek.FRIDAY, MealPlanDayType.ONE, List.of());
        menu(friday, "양파조림", false, 0, List.of(amount("양파", "10")));
        planRepository.saveAndFlush(plan);
        완료_표시(plan, monday);

        var remaining = service.getShortages(user.getId(), plan.getId());
        assertThat(remaining.items()).singleElement().satisfies(item -> {
            assertThat(item.name()).isEqualTo("양파");
            assertThat(item.amount()).isEqualByComparingTo("10");
            assertThat(item.menuNames()).containsExactly("양파조림");
        });
        완료_표시(plan, friday);
        var completed = service.getShortages(user.getId(), plan.getId());
        assertThat(completed.items()).isEmpty();
        assertThat(completed.totalCost()).isZero();
        assertThat(completed.costEstimationStatus()).isEqualTo(CostEstimationStatus.COMPLETE);
        assertThat(completed.missingPriceIngredientIds()).isEmpty();
    }

    // 현재 사용자 소유의 확정 전 계획 저장
    private MealPlan plan() {
        return planRepository.saveAndFlush(new MealPlan(
                user,
                WEEK,
                false,
                0,
                Set.of(),
                Set.of()
        ));
    }

    // 조회 제외 검증용 완료 기록, 재고 차감은 완료 서비스에서 별도 검증
    private void 완료_표시(MealPlan plan, MealPlanDay day) {
        Long dayId = jdbc.queryForObject(
                "SELECT id FROM meal_plan_days WHERE meal_plan_id = ? AND weekday = ?",
                Long.class, plan.getId(), day.getWeekday().name());
        jdbc.update("""
                INSERT INTO cooking_records
                (user_id, meal_plan_day_id, plan_date, completed_at, servings,
                 estimated_cost, estimation_status, dining_out_cost, estimated_savings)
                VALUES (?, ?, ?, ?, 1, 0, 'COMPLETE', 12000, 12000)
                """, user.getId(), dayId, plan.getWeekStartDate().plusDays(day.getWeekday().getValue() - 1),
                Timestamp.from(NOW));
    }

    // 지정 사용량을 가진 월요일 한그릇 메뉴의 저장 계획 구성
    private MealPlan planWith(List<MealPlanIngredient> amounts) {
        MealPlan plan = plan();
        MealPlanDay day = day(plan, DayOfWeek.MONDAY, MealPlanDayType.ONE, List.of());
        menu(day, "도시락", false, 0, amounts);
        return planRepository.saveAndFlush(plan);
    }

    // 계획에 속한 요일과 상비 반찬 구성
    private MealPlanDay day(
            MealPlan plan,
            DayOfWeek weekday,
            MealPlanDayType type,
            List<MealPlanIngredient> readySides
    ) {
        MealPlanDay day = new MealPlanDay(plan, weekday, type, readySides);
        plan.addDay(day);
        return day;
    }

    // 국과 조리 요리의 표시 순번 및 사용량 구성
    private void menu(
            MealPlanDay day,
            String name,
            boolean soup,
            int order,
            List<MealPlanIngredient> amounts
    ) {
        day.addMenu(new MealPlanMenu(
                day,
                name,
                5,
                soup,
                order,
                amounts
        ));
    }

    // 실제 재료 기준의 필요량 값 구성
    private MealPlanIngredient amount(String name, String quantity) {
        return new MealPlanIngredient(ingredients.get(name), new BigDecimal(quantity));
    }

    // 현재 보유 수량과 유효한 소비기한의 테스트 재고 저장
    private InventoryItem stock(String name, String quantity) {
        return inventoryRepository.saveAndFlush(new InventoryItem(
                user,
                ingredients.get(name),
                new BigDecimal(quantity),
                TODAY.plusDays(7)
        ));
    }

    // 다른 초기 이력의 영향을 받지 않도록 지정 재료의 가격만 테스트 트랜잭션에서 제거
    private void removePrice(String name) {
        jdbc.update(
                "DELETE FROM price_histories WHERE mapping_id = (SELECT id FROM price_mappings WHERE ingredient_id = ?)",
                ingredients.get(name).getId()
        );
    }

    // 원본 소수 가격과 조사일을 가진 테스트 가격 이력 등록
    private void price(String name, String price, String baseQuantity, LocalDate surveyDate) {
        removePrice(name);
        jdbc.update("""
                INSERT INTO price_histories (mapping_id, survey_date, fetched_at, price, base_quantity, base_unit, basis)
                VALUES ((SELECT id FROM price_mappings WHERE ingredient_id = ?), ?, ?, ?, ?, ?, '테스트 조사 근거')
                """,
                ingredients.get(name).getId(),
                surveyDate,
                Timestamp.from(NOW),
                new BigDecimal(price),
                new BigDecimal(baseQuantity),
                ingredients.get(name).getUnit().name()
        );
    }

    // 결과 배열의 순서와 무관하게 특정 재료의 응답 확보
    private Item item(List<Item> items, String name) {
        return items.stream().filter(item -> item.name().equals(name)).findFirst().orElseThrow();
    }
}
