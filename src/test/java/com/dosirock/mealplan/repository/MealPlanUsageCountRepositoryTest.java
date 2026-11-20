package com.dosirock.mealplan.repository;

import com.dosirock.mealplan.domain.MealPlanUsageCount;
import com.dosirock.mealplan.domain.MealPlanUsageScope;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

// 실제 PostgreSQL의 이용 횟수 저장과 조회, 집계 구분 분리 및 DB 제약 검증
@SpringBootTest
@Transactional // 테스트 사용자와 이용 기록만 롤백하고 기존 초기 데이터 유지
class MealPlanUsageCountRepositoryTest {

    // 이용 횟수 집계의 기준이 되는 한국 날짜
    private static final LocalDate USAGE_DATE = LocalDate.of(2026, 11, 19);

    @Autowired
    private MealPlanUsageCountRepository mealPlanUsageCountRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    // 최초 기록의 0회 시작과 증가 후 재조회 검증
    @Test
    @DisplayName("이용 횟수 기록의 저장과 증가 후 조회")
    void 이용_횟수_기록의_저장과_증가_후_조회() {
        User user = 사용자();
        MealPlanUsageCount saved = mealPlanUsageCountRepository.saveAndFlush(
                new MealPlanUsageCount(user, USAGE_DATE, MealPlanUsageScope.TOTAL));
        assertThat(saved.getSuccessCount()).isZero();
        saved.increase();
        mealPlanUsageCountRepository.flush();
        entityManager.clear();

        MealPlanUsageCount found = mealPlanUsageCountRepository
                .findByUserIdAndUsageDateAndScope(user.getId(), USAGE_DATE, MealPlanUsageScope.TOTAL)
                .orElseThrow();

        assertThat(found.getUser().getId()).isEqualTo(user.getId());
        assertThat(found.getUsageDate()).isEqualTo(USAGE_DATE);
        assertThat(found.getScope()).isEqualTo(MealPlanUsageScope.TOTAL);
        assertThat(found.getSuccessCount()).isEqualTo(1);
    }

    // 생성의 필수 사용자와 날짜 및 집계 구분 누락 거부 검증
    @Test
    @DisplayName("이용 횟수 기록의 필수값 누락 거부")
    void 이용_횟수_기록의_필수값_누락_거부() {
        User user = 사용자();

        assertThrows(IllegalArgumentException.class,
                () -> new MealPlanUsageCount(null, USAGE_DATE, MealPlanUsageScope.TOTAL));
        assertThrows(IllegalArgumentException.class,
                () -> new MealPlanUsageCount(user, null, MealPlanUsageScope.TOTAL));
        assertThrows(IllegalArgumentException.class,
                () -> new MealPlanUsageCount(user, USAGE_DATE, null));
    }

    // 정의된 모든 집계 구분의 저장 검증
    @ParameterizedTest
    @EnumSource(MealPlanUsageScope.class)
    @DisplayName("집계 구분별 기록 저장과 조회")
    void 집계_구분별_기록_저장과_조회(MealPlanUsageScope scope) {
        User user = 사용자();
        mealPlanUsageCountRepository.saveAndFlush(new MealPlanUsageCount(user, USAGE_DATE, scope));
        entityManager.clear();

        assertThat(mealPlanUsageCountRepository
                .findByUserIdAndUsageDateAndScope(user.getId(), USAGE_DATE, scope)).isPresent();
    }

    // 같은 사용자와 날짜의 집계 구분 독립 저장과 다른 날짜 및 사용자 분리 검증
    @Test
    @DisplayName("사용자와 날짜 및 집계 구분의 독립 집계")
    void 사용자와_날짜_및_집계_구분의_독립_집계() {
        User user = 사용자();
        mealPlanUsageCountRepository.saveAndFlush(
                new MealPlanUsageCount(user, USAGE_DATE, MealPlanUsageScope.TOTAL));
        mealPlanUsageCountRepository.saveAndFlush(
                new MealPlanUsageCount(user, USAGE_DATE, MealPlanUsageScope.WEEKLY_RESUGGESTION));
        mealPlanUsageCountRepository.saveAndFlush(
                new MealPlanUsageCount(user, USAGE_DATE.plusDays(1), MealPlanUsageScope.TOTAL));
        mealPlanUsageCountRepository.saveAndFlush(
                new MealPlanUsageCount(사용자(), USAGE_DATE, MealPlanUsageScope.TOTAL));

        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM meal_plan_usage_counts WHERE user_id = ?", Integer.class, user.getId());

        assertThat(count).isEqualTo(3);
    }

    // 사용자와 날짜가 같은 모든 구분의 일괄 조회와 다른 기록 제외 검증
    @Test
    @DisplayName("사용자와 날짜 기준 집계 기록의 일괄 조회")
    void 사용자와_날짜_기준_집계_기록의_일괄_조회() {
        User user = 사용자();
        MealPlanUsageCount total = mealPlanUsageCountRepository.save(
                new MealPlanUsageCount(user, USAGE_DATE, MealPlanUsageScope.TOTAL));
        MealPlanUsageCount weekly = mealPlanUsageCountRepository.save(
                new MealPlanUsageCount(user, USAGE_DATE, MealPlanUsageScope.WEEKLY_RESUGGESTION));
        MealPlanUsageCount monday = mealPlanUsageCountRepository.save(
                new MealPlanUsageCount(user, USAGE_DATE, MealPlanUsageScope.DAY_RESUGGESTION_MONDAY));
        mealPlanUsageCountRepository.save(
                new MealPlanUsageCount(user, USAGE_DATE.plusDays(1), MealPlanUsageScope.TOTAL));
        mealPlanUsageCountRepository.save(
                new MealPlanUsageCount(사용자(), USAGE_DATE, MealPlanUsageScope.TOTAL));
        mealPlanUsageCountRepository.flush();
        entityManager.clear();

        List<MealPlanUsageCount> found = mealPlanUsageCountRepository
                .findAllByUserIdAndUsageDate(user.getId(), USAGE_DATE);

        assertThat(found).extracting(MealPlanUsageCount::getId)
                .containsExactlyInAnyOrder(total.getId(), weekly.getId(), monday.getId());
        assertThat(found).allSatisfy(usage -> {
            assertThat(usage.getUser().getId()).isEqualTo(user.getId());
            assertThat(usage.getUsageDate()).isEqualTo(USAGE_DATE);
        });
        assertThat(mealPlanUsageCountRepository.findAllByUserIdAndUsageDate(user.getId(), USAGE_DATE.minusDays(1)))
                .isEmpty();
    }

    // 사용자와 날짜 및 집계 구분 조합당 기록 한 건 제한 확인
    @Test
    @DisplayName("동일 사용자와 날짜 및 집계 구분의 중복 저장 거부")
    void 동일_사용자와_날짜_및_집계_구분의_중복_저장_거부() {
        User user = 사용자();
        mealPlanUsageCountRepository.saveAndFlush(
                new MealPlanUsageCount(user, USAGE_DATE, MealPlanUsageScope.TOTAL));

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> mealPlanUsageCountRepository.saveAndFlush(
                        new MealPlanUsageCount(user, USAGE_DATE, MealPlanUsageScope.TOTAL))
        );

        assertThat(exception.getMostSpecificCause().getMessage())
                .contains("uq_meal_plan_usage_counts_user_date_scope");
    }

    // SQL 직접 입력의 음수 이용 횟수 거부 검증
    @Test
    @DisplayName("음수 이용 횟수의 저장 거부")
    void 음수_이용_횟수의_저장_거부() {
        MealPlanUsageCount saved = 이용_기록();

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(
                        "UPDATE meal_plan_usage_counts SET success_count = -1 WHERE id = ?", saved.getId())
        );

        assertThat(exception.getMostSpecificCause().getMessage())
                .contains("chk_meal_plan_usage_counts_count");
    }

    // 정의되지 않은 집계 구분의 저장 거부 검증
    @ParameterizedTest
    @ValueSource(strings = {"DAY_RESUGGESTION_SATURDAY", "UNKNOWN"})
    @DisplayName("허용되지 않은 집계 구분의 저장 거부")
    void 허용되지_않은_집계_구분의_저장_거부(String scope) {
        MealPlanUsageCount saved = 이용_기록();

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(
                        "UPDATE meal_plan_usage_counts SET scope = ? WHERE id = ?", scope, saved.getId())
        );

        assertThat(exception.getMostSpecificCause().getMessage())
                .contains("chk_meal_plan_usage_counts_scope");
    }

    // 존재하지 않는 사용자 참조의 저장 거부 검증
    @Test
    @DisplayName("이용 기록의 사용자 참조 무결성")
    void 이용_기록의_사용자_참조_무결성() {
        MealPlanUsageCount saved = 이용_기록();

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(
                        "UPDATE meal_plan_usage_counts SET user_id = -1 WHERE id = ?", saved.getId())
        );

        assertThat(exception.getMostSpecificCause().getMessage())
                .contains("fk_meal_plan_usage_counts_user");
    }

    // 사용자 삭제 시 이용 이력의 DB 연쇄 삭제 검증
    @Test
    @DisplayName("사용자 삭제 시 이용 이력 연쇄 삭제")
    void 사용자_삭제_시_이용_이력_연쇄_삭제() {
        User user = 사용자();
        MealPlanUsageCount saved = mealPlanUsageCountRepository.saveAndFlush(
                new MealPlanUsageCount(user, USAGE_DATE, MealPlanUsageScope.TOTAL));
        entityManager.clear();

        jdbcTemplate.update("DELETE FROM users WHERE id = ?", user.getId());

        assertThat(mealPlanUsageCountRepository.findById(saved.getId())).isEmpty();
    }

    // 제약 검증의 기준이 되는 정상 이용 기록 저장
    private MealPlanUsageCount 이용_기록() {
        return mealPlanUsageCountRepository.saveAndFlush(
                new MealPlanUsageCount(사용자(), USAGE_DATE, MealPlanUsageScope.TOTAL));
    }

    // Repository 저장 검증용 사용자 생성
    private User 사용자() {
        return userRepository.saveAndFlush(new User(
                "mealplan-usage-" + UUID.randomUUID() + "@example.com",
                "encoded-password",
                "테스트사용자",
                Instant.parse("2026-11-06T00:00:00Z")
        ));
    }
}
