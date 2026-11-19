package com.dosirock.mealplan.repository;

import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.mealplan.domain.MealPlan;
import com.dosirock.mealplan.domain.MealPlanDay;
import com.dosirock.mealplan.domain.MealPlanDayType;
import com.dosirock.mealplan.domain.MealPlanIngredient;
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

// 실제 PostgreSQL의 요일 구성과 상비 반찬 저장, 일괄 조회 및 DB 제약 검증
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
