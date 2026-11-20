package com.dosirock.mealplan.repository;

import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.mealplan.domain.MealPlan;
import com.dosirock.mealplan.domain.MealPlanDay;
import com.dosirock.mealplan.domain.MealPlanDayType;
import com.dosirock.mealplan.domain.MealPlanIngredient;
import com.dosirock.mealplan.domain.MealPlanMenu;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

// 실제 PostgreSQL의 요일과 메뉴 및 상비 반찬 저장, 교체와 롤백 및 DB 제약 검증
@SpringBootTest
@Transactional // 테스트에서 만든 계획과 하위 구성만 롤백하고 초기 재료 유지
class MealPlanDayRepositoryTest {

    @Autowired
    private MealPlanRepository mealPlanRepository;
    @Autowired
    private MealPlanDayRepository mealPlanDayRepository;
    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private PlatformTransactionManager transactionManager;

    // 입력 순서와 무관한 월~금 정렬, 빈 상비 반찬과 재료 기준 정보의 동시 조회 검증
    @Test
    @DisplayName("요일 구성과 상비 반찬의 일괄 조회")
    void 요일_구성과_상비_반찬의_일괄_조회() {
        MealPlan plan = 계획();
        Ingredient kimchi = 재료("김치");
        MealPlanDay friday = new MealPlanDay(plan, DayOfWeek.FRIDAY, MealPlanDayType.ONE, List.of());
        MealPlanDay monday = new MealPlanDay(
                plan,
                DayOfWeek.MONDAY,
                MealPlanDayType.SIDE,
                List.of(new MealPlanIngredient(kimchi, new BigDecimal("30")))
        );
        plan.addDay(friday);
        plan.addDay(monday);
        mealPlanRepository.saveAndFlush(plan);
        MealPlan other = 계획();
        other.addDay(new MealPlanDay(other, DayOfWeek.TUESDAY, MealPlanDayType.SOUP, List.of()));
        mealPlanRepository.saveAndFlush(other);
        entityManager.clear();

        List<MealPlanDay> found = mealPlanDayRepository.findAllWithReadySidesByMealPlanId(plan.getId());
        entityManager.clear();

        assertThat(found).extracting(MealPlanDay::getWeekday).containsExactly(DayOfWeek.MONDAY, DayOfWeek.FRIDAY);
        assertThat(found.get(0).getType()).isEqualTo(MealPlanDayType.SIDE);
        assertThat(found.get(0).getReadySides()).hasSize(1);
        assertThat(found.get(0).getReadySides().get(0).getIngredient().getName()).isEqualTo("김치");
        assertThat(found.get(0).getReadySides().get(0).getQuantity()).isEqualByComparingTo("30");
        assertThat(found.get(1).getReadySides()).isEmpty();
        assertThat(mealPlanDayRepository.findAllWithReadySidesByMealPlanId(-1L)).isEmpty();
    }

    // 월~금 밖의 요일은 엔티티 생성 시 거부
    @ParameterizedTest
    @EnumSource(value = DayOfWeek.class, names = {"SATURDAY", "SUNDAY"})
    @DisplayName("주말 요일의 구성 생성 거부")
    void 주말_요일의_구성_생성_거부(DayOfWeek weekday) {
        MealPlan plan = 계획();

        assertThrows(IllegalArgumentException.class,
                () -> new MealPlanDay(plan, weekday, MealPlanDayType.ONE, List.of()));
    }

    // 요일 구성의 필수값과 상비 반찬 null 항목 누락 거부 검증
    @Test
    @DisplayName("요일 구성 필수값과 상비 반찬 항목 누락 거부")
    void 요일_구성_필수값과_상비_반찬_항목_누락_거부() {
        MealPlan plan = 계획();

        assertThrows(IllegalArgumentException.class,
                () -> new MealPlanDay(null, DayOfWeek.MONDAY, MealPlanDayType.ONE, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new MealPlanDay(plan, null, MealPlanDayType.ONE, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new MealPlanDay(plan, DayOfWeek.MONDAY, null, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new MealPlanDay(plan, DayOfWeek.MONDAY, MealPlanDayType.ONE, null));
        assertThrows(IllegalArgumentException.class,
                () -> new MealPlanDay(plan, DayOfWeek.MONDAY, MealPlanDayType.ONE, Arrays.asList((MealPlanIngredient) null)));
    }

    // 다른 계획에 속한 구성과 같은 요일의 이중 추가 거부 검증
    @Test
    @DisplayName("다른 계획의 요일과 같은 요일 중복 추가 거부")
    void 다른_계획의_요일과_같은_요일_중복_추가_거부() {
        MealPlan plan = 계획();
        MealPlanDay day = new MealPlanDay(plan, DayOfWeek.MONDAY, MealPlanDayType.ONE, List.of());
        plan.addDay(day);

        assertThrows(IllegalArgumentException.class, () -> plan.addDay(null));
        assertThrows(IllegalArgumentException.class, () -> 계획().addDay(day));
        assertThrows(IllegalArgumentException.class,
                () -> plan.addDay(new MealPlanDay(plan, DayOfWeek.MONDAY, MealPlanDayType.SIDE, List.of())));
    }

    // 같은 재료의 상비 반찬 이중 추가 거부 검증
    @Test
    @DisplayName("동일 상비 반찬의 중복 구성 거부")
    void 동일_상비_반찬의_중복_구성_거부() {
        MealPlan plan = 계획();
        Ingredient kimchi = 재료("김치");

        assertThrows(IllegalArgumentException.class, () -> new MealPlanDay(
                plan,
                DayOfWeek.MONDAY,
                MealPlanDayType.ONE,
                List.of(new MealPlanIngredient(kimchi, BigDecimal.TEN), new MealPlanIngredient(kimchi, BigDecimal.ONE))
        ));
    }

    // SQL 직접 입력에 대한 요일과 구성 유형 제약 검증
    @ParameterizedTest
    @CsvSource({"weekday, SATURDAY, weekday", "weekday, UNKNOWN, weekday", "type, UNKNOWN, type"})
    @DisplayName("허용되지 않은 요일과 구성 유형의 DB 저장 거부")
    void 허용되지_않은_요일과_구성_유형의_DB_저장_거부(String column, String value, String constraint) {
        MealPlanDay day = 요일();

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update("UPDATE meal_plan_days SET " + column + " = ? WHERE id = ?", value, day.getId())
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("chk_meal_plan_days_" + constraint);
    }

    // 엔티티를 거치지 않은 같은 요일 중복 저장 거부 검증
    @Test
    @DisplayName("동일 계획과 요일의 DB 중복 저장 거부")
    void 동일_계획과_요일의_DB_중복_저장_거부() {
        MealPlanDay day = 요일();

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(
                        "INSERT INTO meal_plan_days (meal_plan_id, weekday, type) VALUES (?, 'MONDAY', 'SIDE')",
                        day.getMealPlan().getId()
                )
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("uq_meal_plan_days_plan_weekday");
    }

    // 같은 날의 상비 반찬 중복에 대한 DB 제약 검증
    @Test
    @DisplayName("동일 상비 반찬의 DB 중복 저장 거부")
    void 동일_상비_반찬의_DB_중복_저장_거부() {
        MealPlanDay day = 요일();
        Long ingredientId = 재료("김치").getId();
        String sql = "INSERT INTO meal_plan_ready_sides (meal_plan_day_id, ingredient_id, quantity) VALUES (?, ?, 10)";
        jdbcTemplate.update(sql, day.getId(), ingredientId);

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(sql, day.getId(), ingredientId)
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("pk_meal_plan_ready_sides");
    }

    // 상비 반찬 필요량 범위 위반과 무한대 및 NaN 저장 거부 검증
    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "99999.1", "100000", "Infinity", "-Infinity", "NaN"})
    @DisplayName("잘못된 상비 반찬 필요량의 DB 저장 거부")
    void 잘못된_상비_반찬_필요량의_DB_저장_거부(String quantity) {
        MealPlanDay day = 요일();
        Long ingredientId = 재료("김치").getId();

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(
                        "INSERT INTO meal_plan_ready_sides (meal_plan_day_id, ingredient_id, quantity) VALUES (?, ?, ?::numeric)",
                        day.getId(), ingredientId, quantity
                )
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("chk_meal_plan_ready_sides_quantity");
    }

    // 상비 반찬에도 조리 재료와 같은 최대 필요량 저장 허용 검증
    @Test
    @DisplayName("상비 반찬 필요량 상한값의 저장과 재조회")
    void 상비_반찬_필요량_상한값의_저장과_재조회() {
        MealPlan plan = 계획();
        MealPlanDay day = new MealPlanDay(
                plan,
                DayOfWeek.MONDAY,
                MealPlanDayType.ONE,
                List.of(new MealPlanIngredient(재료("김치"), new BigDecimal("99999")))
        );
        plan.addDay(day);
        mealPlanRepository.saveAndFlush(plan);
        entityManager.clear();

        MealPlanDay found = mealPlanDayRepository.findById(day.getId()).orElseThrow();

        assertThat(found.getReadySides().get(0).getQuantity()).isEqualByComparingTo("99999");
    }

    // 존재하지 않는 계획의 요일 구성 저장 거부 검증
    @Test
    @DisplayName("요일 구성의 계획 참조 무결성")
    void 요일_구성의_계획_참조_무결성() {
        MealPlanDay day = 요일();

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update("UPDATE meal_plan_days SET meal_plan_id = -1 WHERE id = ?", day.getId())
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("fk_meal_plan_days_plan");
    }

    // 상비 반찬 사용량의 미등록 재료 참조 거부 검증
    @Test
    @DisplayName("상비 반찬의 재료 참조 무결성")
    void 상비_반찬의_재료_참조_무결성() {
        MealPlanDay day = 요일();

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(
                        "INSERT INTO meal_plan_ready_sides (meal_plan_day_id, ingredient_id, quantity) VALUES (?, -1, 10)",
                        day.getId()
                )
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("fk_meal_plan_ready_sides_ingredient");
    }

    // 메뉴 교체용 조회가 메뉴만 초기화하고 요일과 메뉴 표시 순번을 유지하는지 검증
    @Test
    @DisplayName("교체 대상 요일과 메뉴의 일괄 조회 및 빈 메뉴 허용")
    void 교체_대상_요일과_메뉴의_일괄_조회_및_빈_메뉴_허용() {
        MealPlan plan = 계획();
        MealPlanDay friday = new MealPlanDay(plan, DayOfWeek.FRIDAY, MealPlanDayType.ONE, List.of());
        MealPlanDay monday = new MealPlanDay(plan, DayOfWeek.MONDAY, MealPlanDayType.SIDE, List.of());
        monday.addMenu(메뉴(monday, "두 번째 메뉴", 1));
        monday.addMenu(메뉴(monday, "첫 번째 메뉴", 0));
        plan.addDay(friday);
        plan.addDay(monday);
        mealPlanRepository.saveAndFlush(plan);
        MealPlan other = 계획();
        other.addDay(new MealPlanDay(other, DayOfWeek.TUESDAY, MealPlanDayType.ONE, List.of()));
        mealPlanRepository.saveAndFlush(other);
        entityManager.clear();

        List<MealPlanDay> found = mealPlanDayRepository.findAllWithMenusByMealPlanId(plan.getId());
        var persistence = entityManager.getEntityManagerFactory().getPersistenceUnitUtil();
        assertThat(found).extracting(MealPlanDay::getWeekday).containsExactly(DayOfWeek.MONDAY, DayOfWeek.FRIDAY);
        for (MealPlanDay day : found) {
            assertThat(persistence.isLoaded(day, "menus")).isTrue();
            assertThat(persistence.isLoaded(day, "readySides")).isFalse();
            for (MealPlanMenu menu : day.getMenus()) {
                assertThat(persistence.isLoaded(menu, "ingredients")).isFalse();
            }
        }
        entityManager.clear();

        assertThat(found.get(0).getMenus()).extracting(MealPlanMenu::getDisplayOrder).containsExactly(0, 1);
        assertThat(found.get(1).getMenus()).isEmpty();
        assertThat(mealPlanDayRepository.findAllWithMenusByMealPlanId(-1L)).isEmpty();
    }

    // 전체 또는 특정 요일 교체 후 계획과 요일 식별자 유지 및 메뉴 삭제와 신규 저장 검증
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("전체와 요일별 메뉴 교체 및 변경 범위 유지")
    void 전체와_요일별_메뉴_교체_및_변경_범위_유지(boolean allDays) {
        MealPlan saved = 구성_있는_계획();
        Ingredient egg = 재료("달걀");
        Ingredient kimchi = 재료("김치");
        saved.updateGenerationConditions(false, 1, Set.of(egg), Set.of(kimchi));
        mealPlanRepository.flush();
        Map<DayOfWeek, Long> dayIds = new EnumMap<>(DayOfWeek.class);
        Map<DayOfWeek, Long> menuIds = new EnumMap<>(DayOfWeek.class);
        for (MealPlanDay day : saved.getDays()) {
            dayIds.put(day.getWeekday(), day.getId());
            menuIds.put(day.getWeekday(), day.getMenus().get(0).getId());
        }
        entityManager.clear();

        MealPlan plan = mealPlanRepository.findById(saved.getId()).orElseThrow();
        List<MealPlanDay> days = mealPlanDayRepository.findAllWithMenusByMealPlanId(plan.getId());
        mealPlanDayRepository.findAllWithReadySidesByMealPlanId(plan.getId());
        Ingredient onion = 재료("양파");
        plan.updateGenerationConditions(
                allDays,
                8,
                allDays ? Set.of(onion) : plan.getPriorityIngredients(),
                allDays ? Set.of() : plan.getPreferredIngredients()
        );
        List<MealPlanDay> targets = days.stream()
                .filter(day -> allDays || day.getWeekday() == DayOfWeek.MONDAY)
                .toList();

        // 메뉴 표시 순번 중복을 막기 위해 교체 대상의 기존 메뉴 삭제를 한 번에 반영
        for (MealPlanDay day : targets) {
            day.replaceContents(MealPlanDayType.ONE, List.of(
                    new MealPlanIngredient(재료("김치"), new BigDecimal("30"))));
        }
        mealPlanRepository.flush();
        for (MealPlanDay day : targets) {
            day.addMenu(메뉴(day, "새 " + day.getWeekday(), 0));
        }
        mealPlanRepository.flush();
        entityManager.clear();

        MealPlan found = mealPlanRepository.findById(plan.getId()).orElseThrow();
        assertThat(found.getInventoryVersion()).isEqualTo(8);
        assertThat(found.isIncludeSoup()).isEqualTo(allDays);
        assertThat(found.getPriorityIngredients()).extracting(Ingredient::getId)
                .containsExactly(allDays ? onion.getId() : egg.getId());
        if (allDays) {
            assertThat(found.getPreferredIngredients()).isEmpty();
        } else {
            assertThat(found.getPreferredIngredients()).extracting(Ingredient::getId).containsExactly(kimchi.getId());
        }
        List<MealPlanDay> replaced = mealPlanDayRepository.findAllWithMenusByMealPlanId(plan.getId());
        mealPlanDayRepository.findAllWithReadySidesByMealPlanId(plan.getId());
        assertThat(replaced).hasSize(5);
        for (MealPlanDay day : replaced) {
            assertThat(day.getId()).isEqualTo(dayIds.get(day.getWeekday()));
            assertThat(day.getMenus()).hasSize(1);
            MealPlanMenu menu = day.getMenus().get(0);
            if (allDays || day.getWeekday() == DayOfWeek.MONDAY) {
                assertThat(menu.getId()).isNotEqualTo(menuIds.get(day.getWeekday()));
                assertThat(menu.getName()).isEqualTo("새 " + day.getWeekday());
                assertThat(menu.getDisplayOrder()).isZero();
                assertThat(day.getReadySides().get(0).getQuantity()).isEqualByComparingTo("30");
                assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM meal_plan_menus WHERE id = ?",
                        Integer.class,
                        menuIds.get(day.getWeekday())
                )).isZero();
                assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM meal_plan_menu_ingredients WHERE meal_plan_menu_id = ?",
                        Integer.class,
                        menuIds.get(day.getWeekday())
                )).isZero();
                assertThat(menu.getIngredients()).hasSize(1);
            } else {
                assertThat(menu.getId()).isEqualTo(menuIds.get(day.getWeekday()));
                assertThat(menu.getName()).isEqualTo("기존 " + day.getWeekday());
                assertThat(day.getReadySides().get(0).getQuantity()).isEqualByComparingTo("10");
            }
        }
    }

    // 입력 검증 실패가 기존 메뉴와 상비 반찬 및 구성 유형을 변경하지 않는지 검증
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3})
    @DisplayName("잘못된 요일 구성 교체의 거부와 원본 유지")
    void 잘못된_요일_구성_교체의_거부와_원본_유지(int invalid) {
        MealPlan plan = 구성_있는_계획();
        MealPlanDay day = plan.getDays().get(0);
        MealPlanMenu original = day.getMenus().get(0);
        List<MealPlanIngredient> readySides = switch (invalid) {
            case 1 -> null;
            case 2 -> Arrays.asList((MealPlanIngredient) null);
            case 3 -> List.of(
                    new MealPlanIngredient(재료("김치"), BigDecimal.TEN),
                    new MealPlanIngredient(재료("김치"), BigDecimal.ONE)
            );
            default -> List.of();
        };

        assertThrows(IllegalArgumentException.class,
                () -> day.replaceContents(invalid == 0 ? null : MealPlanDayType.SIDE, readySides));

        assertThat(day.getType()).isEqualTo(MealPlanDayType.ONE);
        assertThat(day.getMenus()).containsExactly(original);
        assertThat(day.getReadySides()).hasSize(1);
        assertThat(day.getReadySides().get(0).getQuantity()).isEqualByComparingTo("10");
    }

    // 기존 상비 반찬 목록 재사용과 빈 목록 교체 후 저장값 검증
    @Test
    @DisplayName("상비 반찬 목록 재사용과 빈 목록 교체")
    void 상비_반찬_목록_재사용과_빈_목록_교체() {
        MealPlan plan = 구성_있는_계획();
        MealPlanDay day = plan.getDays().get(0);
        day.replaceContents(MealPlanDayType.SIDE, day.getReadySides());
        mealPlanRepository.flush();
        entityManager.clear();

        MealPlanDay found = mealPlanDayRepository.findById(day.getId()).orElseThrow();
        assertThat(found.getReadySides()).hasSize(1);
        assertThat(found.getReadySides().get(0).getQuantity()).isEqualByComparingTo("10");
        assertThat(found.getMenus()).isEmpty();
        found.replaceContents(MealPlanDayType.ONE, List.of());
        mealPlanRepository.flush();
        entityManager.clear();

        assertThat(mealPlanDayRepository.findById(day.getId()).orElseThrow().getReadySides()).isEmpty();
    }

    // 확정된 계획의 요일 교체와 메뉴 추가가 기존 구성에 영향을 주지 않는지 검증
    @Test
    @DisplayName("확정 계획의 요일 교체와 메뉴 추가 거부")
    void 확정_계획의_요일_교체와_메뉴_추가_거부() {
        MealPlan plan = 구성_있는_계획();
        MealPlanDay day = plan.getDays().get(0);
        MealPlanMenu original = day.getMenus().get(0);
        plan.confirm();

        assertThrows(IllegalStateException.class, () -> day.replaceContents(MealPlanDayType.SIDE, List.of()));
        assertThrows(IllegalStateException.class, () -> day.addMenu(메뉴(day, "추가 메뉴", 1)));
        assertThat(day.getMenus()).containsExactly(original);
        assertThat(day.getReadySides()).hasSize(1);
        assertThat(day.getType()).isEqualTo(MealPlanDayType.ONE);
    }

    // 커밋된 원본을 교체해 SQL 반영 후 실패시킨 뒤 별도 조회로 복구 검증
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("메뉴 교체 반영 후 실패의 전체 롤백")
    void 메뉴_교체_반영_후_실패의_전체_롤백() {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        MealPlan original = transaction.execute(status -> 구성_있는_계획());
        Long userId = original.getUser().getId();
        Long planId = original.getId();
        Long oldMenuId = original.getDays().get(0).getMenus().get(0).getId();
        try {
            assertThrows(IllegalStateException.class, () -> transaction.executeWithoutResult(status -> {
                MealPlan plan = mealPlanRepository.findById(planId).orElseThrow();
                MealPlanDay day = mealPlanDayRepository.findAllWithMenusByMealPlanId(planId).get(0);
                plan.updateGenerationConditions(true, 9, Set.of(재료("양파")), Set.of());
                day.replaceContents(MealPlanDayType.SIDE, List.of());
                // 같은 메뉴 표시 순번으로 새 메뉴를 저장하기 전에 기존 메뉴 삭제 반영
                mealPlanRepository.flush();
                day.addMenu(메뉴(day, "교체 메뉴", 0));
                mealPlanRepository.flush();

                assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM meal_plan_menus WHERE id = ?", Integer.class, oldMenuId)).isZero();
                assertThat(jdbcTemplate.queryForObject(
                        "SELECT inventory_version FROM meal_plans WHERE id = ?", Long.class, planId)).isEqualTo(9);
                throw new IllegalStateException("계획 교체 실패");
            }));

            transaction.executeWithoutResult(status -> {
                MealPlan found = mealPlanRepository.findById(planId).orElseThrow();
                MealPlanDay monday = mealPlanDayRepository.findAllWithMenusByMealPlanId(planId).get(0);
                assertThat(found.getInventoryVersion()).isZero();
                assertThat(found.isIncludeSoup()).isFalse();
                assertThat(found.getPriorityIngredients()).isEmpty();
                assertThat(monday.getMenus()).extracting(MealPlanMenu::getId).containsExactly(oldMenuId);
                assertThat(monday.getType()).isEqualTo(MealPlanDayType.ONE);
                assertThat(monday.getReadySides()).hasSize(1);
                assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM meal_plan_menu_ingredients WHERE meal_plan_menu_id = ?",
                        Integer.class,
                        oldMenuId
                )).isEqualTo(1);
            });
        } finally {
            userRepository.deleteById(userId);
        }
    }

    // 교체 범위와 삭제 복구 검증에 사용할 월~금의 메뉴와 상비 반찬 저장
    private MealPlan 구성_있는_계획() {
        MealPlan plan = 계획();
        Ingredient kimchi = 재료("김치");
        for (DayOfWeek weekday : List.of(
                DayOfWeek.MONDAY,
                DayOfWeek.TUESDAY,
                DayOfWeek.WEDNESDAY,
                DayOfWeek.THURSDAY,
                DayOfWeek.FRIDAY
        )) {
            MealPlanDay day = new MealPlanDay(
                    plan,
                    weekday,
                    MealPlanDayType.ONE,
                    List.of(new MealPlanIngredient(kimchi, BigDecimal.TEN))
            );
            plan.addDay(day);
            day.addMenu(메뉴(day, "기존 " + weekday, 0));
        }
        return mealPlanRepository.saveAndFlush(plan);
    }

    // 지정한 이름과 메뉴 표시 순번의 테스트 메뉴 생성
    private MealPlanMenu 메뉴(MealPlanDay day, String name, int order) {
        return new MealPlanMenu(
                day,
                name,
                10,
                false,
                order,
                List.of(new MealPlanIngredient(재료("양파"), BigDecimal.TEN))
        );
    }

    // 제약 검증에 사용할 월요일 구성 저장
    private MealPlanDay 요일() {
        MealPlan plan = 계획();
        MealPlanDay day = new MealPlanDay(plan, DayOfWeek.MONDAY, MealPlanDayType.ONE, List.of());
        plan.addDay(day);
        mealPlanRepository.saveAndFlush(plan);
        return day;
    }

    // 빈 추천 조건과 초기 버전의 테스트 계획 생성
    private MealPlan 계획() {
        User user = userRepository.saveAndFlush(new User(
                "plan-day-" + UUID.randomUUID() + "@example.com",
                "encoded-password",
                "테스트사용자",
                Instant.parse("2026-11-06T00:00:00Z")
        ));
        return new MealPlan(
                user,
                LocalDate.of(2026, 11, 23),
                false,
                0,
                Set.of(),
                Set.of()
        );
    }

    // 초기 재료 이름으로 기준 정보 조회
    private Ingredient 재료(String name) {
        return ingredientRepository.findAll().stream()
                .filter(ingredient -> ingredient.getName().equals(name))
                .findFirst()
                .orElseThrow();
    }
}
