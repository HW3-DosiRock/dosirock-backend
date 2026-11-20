package com.dosirock.mealplan.repository;

import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.mealplan.domain.MealPlan;
import com.dosirock.mealplan.domain.MealPlanDay;
import com.dosirock.mealplan.domain.MealPlanDayType;
import com.dosirock.mealplan.domain.MealPlanIngredient;
import com.dosirock.mealplan.domain.MealPlanMenu;
import com.dosirock.mealplan.domain.MealPlanStatus;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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
import static org.junit.jupiter.api.Assertions.assertThrows;

// 실제 PostgreSQL의 주간 계획과 추천 조건 저장, 소유 조회 및 하위 구성의 DB 제약 검증
@SpringBootTest
@Transactional // 테스트 사용자와 주간 계획만 롤백하고 기존 초기 데이터 유지
class MealPlanRepositoryTest {

    // 계획 검증의 기준이 되는 대상 주 시작일 (월요일)
    private static final LocalDate WEEK_START_DATE = LocalDate.of(2026, 11, 23);

    @Autowired
    private MealPlanRepository mealPlanRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    // 사용자와 대상 주 및 초기 상태의 저장과 재조회 검증
    @Test
    @DisplayName("주간 계획의 저장과 조회")
    void 주간_계획의_저장과_조회() {
        User user = 사용자();
        MealPlan saved = mealPlanRepository.saveAndFlush(계획(user, WEEK_START_DATE));
        entityManager.clear();

        MealPlan found = mealPlanRepository.findById(saved.getId()).orElseThrow();

        assertThat(found.getUser().getId()).isEqualTo(user.getId());
        assertThat(found.getWeekStartDate()).isEqualTo(WEEK_START_DATE);
        assertThat(found.getStatus()).isEqualTo(MealPlanStatus.DRAFT);
        assertThat(found.getCreatedAt()).isNotNull();
        assertThat(found.getUpdatedAt()).isNotNull();
    }

    // 초안에서 확정으로 전환한 상태의 저장과 반복 확정의 시간 유지 검증
    @Test
    @DisplayName("계획 확정 저장과 반복 확정의 수정 시각 유지")
    void 계획_확정_저장과_반복_확정의_수정_시각_유지() {
        MealPlan plan = mealPlanRepository.saveAndFlush(계획(사용자(), WEEK_START_DATE));
        plan.confirm();
        mealPlanRepository.flush();
        entityManager.clear();

        MealPlan confirmed = mealPlanRepository.findById(plan.getId()).orElseThrow();
        Instant updatedAt = confirmed.getUpdatedAt();
        confirmed.confirm();
        mealPlanRepository.flush();

        assertThat(confirmed.getStatus()).isEqualTo(MealPlanStatus.CONFIRMED);
        assertThat(confirmed.getUpdatedAt()).isEqualTo(updatedAt);
    }

    // 계획 생성의 필수 사용자와 대상 주 누락 거부 검증
    @Test
    @DisplayName("주간 계획의 사용자와 대상 주 누락 거부")
    void 주간_계획의_사용자와_대상_주_누락_거부() {
        User user = 사용자();

        assertThrows(IllegalArgumentException.class, () -> 계획(null, WEEK_START_DATE));
        assertThrows(IllegalArgumentException.class, () -> 계획(user, null));
    }

    // 월요일 앞뒤 날짜를 포함한 월요일 이외 대상 주의 생성 거부 검증
    @ParameterizedTest
    @ValueSource(ints = {-1, 1, 2, 3, 4, 5})
    @DisplayName("월요일 이외 대상 주 시작일의 생성 거부")
    void 월요일_이외_대상_주_시작일의_생성_거부(int dayOffset) {
        User user = 사용자();
        LocalDate notMonday = WEEK_START_DATE.plusDays(dayOffset);

        assertThrows(IllegalArgumentException.class, () -> 계획(user, notMonday));
    }

    // 사용자와 대상 주 조합당 계획 한 건 제한 확인
    @Test
    @DisplayName("동일 사용자와 대상 주 조합의 중복 저장 거부")
    void 동일_사용자와_대상_주_조합의_중복_저장_거부() {
        User user = 사용자();
        mealPlanRepository.saveAndFlush(계획(user, WEEK_START_DATE));

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> mealPlanRepository.saveAndFlush(계획(user, WEEK_START_DATE))
        );

        assertThat(exception.getMostSpecificCause().getMessage())
                .contains("uq_meal_plans_user_week");
    }

    // 동일 사용자의 다른 주와 다른 사용자의 같은 주 계획 저장 허용 검증
    @Test
    @DisplayName("다른 사용자와 다른 대상 주의 계획 저장")
    void 다른_사용자와_다른_대상_주의_계획_저장() {
        User user = 사용자();
        mealPlanRepository.saveAndFlush(계획(user, WEEK_START_DATE));
        mealPlanRepository.saveAndFlush(계획(user, WEEK_START_DATE.plusWeeks(1)));
        mealPlanRepository.saveAndFlush(계획(사용자(), WEEK_START_DATE));

        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM meal_plans WHERE user_id = ?", Integer.class, user.getId());

        assertThat(count).isEqualTo(2);
    }

    // 사용자와 대상 주 기준 조회의 결과 부재와 다른 사용자 계획 제외 검증
    @Test
    @DisplayName("사용자와 대상 주 기준 조회의 범위 분리")
    void 사용자와_대상_주_기준_조회의_범위_분리() {
        MealPlan saved = mealPlanRepository.saveAndFlush(계획(사용자(), WEEK_START_DATE));
        Long userId = saved.getUser().getId();
        User other = 사용자();

        assertThat(mealPlanRepository.findByUserIdAndWeekStartDate(userId, WEEK_START_DATE)).contains(saved);
        assertThat(mealPlanRepository.findByUserIdAndWeekStartDate(userId, WEEK_START_DATE.plusWeeks(1))).isEmpty();
        assertThat(mealPlanRepository.findByUserIdAndWeekStartDate(other.getId(), WEEK_START_DATE)).isEmpty();
        assertThat(mealPlanRepository.findByIdAndUserId(saved.getId(), userId)).contains(saved);
        assertThat(mealPlanRepository.findByIdAndUserId(saved.getId(), other.getId())).isEmpty();
    }

    // SQL 직접 입력의 필수값 누락 거부 검증
    @ParameterizedTest
    @ValueSource(strings = {"week_start_date", "status", "include_soup", "inventory_version"})
    @DisplayName("필수값을 비운 저장 거부")
    void 필수값을_비운_저장_거부(String column) {
        MealPlan saved = 주간_계획();

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(
                        "UPDATE meal_plans SET " + column + " = NULL WHERE id = ?", saved.getId())
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains(column);
    }

    // 엔티티 검증을 거치지 않은 SQL 직접 입력의 월요일 제약 검증
    @Test
    @DisplayName("월요일 이외 대상 주 시작일의 DB 저장 거부")
    void 월요일_이외_대상_주_시작일의_DB_저장_거부() {
        MealPlan saved = 주간_계획();

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update("UPDATE meal_plans SET week_start_date = ? WHERE id = ?",
                        WEEK_START_DATE.plusDays(1), saved.getId())
        );

        assertThat(exception.getMostSpecificCause().getMessage())
                .contains("chk_meal_plans_week_start_monday");
    }

    // 응답 전용 상태와 정의되지 않은 상태의 저장 거부 검증
    @ParameterizedTest
    @ValueSource(strings = {"NONE", "GENERATING", "READY", "UNKNOWN"})
    @DisplayName("저장 대상이 아닌 상태의 저장 거부")
    void 저장_대상이_아닌_상태의_저장_거부(String status) {
        MealPlan saved = 주간_계획();

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(
                        "UPDATE meal_plans SET status = ? WHERE id = ?", status, saved.getId())
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("chk_meal_plans_status");
    }

    // 확정 상태 값의 DB 저장 허용과 엔티티 매핑 검증
    @Test
    @DisplayName("확정 상태의 저장과 조회")
    void 확정_상태의_저장과_조회() {
        MealPlan saved = 주간_계획();
        jdbcTemplate.update("UPDATE meal_plans SET status = 'CONFIRMED' WHERE id = ?", saved.getId());
        entityManager.clear();

        assertThat(mealPlanRepository.findById(saved.getId()).orElseThrow().getStatus())
                .isEqualTo(MealPlanStatus.CONFIRMED);
    }

    // 존재하지 않는 사용자 참조의 저장 거부 검증
    @Test
    @DisplayName("계획의 사용자 참조 무결성")
    void 계획의_사용자_참조_무결성() {
        MealPlan saved = 주간_계획();

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update("UPDATE meal_plans SET user_id = -1 WHERE id = ?", saved.getId())
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("fk_meal_plans_user");
    }

    // 사용자 삭제 시 주간 계획의 DB 연쇄 삭제 검증
    @Test
    @DisplayName("사용자 삭제 시 주간 계획 연쇄 삭제")
    void 사용자_삭제_시_주간_계획_연쇄_삭제() {
        User user = 사용자();
        MealPlan saved = mealPlanRepository.saveAndFlush(계획(user, WEEK_START_DATE));
        entityManager.clear();

        jdbcTemplate.update("DELETE FROM users WHERE id = ?", user.getId());

        assertThat(mealPlanRepository.findById(saved.getId())).isEmpty();
    }

    // 생성 당시 조건과 재고 버전의 저장 및 빈 선택 목록 허용 검증
    @ParameterizedTest
    @ValueSource(longs = {0, 7})
    @DisplayName("추천 조건과 생성 재고 버전의 저장 및 조회")
    void 추천_조건과_생성_재고_버전의_저장_및_조회(long inventoryVersion) {
        Ingredient onion = 재료("양파");
        Ingredient egg = 재료("달걀");
        MealPlan saved = mealPlanRepository.saveAndFlush(new MealPlan(
                사용자(),
                WEEK_START_DATE,
                true,
                inventoryVersion,
                Set.of(onion),
                Set.of(onion, egg)
        ));
        entityManager.clear();

        MealPlan found = mealPlanRepository.findById(saved.getId()).orElseThrow();

        assertThat(found.isIncludeSoup()).isTrue();
        assertThat(found.getInventoryVersion()).isEqualTo(inventoryVersion);
        assertThat(found.getPriorityIngredients()).extracting(Ingredient::getId).containsExactly(onion.getId());
        assertThat(found.getPreferredIngredients()).extracting(Ingredient::getId)
                .containsExactlyInAnyOrder(onion.getId(), egg.getId());
        assertThat(주간_계획().getPriorityIngredients()).isEmpty();
    }

    // 생성자의 음수 버전과 추천 조건 목록 및 항목 누락 거부 검증
    @Test
    @DisplayName("음수 재고 버전과 추천 조건 누락의 생성 거부")
    void 음수_재고_버전과_추천_조건_누락의_생성_거부() {
        User user = 사용자();
        Set<Ingredient> nullItem = new HashSet<>();
        nullItem.add(null);

        assertThrows(IllegalArgumentException.class, () -> new MealPlan(
                user,
                WEEK_START_DATE,
                false,
                -1,
                Set.of(),
                Set.of()
        ));
        assertThrows(IllegalArgumentException.class, () -> new MealPlan(
                user,
                WEEK_START_DATE,
                false,
                0,
                null,
                Set.of()
        ));
        assertThrows(IllegalArgumentException.class, () -> new MealPlan(
                user,
                WEEK_START_DATE,
                false,
                0,
                Set.of(),
                null
        ));
        assertThrows(IllegalArgumentException.class, () -> new MealPlan(
                user,
                WEEK_START_DATE,
                false,
                0,
                nullItem,
                Set.of()
        ));
        assertThrows(IllegalArgumentException.class, () -> new MealPlan(
                user,
                WEEK_START_DATE,
                false,
                0,
                Set.of(),
                nullItem
        ));
    }

    // SQL 직접 변경에 대한 음수 버전 거부 검증
    @Test
    @DisplayName("음수 재고 버전의 DB 저장 거부")
    void 음수_재고_버전의_DB_저장_거부() {
        MealPlan saved = 주간_계획();

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update("UPDATE meal_plans SET inventory_version = -1 WHERE id = ?", saved.getId())
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("chk_meal_plans_inventory_version");
    }

    // 사용자 또는 계획 삭제부터 요일과 메뉴, 재료 및 선택 목록까지의 DB 연쇄 삭제 검증
    @ParameterizedTest
    @ValueSource(strings = {"users", "meal_plans"})
    @DisplayName("사용자 또는 계획 삭제 시 전체 하위 구성 연쇄 삭제")
    void 사용자_또는_계획_삭제_시_전체_하위_구성_연쇄_삭제(String table) {
        User user = 사용자();
        Ingredient onion = 재료("양파");
        Ingredient kimchi = 재료("김치");
        MealPlan plan = new MealPlan(
                user,
                WEEK_START_DATE,
                false,
                2,
                Set.of(onion),
                Set.of(kimchi)
        );
        MealPlanDay day = new MealPlanDay(
                plan,
                DayOfWeek.MONDAY,
                MealPlanDayType.SIDE,
                List.of(new MealPlanIngredient(kimchi, BigDecimal.TEN))
        );
        plan.addDay(day);
        MealPlanMenu menu = new MealPlanMenu(
                day,
                "양파볶음",
                10,
                false,
                0,
                List.of(new MealPlanIngredient(onion, BigDecimal.TEN))
        );
        day.addMenu(menu);
        mealPlanRepository.saveAndFlush(plan);
        entityManager.clear();

        Long targetId = table.equals("users") ? user.getId() : plan.getId();
        jdbcTemplate.update("DELETE FROM " + table + " WHERE id = ?", targetId);

        assertThat(mealPlanRepository.findById(plan.getId())).isEmpty();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM meal_plan_days WHERE id = ?", Integer.class, day.getId())).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM meal_plan_menus WHERE id = ?", Integer.class, menu.getId())).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM meal_plan_menu_ingredients WHERE meal_plan_menu_id = ?", Integer.class, menu.getId()))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM meal_plan_ready_sides WHERE meal_plan_day_id = ?", Integer.class, day.getId()))
                .isZero();
        for (String conditionTable : List.of("meal_plan_priority_ingredients", "meal_plan_preferred_ingredients")) {
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM " + conditionTable + " WHERE meal_plan_id = ?", Integer.class, plan.getId()))
                    .isZero();
        }
        assertThat(ingredientRepository.findById(onion.getId())).isPresent();
        assertThat(ingredientRepository.findById(kimchi.getId())).isPresent();
    }

    // 추천 조건 두 목록의 중복 선택에 대한 DB 제약 검증
    @ParameterizedTest
    @ValueSource(strings = {"meal_plan_priority_ingredients", "meal_plan_preferred_ingredients"})
    @DisplayName("추천 조건의 중복 재료 저장 거부")
    void 추천_조건의_중복_재료_저장_거부(String table) {
        MealPlan plan = 주간_계획();
        Long ingredientId = 재료("양파").getId();
        String sql = "INSERT INTO " + table + " (meal_plan_id, ingredient_id) VALUES (?, ?)";
        jdbcTemplate.update(sql, plan.getId(), ingredientId);

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(sql, plan.getId(), ingredientId)
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("pk_" + table);
    }

    // 두 추천 조건 목록의 미등록 재료 참조 거부 검증
    @ParameterizedTest
    @ValueSource(strings = {"meal_plan_priority_ingredients", "meal_plan_preferred_ingredients"})
    @DisplayName("추천 조건의 재료 참조 무결성")
    void 추천_조건의_재료_참조_무결성(String table) {
        MealPlan plan = 주간_계획();

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(
                        "INSERT INTO " + table + " (meal_plan_id, ingredient_id) VALUES (?, -1)", plan.getId())
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("fk_" + table + "_ingredient");
    }

    // 기존 기초 계획 테스트에 필요한 빈 추천 조건과 초기 버전 구성
    private MealPlan 계획(User user, LocalDate weekStartDate) {
        return new MealPlan(
                user,
                weekStartDate,
                false,
                0,
                Set.of(),
                Set.of()
        );
    }

    // 초기 데이터의 이름에 해당하는 재료 조회
    private Ingredient 재료(String name) {
        return ingredientRepository.findAll().stream()
                .filter(ingredient -> ingredient.getName().equals(name))
                .findFirst()
                .orElseThrow();
    }

    // 제약 검증의 기준이 되는 정상 주간 계획 저장
    private MealPlan 주간_계획() {
        return mealPlanRepository.saveAndFlush(계획(사용자(), WEEK_START_DATE));
    }

    // Repository 저장 검증용 사용자 생성
    private User 사용자() {
        return userRepository.saveAndFlush(new User(
                "mealplan-" + UUID.randomUUID() + "@example.com",
                "encoded-password",
                "테스트사용자",
                Instant.parse("2026-11-06T00:00:00Z")
        ));
    }
}
