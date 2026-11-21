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
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

// 실제 PostgreSQL의 메뉴와 재료 사용량 저장, 일괄 조회 및 생성자와 DB 제약 검증
@SpringBootTest
@Transactional // 테스트 계획과 하위 구성만 롤백하고 초기 재료 유지
class MealPlanMenuRepositoryTest {

    @Autowired
    private MealPlanRepository mealPlanRepository;
    @Autowired
    private MealPlanMenuRepository mealPlanMenuRepository;
    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    // 메뉴 식별자와 국 여부, 같은 날 표시 순서 및 기본 재료 필요량의 일괄 조회 검증
    @Test
    @DisplayName("메뉴와 기본 재료 사용량의 일괄 조회")
    void 메뉴와_기본_재료_사용량의_일괄_조회() {
        MealPlanDay day = 요일();
        MealPlanMenu soup = new MealPlanMenu(
                day,
                "달걀국",
                10,
                true,
                0,
                List.of(필요량("달걀", "1"), 필요량("소금", "2"))
        );
        MealPlanMenu side = new MealPlanMenu(
                day,
                "양배추볶음",
                7,
                false,
                1,
                List.of(필요량("양배추", "0.5"), 필요량("간장", "5"))
        );
        day.addMenu(side);
        day.addMenu(soup);
        MealPlanDay friday = new MealPlanDay(day.getMealPlan(), DayOfWeek.FRIDAY, MealPlanDayType.ONE, List.of());
        MealPlanMenu fridayMenu = 메뉴(friday);
        friday.addMenu(fridayMenu);
        day.getMealPlan().addDay(friday);
        mealPlanRepository.saveAndFlush(day.getMealPlan());
        MealPlanDay other = 요일();
        other.addMenu(메뉴(other));
        mealPlanRepository.saveAndFlush(other.getMealPlan());
        entityManager.clear();

        List<MealPlanMenu> found = mealPlanMenuRepository.findAllWithIngredientsByMealPlanId(day.getMealPlan().getId());
        entityManager.clear();

        assertThat(found).extracting(MealPlanMenu::getId).containsExactly(soup.getId(), side.getId(), fridayMenu.getId());
        assertThat(found).extracting(MealPlanMenu::getDisplayOrder).containsExactly(0, 1, 0);
        assertThat(found.get(0).isSoup()).isTrue();
        assertThat(found.get(0).getEstimatedMinutes()).isEqualTo(10);
        assertThat(found.get(0).getIngredients()).extracting(amount -> amount.getIngredient().getName())
                .containsExactlyInAnyOrder("달걀", "소금");
        assertThat(found.get(1).getIngredients().stream()
                .filter(amount -> amount.getIngredient().getName().equals("양배추"))
                .findFirst()
                .orElseThrow()
                .getQuantity()).isEqualByComparingTo("0.5");
        assertThat(mealPlanMenuRepository.findAllWithIngredientsByMealPlanId(-1L)).isEmpty();
    }

    // 양수 수량의 재료별 정밀도 허용과 끝자리 0의 동일 취급 검증
    @ParameterizedTest
    @CsvSource({"양배추, 0.5", "달걀, 1.0", "소금, 2.000", "양파, 300", "양파, 99999", "소금, 99999"})
    @DisplayName("허용 정밀도의 재료 필요량 생성")
    void 허용_정밀도의_재료_필요량_생성(String name, String quantity) {
        MealPlanIngredient amount = 필요량(name, quantity);

        assertThat(amount.getQuantity()).isEqualByComparingTo(quantity);
    }

    // 재료가 허용하지 않는 소수 자릿수 거부 검증
    @ParameterizedTest
    @CsvSource({"양배추, 0.55", "달걀, 0.5", "소금, 2.1"})
    @DisplayName("재료 필요량의 허용 정밀도 초과 거부")
    void 재료_필요량의_허용_정밀도_초과_거부(String name, String quantity) {
        Ingredient ingredient = 재료(name);

        assertThrows(IllegalArgumentException.class, () -> new MealPlanIngredient(ingredient, new BigDecimal(quantity)));
    }

    // 재료와 수량 누락, 0 및 음수 필요량 거부 검증
    @Test
    @DisplayName("재료 필요량의 필수값과 양수 조건 검증")
    void 재료_필요량의_필수값과_양수_조건_검증() {
        Ingredient ingredient = 재료("양파");

        assertThrows(IllegalArgumentException.class, () -> new MealPlanIngredient(null, BigDecimal.ONE));
        assertThrows(IllegalArgumentException.class, () -> new MealPlanIngredient(ingredient, null));
        assertThrows(IllegalArgumentException.class, () -> new MealPlanIngredient(ingredient, BigDecimal.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new MealPlanIngredient(ingredient, new BigDecimal("-1")));
    }

    // 정밀도는 허용되더라도 필요량 상한을 넘으면 생성 거부
    @ParameterizedTest
    @ValueSource(strings = {"99999.1", "100000", "1E+100"})
    @DisplayName("재료 필요량 상한 초과의 생성 거부")
    void 재료_필요량_상한_초과의_생성_거부(String quantity) {
        Ingredient ingredient = 재료("양배추");

        assertThrows(IllegalArgumentException.class, () -> new MealPlanIngredient(ingredient, new BigDecimal(quantity)));
    }

    // 메뉴의 필수값과 빈 이름 및 재료 목록, null 항목 거부 검증
    @Test
    @DisplayName("메뉴 필수값과 재료 항목 누락 거부")
    void 메뉴_필수값과_재료_항목_누락_거부() {
        MealPlanDay day = 요일();
        List<MealPlanIngredient> ingredients = List.of(필요량("달걀", "1"));

        assertThrows(IllegalArgumentException.class, () -> new MealPlanMenu(
                null,
                "달걀국",
                10,
                true,
                0,
                ingredients
        ));
        assertThrows(IllegalArgumentException.class, () -> new MealPlanMenu(
                day,
                null,
                10,
                true,
                0,
                ingredients
        ));
        assertThrows(IllegalArgumentException.class, () -> new MealPlanMenu(
                day,
                " \t",
                10,
                true,
                0,
                ingredients
        ));
        assertThrows(IllegalArgumentException.class, () -> new MealPlanMenu(
                day,
                "달걀국",
                10,
                true,
                0,
                null
        ));
        assertThrows(IllegalArgumentException.class, () -> new MealPlanMenu(
                day,
                "달걀국",
                10,
                true,
                0,
                List.of()
        ));
        assertThrows(IllegalArgumentException.class, () -> new MealPlanMenu(
                day,
                "달걀국",
                10,
                true,
                0,
                Arrays.asList((MealPlanIngredient) null)
        ));
    }

    // 메뉴 조리 시간과 표시 순서의 범위 거부 검증
    @ParameterizedTest
    @CsvSource({"0, 0", "-1, 0", "10, -1"})
    @DisplayName("메뉴 시간과 표시 순서 범위 위반 거부")
    void 메뉴_시간과_표시_순서_범위_위반_거부(int minutes, int order) {
        MealPlanDay day = 요일();
        List<MealPlanIngredient> ingredients = List.of(필요량("달걀", "1"));

        assertThrows(IllegalArgumentException.class, () -> new MealPlanMenu(
                day,
                "달걀국",
                minutes,
                true,
                order,
                ingredients
        ));
    }

    // 재료 중복과 다른 요일의 메뉴 연결 및 같은 표시 순서 추가 거부 검증
    @Test
    @DisplayName("메뉴의 중복 재료와 잘못된 요일 연결 거부")
    void 메뉴의_중복_재료와_잘못된_요일_연결_거부() {
        MealPlanDay day = 요일();
        MealPlanIngredient egg = 필요량("달걀", "1");
        MealPlanMenu menu = 메뉴(day);
        day.addMenu(menu);

        assertThrows(IllegalArgumentException.class, () -> new MealPlanMenu(
                day,
                "달걀국",
                10,
                true,
                1,
                List.of(egg, egg)
        ));
        assertThrows(IllegalArgumentException.class, () -> day.addMenu(null));
        assertThrows(IllegalArgumentException.class, () -> day.addMenu(메뉴(day)));
        assertThrows(IllegalArgumentException.class, () -> 요일().addMenu(menu));
    }

    // 메뉴 필드의 필수값과 이름, 시간 및 표시 순서에 대한 DB 제약 검증
    @ParameterizedTest
    @CsvSource({
            "name, NULL, name",
            "name, '''''', chk_meal_plan_menus_name",
            "estimated_minutes, 0, chk_meal_plan_menus_minutes",
            "display_order, -1, chk_meal_plan_menus_order",
            "soup, NULL, soup"
    })
    @DisplayName("잘못된 메뉴 정보의 DB 저장 거부")
    void 잘못된_메뉴_정보의_DB_저장_거부(String column, String value, String constraint) {
        MealPlanMenu menu = 저장한_메뉴();

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update("UPDATE meal_plan_menus SET " + column + " = " + value + " WHERE id = ?", menu.getId())
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains(constraint);
    }

    // 엔티티의 중복 차단을 우회한 같은 날의 메뉴 표시 순서 제약 검증
    @Test
    @DisplayName("같은 날 메뉴 표시 순서의 DB 중복 저장 거부")
    void 같은_날_메뉴_표시_순서의_DB_중복_저장_거부() {
        MealPlanMenu menu = 저장한_메뉴();

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update("""
                        INSERT INTO meal_plan_menus (meal_plan_day_id, name, estimated_minutes, soup, display_order)
                        VALUES (?, '다른 메뉴', 5, FALSE, 0)
                        """, menu.getDay().getId())
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("uq_meal_plan_menus_day_order");
    }

    // 존재하지 않는 요일 구성 참조의 저장 거부 검증
    @Test
    @DisplayName("메뉴의 요일 구성 참조 무결성")
    void 메뉴의_요일_구성_참조_무결성() {
        MealPlanMenu menu = 저장한_메뉴();

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update("UPDATE meal_plan_menus SET meal_plan_day_id = -1 WHERE id = ?", menu.getId())
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("fk_meal_plan_menus_day");
    }

    // 같은 메뉴의 재료 중복과 미등록 재료 참조에 대한 DB 제약 검증
    @ParameterizedTest
    @CsvSource({"양파, pk_meal_plan_menu_ingredients", "미등록, fk_meal_plan_menu_ingredients_ingredient"})
    @DisplayName("메뉴 재료 중복과 미등록 참조의 DB 저장 거부")
    void 메뉴_재료_중복과_미등록_참조의_DB_저장_거부(String name, String constraint) {
        MealPlanMenu menu = 저장한_메뉴();
        Long ingredientId = name.equals("미등록") ? -1L : 재료(name).getId();

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(
                        "INSERT INTO meal_plan_menu_ingredients (meal_plan_menu_id, ingredient_id, quantity) VALUES (?, ?, 10)",
                        menu.getId(), ingredientId
                )
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains(constraint);
    }

    // 수량 원문 보관은 엔티티 정밀도 검증과 분리해 SQL 직접 입력으로 확인
    @Test
    @DisplayName("필요량의 DB 반올림 없는 저장")
    void 필요량의_DB_반올림_없는_저장() {
        MealPlanMenu menu = 저장한_메뉴();
        jdbcTemplate.update("UPDATE meal_plan_menu_ingredients SET quantity = 300.26 WHERE meal_plan_menu_id = ?", menu.getId());

        BigDecimal stored = jdbcTemplate.queryForObject(
                "SELECT quantity FROM meal_plan_menu_ingredients WHERE meal_plan_menu_id = ?", BigDecimal.class, menu.getId()
        );

        assertThat(stored).isEqualByComparingTo("300.26");
    }

    // 필요량 범위 위반과 무한대 및 NaN 거부 검증
    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "99999.1", "100000", "Infinity", "-Infinity", "NaN"})
    @DisplayName("잘못된 메뉴 필요량의 DB 저장 거부")
    void 잘못된_메뉴_필요량의_DB_저장_거부(String quantity) {
        MealPlanMenu menu = 저장한_메뉴();

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(
                        "UPDATE meal_plan_menu_ingredients SET quantity = ?::numeric WHERE meal_plan_menu_id = ?",
                        quantity, menu.getId()
                )
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("chk_meal_plan_menu_ingredients_quantity");
    }

    // 애플리케이션과 DB에서 동일한 최대 필요량 저장 허용 검증
    @Test
    @DisplayName("메뉴 필요량 상한값의 저장과 재조회")
    void 메뉴_필요량_상한값의_저장과_재조회() {
        MealPlanDay day = 요일();
        MealPlanMenu menu = new MealPlanMenu(
                day,
                "양파볶음",
                10,
                false,
                0,
                List.of(필요량("양파", "99999"))
        );
        day.addMenu(menu);
        mealPlanRepository.saveAndFlush(day.getMealPlan());
        entityManager.clear();

        MealPlanMenu found = mealPlanMenuRepository.findById(menu.getId()).orElseThrow();

        assertThat(found.getIngredients().get(0).getQuantity()).isEqualByComparingTo("99999");
    }

    // 메뉴와 소유자를 함께 조회하고 다른 사용자와 없는 메뉴는 조회에서 제외
    @Test
    @DisplayName("소유 메뉴와 재료 조회 및 다른 사용자 분리")
    void 소유_메뉴와_재료_조회_및_다른_사용자_분리() {
        MealPlanMenu menu = 저장한_메뉴();
        Long userId = menu.getDay().getMealPlan().getUser().getId();
        entityManager.clear();

        var found = mealPlanMenuRepository.findWithIngredientsByIdAndUserId(menu.getId(), userId).orElseThrow();

        assertThat(found.getName()).isEqualTo("양파볶음");
        assertThat(found.getIngredients()).singleElement().satisfies(amount -> {
            assertThat(amount.getIngredient().getName()).isEqualTo("양파");
            assertThat(amount.getQuantity()).isEqualByComparingTo("30");
        });
        assertThat(mealPlanMenuRepository.findWithIngredientsByIdAndUserId(menu.getId(), Long.MAX_VALUE)).isEmpty();
        assertThat(mealPlanMenuRepository.findWithIngredientsByIdAndUserId(Long.MAX_VALUE, userId)).isEmpty();
    }

    // 제약 검증의 기준 메뉴 저장
    private MealPlanMenu 저장한_메뉴() {
        MealPlanDay day = 요일();
        MealPlanMenu menu = 메뉴(day);
        day.addMenu(menu);
        mealPlanRepository.saveAndFlush(day.getMealPlan());
        return menu;
    }

    // 양파 한 재료를 사용하는 표시 순서 0의 조리 메뉴 생성
    private MealPlanMenu 메뉴(MealPlanDay day) {
        return new MealPlanMenu(
                day,
                "양파볶음",
                10,
                false,
                0,
                List.of(필요량("양파", "30"))
        );
    }

    // 메뉴 검증용 계획과 월요일 구성 생성
    private MealPlanDay 요일() {
        User user = userRepository.saveAndFlush(new User(
                "plan-menu-" + UUID.randomUUID() + "@example.com",
                "encoded-password",
                "테스트사용자",
                Instant.parse("2026-11-06T00:00:00Z")
        ));
        MealPlan plan = new MealPlan(
                user,
                LocalDate.of(2026, 11, 23),
                false,
                0,
                Set.of(),
                Set.of()
        );
        MealPlanDay day = new MealPlanDay(plan, DayOfWeek.MONDAY, MealPlanDayType.SOUP, List.of());
        plan.addDay(day);
        return day;
    }

    // 재료 기준 정보와 수량을 사용한 필요량 생성
    private MealPlanIngredient 필요량(String name, String quantity) {
        return new MealPlanIngredient(재료(name), new BigDecimal(quantity));
    }

    // 초기 데이터의 이름에 해당하는 재료 조회
    private Ingredient 재료(String name) {
        return ingredientRepository.findAll().stream()
                .filter(ingredient -> ingredient.getName().equals(name))
                .findFirst()
                .orElseThrow();
    }
}
