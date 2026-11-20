package com.dosirock.recipe.repository;

import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.mealplan.domain.MealPlan;
import com.dosirock.mealplan.domain.MealPlanDay;
import com.dosirock.mealplan.domain.MealPlanDayType;
import com.dosirock.mealplan.domain.MealPlanIngredient;
import com.dosirock.mealplan.domain.MealPlanMenu;
import com.dosirock.mealplan.repository.MealPlanRepository;
import com.dosirock.recipe.domain.Recipe;
import com.dosirock.recipe.domain.RecipeStep;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.NullSource;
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
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;

// 실제 PostgreSQL의 레시피와 조리 단계 저장, 조회 및 제약과 연쇄 삭제 검증
@SpringBootTest
@Transactional // 테스트 계획과 레시피는 롤백하고 초기 재료 유지
class RecipeRepositoryTest {

    @Autowired
    private RecipeRepository recipeRepository;
    @Autowired
    private RecipeStepRepository recipeStepRepository;
    @Autowired
    private MealPlanRepository mealPlanRepository;
    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    // 두 번의 일괄 조회로 단계와 사용 재료를 읽고 조회 종료 후에도 결과 사용 가능 여부 검증
    @Test
    @DisplayName("레시피와 조리 단계 및 사용 재료의 저장과 재조회")
    void 레시피와_조리_단계_및_사용_재료의_저장과_재조회() {
        Long onionId = 재료("양파").getId();
        Long saltId = 재료("소금").getId();
        Recipe recipe = new Recipe(저장한_메뉴());
        recipe.addStep("양파를 썬다.", Set.of(onionId));
        recipe.addStep("잠시 기다린다.", Set.of());
        recipe.addStep("양파에 소금을 넣고 볶는다.", Set.of(onionId, saltId));
        recipeRepository.saveAndFlush(recipe);
        Recipe other = 저장한_레시피();
        Long menuId = recipe.getMenu().getId();
        entityManager.clear();

        Recipe found = recipeRepository.findWithStepsByMenuId(menuId)
                .orElseThrow();
        List<RecipeStep> steps = recipeStepRepository.findAllWithIngredientsByRecipeId(found.getId());
        entityManager.clear();

        assertThat(found.getId()).isEqualTo(recipe.getId());
        assertThat(found.getSteps()).extracting(RecipeStep::getStepNumber).containsExactly(1, 2, 3);
        assertThat(found.getSteps()).extracting(RecipeStep::getInstruction)
                .containsExactly("양파를 썬다.", "잠시 기다린다.", "양파에 소금을 넣고 볶는다.");
        assertThat(steps).containsExactlyElementsOf(found.getSteps());
        assertThat(found.getSteps().get(0).getIngredientIds()).containsExactly(onionId);
        assertThat(found.getSteps().get(1).getIngredientIds()).isEmpty();
        assertThat(found.getSteps().get(2).getIngredientIds()).containsExactlyInAnyOrder(onionId, saltId);
        assertThat(steps).noneMatch(step -> step.getRecipe().getId().equals(other.getId()));
        assertThat(recipeRepository.findWithStepsByMenuId(-1L)).isEmpty();
        assertThat(recipeStepRepository.findAllWithIngredientsByRecipeId(-1L)).isEmpty();
    }

    // DB 삽입 순서가 달라도 레시피의 단계 번호순 조회 검증
    @Test
    @DisplayName("조리 단계 삽입 순서와 무관한 번호순 조회")
    void 조리_단계_삽입_순서와_무관한_번호순_조회() {
        Recipe recipe = recipeRepository.saveAndFlush(new Recipe(저장한_메뉴()));
        Set<Long> ids = Set.of(재료("양파").getId());
        recipeStepRepository.saveAndFlush(new RecipeStep(recipe, 2, "양파를 볶는다.", ids));
        recipeStepRepository.saveAndFlush(new RecipeStep(recipe, 1, "양파를 썬다.", ids));
        entityManager.clear();

        Recipe found = recipeRepository.findById(recipe.getId())
                .orElseThrow();

        assertThat(found.getSteps()).extracting(RecipeStep::getStepNumber).containsExactly(1, 2);
        assertThat(recipeRepository.findWithStepsByMenuId(recipe.getMenu().getId())
                .orElseThrow()
                .getSteps())
                .extracting(RecipeStep::getStepNumber).containsExactly(1, 2);
        assertThat(recipeStepRepository.findAllWithIngredientsByRecipeId(recipe.getId()))
                .extracting(RecipeStep::getStepNumber).containsExactly(1, 2);
    }

    // 같은 메뉴에 두 번째 레시피를 저장하는 경우 DB 유일 제약 적용 검증
    @Test
    @DisplayName("메뉴별 레시피 중복 저장 거부")
    void 메뉴별_레시피_중복_저장_거부() {
        Recipe recipe = 저장한_레시피();

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> recipeRepository.saveAndFlush(new Recipe(recipe.getMenu()))
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("uq_recipes_menu");
    }

    // 별도 레시피에서는 같은 단계 번호를 허용하는지 검증
    @Test
    @DisplayName("다른 레시피의 동일 단계 번호 허용")
    void 다른_레시피의_동일_단계_번호_허용() {
        Recipe first = 저장한_레시피();
        Recipe second = 저장한_레시피();
        entityManager.clear();

        assertThat(recipeStepRepository.findAllWithIngredientsByRecipeId(first.getId()))
                .extracting(RecipeStep::getStepNumber).containsExactly(1);
        assertThat(recipeStepRepository.findAllWithIngredientsByRecipeId(second.getId()))
                .extracting(RecipeStep::getStepNumber).containsExactly(1);
    }

    // 메뉴가 없는 레시피 객체 생성 거부 검증
    @Test
    @DisplayName("레시피의 메뉴 누락 거부")
    void 레시피의_메뉴_누락_거부() {
        assertThatThrownBy(() ->
                new Recipe(null)).isInstanceOf(IllegalArgumentException.class);
    }

    // 설명이 비어 있거나 공백만 있는 단계 생성 거부 검증
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t\n"})
    @DisplayName("조리 설명 누락과 공백 거부")
    void 조리_설명_누락과_공백_거부(String instruction) {
        Recipe recipe = new Recipe(저장한_메뉴());

        assertThatThrownBy(() -> recipe.addStep(instruction, Set.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(recipe.getSteps()).isEmpty();
    }

    // 조리 단계의 소속 레시피와 사용 재료 목록 누락 거부 검증
    @Test
    @DisplayName("조리 단계의 레시피와 재료 목록 누락 거부")
    void 조리_단계의_레시피와_재료_목록_누락_거부() {
        Recipe recipe = new Recipe(저장한_메뉴());

        assertThatThrownBy(() -> new RecipeStep(null, 1, "잠시 기다린다.", Set.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> recipe.addStep("잠시 기다린다.", null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 직접 단계 객체를 구성해도 0 이하 번호 거부 검증
    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    @DisplayName("0 이하 조리 단계 번호의 생성 거부")
    void 영_이하_조리_단계_번호의_생성_거부(int number) {
        Recipe recipe = new Recipe(저장한_메뉴());

        assertThatThrownBy(() -> new RecipeStep(recipe, number, "잠시 기다린다.", Set.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 사용 재료 목록 안의 누락 또는 0 이하 ID 거부 검증
    @ParameterizedTest
    @NullSource
    @ValueSource(longs = {0, -1})
    @DisplayName("사용 재료 ID 누락과 양수 조건 검증")
    void 사용_재료_ID_누락과_양수_조건_검증(Long ingredientId) {
        Recipe recipe = new Recipe(저장한_메뉴());
        Set<Long> ids = new HashSet<>();
        ids.add(ingredientId);

        assertThatThrownBy(() -> recipe.addStep("양파를 썬다.", ids))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(recipe.getSteps()).isEmpty();
    }

    // 전달한 재료 목록의 변경 영향 차단과 반환 목록의 직접 변경 거부 검증
    @Test
    @DisplayName("사용 재료 목록 복사와 외부 변경 거부")
    void 사용_재료_목록_복사와_외부_변경_거부() {
        Recipe recipe = new Recipe(저장한_메뉴());
        Long onionId = 재료("양파").getId();
        Set<Long> ids = new HashSet<>(Set.of(onionId));
        recipe.addStep("양파를 썬다.", ids);

        ids.clear();

        assertThat(recipe.getSteps().get(0).getIngredientIds()).containsExactly(onionId);
        assertThatThrownBy(() -> recipe.getSteps().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> recipe.getSteps().get(0).getIngredientIds().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    // 같은 레시피의 단계 번호 중복을 직접 SQL 저장에서도 거부하는지 검증
    @Test
    @DisplayName("조리 단계 번호의 DB 중복 저장 거부")
    void 조리_단계_번호의_DB_중복_저장_거부() {
        Recipe recipe = 저장한_레시피();

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(
                        "INSERT INTO recipe_steps (recipe_id, step_number, instruction) VALUES (?, 1, '양파를 썬다.')",
                        recipe.getId()
                )
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("uq_recipe_steps_recipe_number");
    }

    // 한 단계에 같은 사용 재료를 중복 연결하는 직접 SQL 저장 거부 검증
    @Test
    @DisplayName("단계별 사용 재료의 DB 중복 저장 거부")
    void 단계별_사용_재료의_DB_중복_저장_거부() {
        Recipe recipe = 저장한_레시피();
        RecipeStep step = recipe.getSteps().get(0);

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(
                        "INSERT INTO recipe_step_ingredients (recipe_step_id, ingredient_id) VALUES (?, ?)",
                        step.getId(),
                        재료("양파").getId()
                )
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("pk_recipe_step_ingredients");
    }

    // 엔티티 생성자를 거치지 않은 설명 누락과 공백 입력의 DB 저장 거부 검증
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t\n"})
    @DisplayName("조리 설명 누락과 공백의 DB 저장 거부")
    void 조리_설명_누락과_공백의_DB_저장_거부(String instruction) {
        Recipe recipe = 저장한_레시피();

        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE recipe_steps SET instruction = ? WHERE recipe_id = ?",
                instruction,
                recipe.getId()
        )).isInstanceOf(DataIntegrityViolationException.class);
    }

    // 직접 SQL 입력에서도 단계 번호 필수값과 양수 조건 적용 검증
    @ParameterizedTest
    @NullSource
    @ValueSource(ints = {0, -1})
    @DisplayName("조리 단계 번호 누락과 범위 오류의 DB 저장 거부")
    void 조리_단계_번호_누락과_범위_오류의_DB_저장_거부(Integer number) {
        Recipe recipe = 저장한_레시피();

        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE recipe_steps SET step_number = ? WHERE recipe_id = ?",
                number,
                recipe.getId()
        )).isInstanceOf(DataIntegrityViolationException.class);
    }

    // 메뉴와 레시피, 조리 단계 및 공통 재료 참조에 대한 DB 제약 검증
    @ParameterizedTest
    @CsvSource({
            "recipes, meal_plan_menu_id, fk_recipes_menu",
            "recipe_steps, recipe_id, fk_recipe_steps_recipe",
            "recipe_step_ingredients, recipe_step_id, fk_recipe_step_ingredients_step",
            "recipe_step_ingredients, ingredient_id, fk_recipe_step_ingredients_ingredient"
    })
    @DisplayName("레시피와 단계 및 사용 재료의 DB 참조 무결성")
    void 레시피와_단계_및_사용_재료의_DB_참조_무결성(String table, String column, String constraint) {
        Recipe recipe = 저장한_레시피();
        Long key = table.equals("recipes") ? recipe.getId() : recipe.getSteps().get(0).getId();
        // 두 재료를 같은 ID로 바꿔 중복 제약에 먼저 걸리지 않도록 한 행만 변경
        boolean ingredientTable = table.equals("recipe_step_ingredients");
        String condition = ingredientTable ? "recipe_step_id = ? AND ingredient_id = ?" : "id = ?";
        Object[] arguments = ingredientTable
                ? new Object[]{key, 재료("양파").getId()} : new Object[]{key};
        String sql = "UPDATE " + table + " SET " + column + " = -1 WHERE " + condition;

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(sql, arguments)
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains(constraint);
    }

    // 메뉴 교체 시 해당 레시피와 조리 단계 및 사용 재료 연결 삭제 검증
    @Test
    @DisplayName("메뉴 교체 시 레시피와 단계 및 사용 재료 연쇄 삭제")
    void 메뉴_교체_시_레시피와_단계_및_사용_재료_연쇄_삭제() {
        Recipe recipe = 저장한_레시피();
        Recipe other = 저장한_레시피();
        Long stepId = recipe.getSteps().get(0).getId();
        Long dayId = recipe.getMenu().getDay().getId();
        // 별도 요청의 메뉴 교체를 재현하도록 저장 후 기존 객체와 분리해 다시 조회
        entityManager.clear();
        MealPlanDay day = entityManager.find(MealPlanDay.class, dayId);

        day.replaceContents(MealPlanDayType.ONE, List.of());
        mealPlanRepository.flush();
        entityManager.clear();

        assertThat(recipeRepository.findById(recipe.getId())).isEmpty();
        assertThat(recipeStepRepository.findById(stepId)).isEmpty();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM recipe_step_ingredients WHERE recipe_step_id = ?",
                Long.class,
                stepId
        )).isZero();
        assertThat(recipeRepository.findById(other.getId())).isPresent();
        assertThat(ingredientRepository.findById(재료("양파").getId())).isPresent();
    }

    // 사용자 삭제에서 메뉴를 거쳐 레시피 하위 행까지 DB 연쇄 삭제 적용 검증
    @Test
    @DisplayName("사용자 삭제 시 레시피 하위 데이터 연쇄 삭제")
    void 사용자_삭제_시_레시피_하위_데이터_연쇄_삭제() {
        Recipe recipe = 저장한_레시피();
        Long userId = recipe.getMenu().getDay().getMealPlan().getUser().getId();
        Long stepId = recipe.getSteps().get(0).getId();
        entityManager.clear();

        jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);

        assertThat(recipeRepository.findById(recipe.getId())).isEmpty();
        assertThat(recipeStepRepository.findById(stepId)).isEmpty();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM recipe_step_ingredients WHERE recipe_step_id = ?",
                Long.class,
                stepId
        )).isZero();
    }

    // 조리 단계 하나와 사용 재료를 가진 테스트용 레시피 저장
    private Recipe 저장한_레시피() {
        Recipe recipe = new Recipe(저장한_메뉴());
        recipe.addStep(
                "양파를 썰어 소금과 함께 볶는다.",
                Set.of(재료("양파").getId(), 재료("소금").getId())
        );
        return recipeRepository.saveAndFlush(recipe);
    }

    // 사용자별 테스트 계획과 월요일 메뉴 저장
    private MealPlanMenu 저장한_메뉴() {
        User user = userRepository.saveAndFlush(new User(
                "recipe-" + UUID.randomUUID() + "@example.com",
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
        MealPlanDay day = new MealPlanDay(plan, DayOfWeek.MONDAY, MealPlanDayType.ONE, List.of());
        MealPlanMenu menu = new MealPlanMenu(
                day,
                "양파볶음",
                10,
                false,
                0,
                List.of(
                        new MealPlanIngredient(재료("양파"), new BigDecimal("30")),
                        new MealPlanIngredient(재료("소금"), new BigDecimal("1"))
                )
        );
        day.addMenu(menu);
        plan.addDay(day);
        mealPlanRepository.saveAndFlush(plan);
        return menu;
    }

    // 초기 데이터의 이름으로 테스트 대상 재료 조회
    private Ingredient 재료(String name) {
        return ingredientRepository.findAll().stream()
                .filter(ingredient -> ingredient.getName().equals(name))
                .findFirst()
                .orElseThrow();
    }
}
