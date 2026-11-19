package com.dosirock.mealplan.service;

import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.mealplan.domain.MealPlanUsageCount;
import com.dosirock.mealplan.domain.MealPlanUsageScope;
import com.dosirock.mealplan.repository.MealPlanUsageCountRepository;
import com.dosirock.mealplan.service.MealPlanUsageService.DailyUsage;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

// 실제 트랜잭션의 일일 한도 판정과 성공 횟수 증가 및 호출자 롤백 검증
@SpringBootTest
class MealPlanUsageServiceTest {

    // 이용 횟수 집계의 기준이 되는 한국 날짜
    private static final LocalDate USAGE_DATE = LocalDate.of(2026, 11, 19);
    // 하루 전체 한도
    private static final int LIMIT = 15;

    @Autowired
    private MealPlanUsageService mealPlanUsageService;
    @Autowired
    private MealPlanUsageCountRepository mealPlanUsageCountRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private User user;
    private TransactionTemplate transaction;

    // 테스트 자체의 트랜잭션 없이 호출자 트랜잭션과 롤백을 확인할 계정 준비
    @BeforeEach
    void 테스트_계정_준비() {
        transaction = new TransactionTemplate(transactionManager);
        user = userRepository.save(new User(
                "mealplan-usage-service-" + UUID.randomUUID() + "@example.com",
                "encoded-password",
                "돌멩이1",
                Instant.parse("2026-11-06T00:00:00Z")
        ));
    }

    // 커밋된 테스트 계정과 연결된 이용 기록 정리
    @AfterEach
    void 테스트_계정과_이용_기록_정리() {
        userRepository.deleteById(user.getId());
    }

    // 사용 이력이 없는 사용자의 남은 횟수와 기록 미생성 확인
    @Test
    @DisplayName("사용 이력 없는 날짜의 남은 횟수와 기록 미생성")
    void 사용_이력_없는_날짜의_남은_횟수와_기록_미생성() {
        DailyUsage usage = mealPlanUsageService.findTotalUsage(user.getId(), USAGE_DATE);

        assertThat(usage.remainingCount()).isEqualTo(LIMIT);
        assertThat(usage.resetsAt()).isEqualTo(Instant.parse("2026-11-19T15:00:00Z"));
        assertThat(기록_수()).isZero();
    }

    // 한도 미만 사용량의 남은 횟수와 호출 허용 검증
    @ParameterizedTest
    @CsvSource({"0, 15", "1, 14", "14, 1"})
    @DisplayName("한도 미만 사용의 남은 횟수와 호출 허용")
    void 한도_미만_사용의_남은_횟수와_호출_허용(int used, int remaining) {
        사용_횟수_설정(used);

        assertThat(mealPlanUsageService.findTotalUsage(user.getId(), USAGE_DATE).remainingCount())
                .isEqualTo(remaining);
        mealPlanUsageService.ensureTotalAvailable(user.getId(), USAGE_DATE);
    }

    // 한도 도달 시 429 오류 코드와 초기화 시각 안내 확인
    @Test
    @DisplayName("한도 도달의 호출 거부와 초기화 시각 안내")
    void 한도_도달의_호출_거부와_초기화_시각_안내() {
        사용_횟수_설정(LIMIT);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> mealPlanUsageService.ensureTotalAvailable(user.getId(), USAGE_DATE));

        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.MEALPLAN_DAILY_LIMIT_EXCEEDED);
        assertThat(exception.getErrorCode().getStatus().value()).isEqualTo(429);
        assertThat(exception.getDetails())
                .isEqualTo(Map.of("resetsAt", Instant.parse("2026-11-19T15:00:00Z")));
        assertThat(mealPlanUsageService.findTotalUsage(user.getId(), USAGE_DATE).remainingCount()).isZero();
    }

    // 기록이 없는 최초 증가의 1회 저장 확인
    @Test
    @DisplayName("최초 성공의 기록 생성과 1회 집계")
    void 최초_성공의_기록_생성과_1회_집계() {
        transaction.executeWithoutResult(status -> mealPlanUsageService.increaseTotal(user, USAGE_DATE));

        assertThat(mealPlanUsageService.findTotalUsage(user.getId(), USAGE_DATE).remainingCount())
                .isEqualTo(LIMIT - 1);
    }

    // 기존 기록의 증가와 한도 도달 후 추가 증가 거부 확인
    @Test
    @DisplayName("기존 기록의 증가와 한도 도달 후 증가 거부")
    void 기존_기록의_증가와_한도_도달_후_증가_거부() {
        사용_횟수_설정(LIMIT - 1);

        transaction.executeWithoutResult(status -> mealPlanUsageService.increaseTotal(user, USAGE_DATE));
        assertThat(mealPlanUsageService.findTotalUsage(user.getId(), USAGE_DATE).remainingCount()).isZero();

        assertThrows(BusinessException.class, () -> transaction.executeWithoutResult(
                status -> mealPlanUsageService.increaseTotal(user, USAGE_DATE)));
        assertThat(사용_횟수()).isEqualTo(LIMIT);
    }

    // 호출자 트랜잭션 없이 증가하지 않는지 확인
    @Test
    @DisplayName("트랜잭션 없는 이용 횟수 증가 거부")
    void 트랜잭션_없는_이용_횟수_증가_거부() {
        assertThrows(IllegalTransactionStateException.class,
                () -> mealPlanUsageService.increaseTotal(user, USAGE_DATE));
        assertThat(기록_수()).isZero();
    }

    // 증가에 필요한 사용자 누락의 거부 검증
    @Test
    @DisplayName("이용 횟수 증가의 필수값 누락 거부")
    void 이용_횟수_증가의_필수값_누락_거부() {
        assertThrows(IllegalArgumentException.class, () -> transaction.executeWithoutResult(
                status -> mealPlanUsageService.increaseTotal(null, USAGE_DATE)));
        assertThat(기록_수()).isZero();
    }

    // 최초 생성과 기존 기록 증가 모두 호출자 롤백에 함께 되돌아가는지 확인
    @Test
    @DisplayName("최초 생성과 기존 기록 증가의 호출자 롤백")
    void 최초_생성과_기존_기록_증가의_호출자_롤백() {
        transaction.executeWithoutResult(status -> {
            mealPlanUsageService.increaseTotal(user, USAGE_DATE);
            status.setRollbackOnly();
        });
        assertThat(기록_수()).isZero();

        사용_횟수_설정(3);
        transaction.executeWithoutResult(status -> {
            mealPlanUsageService.increaseTotal(user, USAGE_DATE);
            status.setRollbackOnly();
        });
        assertThat(사용_횟수()).isEqualTo(3);
    }

    // 날짜별 독립 집계와 다음 한국 자정의 초기화 시각 확인
    @ParameterizedTest
    @CsvSource({
            "2026-11-19, 2026-11-19T15:00:00Z",
            "2026-11-20, 2026-11-20T15:00:00Z",
            "2026-12-31, 2026-12-31T15:00:00Z"
    })
    @DisplayName("날짜별 독립 집계와 다음 한국 자정 초기화")
    void 날짜별_독립_집계와_다음_한국_자정_초기화(LocalDate usageDate, Instant resetsAt) {
        사용_횟수_설정(LIMIT);

        DailyUsage usage = mealPlanUsageService.findTotalUsage(user.getId(), usageDate);

        assertThat(usage.resetsAt()).isEqualTo(resetsAt);
        assertThat(usage.remainingCount()).isEqualTo(usageDate.equals(USAGE_DATE) ? 0 : LIMIT);
    }

    // 다른 집계 구분을 합산하지 않고 TOTAL 기록으로 전체 이용 횟수 조회
    @Test
    @DisplayName("전체 이용 횟수의 TOTAL 기록 기준 조회")
    void 전체_이용_횟수의_TOTAL_기록_기준_조회() {
        MealPlanUsageCount weekly = mealPlanUsageCountRepository.save(
                new MealPlanUsageCount(user, USAGE_DATE, MealPlanUsageScope.WEEKLY_RESUGGESTION));
        jdbcTemplate.update("UPDATE meal_plan_usage_counts SET success_count = ? WHERE id = ?",
                LIMIT, weekly.getId());

        assertThat(mealPlanUsageService.findTotalUsage(user.getId(), USAGE_DATE).remainingCount())
                .isEqualTo(LIMIT);
        mealPlanUsageService.ensureTotalAvailable(user.getId(), USAGE_DATE);
    }

    // 한도 경계 검증을 위한 전체 구분 사용 횟수 사전 설정
    private void 사용_횟수_설정(int count) {
        MealPlanUsageCount usage = mealPlanUsageCountRepository.save(
                new MealPlanUsageCount(user, USAGE_DATE, MealPlanUsageScope.TOTAL));
        jdbcTemplate.update("UPDATE meal_plan_usage_counts SET success_count = ? WHERE id = ?",
                count, usage.getId());
    }

    // 테스트 계정의 전체 구분 사용 횟수 조회
    private int 사용_횟수() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT success_count FROM meal_plan_usage_counts WHERE user_id = ? AND scope = 'TOTAL'",
                Integer.class,
                user.getId()
        );
        return count == null ? 0 : count;
    }

    // 테스트 계정에 커밋된 이용 기록 수 조회
    private int 기록_수() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM meal_plan_usage_counts WHERE user_id = ?", Integer.class, user.getId());
        return count == null ? 0 : count;
    }
}
