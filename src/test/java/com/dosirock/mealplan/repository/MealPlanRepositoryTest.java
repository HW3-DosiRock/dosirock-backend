package com.dosirock.mealplan.repository;

import com.dosirock.mealplan.domain.MealPlan;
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

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

// 실제 PostgreSQL의 주간 계획 저장과 조회, 대상 주와 저장 상태 및 DB 제약 검증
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
    private EntityManager entityManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    // 사용자와 대상 주 및 초기 상태의 저장과 재조회 검증
    @Test
    @DisplayName("주간 계획의 저장과 조회")
    void 주간_계획의_저장과_조회() {
        User user = 사용자();
        MealPlan saved = mealPlanRepository.saveAndFlush(new MealPlan(user, WEEK_START_DATE));
        entityManager.clear();

        MealPlan found = mealPlanRepository.findById(saved.getId()).orElseThrow();

        assertThat(found.getUser().getId()).isEqualTo(user.getId());
        assertThat(found.getWeekStartDate()).isEqualTo(WEEK_START_DATE);
        assertThat(found.getStatus()).isEqualTo(MealPlanStatus.DRAFT);
        assertThat(found.getCreatedAt()).isNotNull();
        assertThat(found.getUpdatedAt()).isNotNull();
    }

    // 계획 생성의 필수 사용자와 대상 주 누락 거부 검증
    @Test
    @DisplayName("주간 계획의 사용자와 대상 주 누락 거부")
    void 주간_계획의_사용자와_대상_주_누락_거부() {
        User user = 사용자();

        assertThrows(IllegalArgumentException.class, () -> new MealPlan(null, WEEK_START_DATE));
        assertThrows(IllegalArgumentException.class, () -> new MealPlan(user, null));
    }

    // 월요일 앞뒤 날짜를 포함한 월요일 이외 대상 주의 생성 거부 검증
    @ParameterizedTest
    @ValueSource(ints = {-1, 1, 2, 3, 4, 5})
    @DisplayName("월요일 이외 대상 주 시작일의 생성 거부")
    void 월요일_이외_대상_주_시작일의_생성_거부(int dayOffset) {
        User user = 사용자();
        LocalDate notMonday = WEEK_START_DATE.plusDays(dayOffset);

        assertThrows(IllegalArgumentException.class, () -> new MealPlan(user, notMonday));
    }

    // 사용자와 대상 주 조합당 계획 한 건 제한 확인
    @Test
    @DisplayName("동일 사용자와 대상 주 조합의 중복 저장 거부")
    void 동일_사용자와_대상_주_조합의_중복_저장_거부() {
        User user = 사용자();
        mealPlanRepository.saveAndFlush(new MealPlan(user, WEEK_START_DATE));

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> mealPlanRepository.saveAndFlush(new MealPlan(user, WEEK_START_DATE))
        );

        assertThat(exception.getMostSpecificCause().getMessage())
                .contains("uq_meal_plans_user_week");
    }

    // 동일 사용자의 다른 주와 다른 사용자의 같은 주 계획 저장 허용 검증
    @Test
    @DisplayName("다른 사용자와 다른 대상 주의 계획 저장")
    void 다른_사용자와_다른_대상_주의_계획_저장() {
        User user = 사용자();
        mealPlanRepository.saveAndFlush(new MealPlan(user, WEEK_START_DATE));
        mealPlanRepository.saveAndFlush(new MealPlan(user, WEEK_START_DATE.plusWeeks(1)));
        mealPlanRepository.saveAndFlush(new MealPlan(사용자(), WEEK_START_DATE));

        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM meal_plans WHERE user_id = ?", Integer.class, user.getId());

        assertThat(count).isEqualTo(2);
    }

    // 사용자와 대상 주 기준 조회의 결과 부재와 다른 사용자 계획 제외 검증
    @Test
    @DisplayName("사용자와 대상 주 기준 조회의 범위 분리")
    void 사용자와_대상_주_기준_조회의_범위_분리() {
        MealPlan saved = mealPlanRepository.saveAndFlush(new MealPlan(사용자(), WEEK_START_DATE));
        Long userId = saved.getUser().getId();
        User other = 사용자();

        assertThat(mealPlanRepository.findByUserIdAndWeekStartDate(userId, WEEK_START_DATE)).contains(saved);
        assertThat(mealPlanRepository.findByUserIdAndWeekStartDate(userId, WEEK_START_DATE.plusWeeks(1))).isEmpty();
        assertThat(mealPlanRepository.findByUserIdAndWeekStartDate(other.getId(), WEEK_START_DATE)).isEmpty();
    }

    // SQL 직접 입력의 필수값 누락 거부 검증
    @ParameterizedTest
    @ValueSource(strings = {"week_start_date", "status"})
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
        MealPlan saved = mealPlanRepository.saveAndFlush(new MealPlan(user, WEEK_START_DATE));
        entityManager.clear();

        jdbcTemplate.update("DELETE FROM users WHERE id = ?", user.getId());

        assertThat(mealPlanRepository.findById(saved.getId())).isEmpty();
    }

    // 제약 검증의 기준이 되는 정상 주간 계획 저장
    private MealPlan 주간_계획() {
        return mealPlanRepository.saveAndFlush(new MealPlan(사용자(), WEEK_START_DATE));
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
