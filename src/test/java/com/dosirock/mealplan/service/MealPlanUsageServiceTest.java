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
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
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
    // 전체 제안의 일일 한도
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
        DailyUsage usage = mealPlanUsageService.findUsages(user.getId(), USAGE_DATE).get(MealPlanUsageScope.TOTAL);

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

        assertThat(mealPlanUsageService.findUsages(user.getId(), USAGE_DATE).get(MealPlanUsageScope.TOTAL).remainingCount())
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
        assertThat(exception.getMessage()).isEqualTo("오늘의 총 제안 횟수를 모두 사용했습니다. 내일 다시 이용해 주세요.");
        assertThat(exception.getErrorCode().getStatus().value()).isEqualTo(429);
        assertThat(exception.getDetails())
                .isEqualTo(Map.of("resetsAt", Instant.parse("2026-11-19T15:00:00Z")));
        assertThat(mealPlanUsageService.findUsages(user.getId(), USAGE_DATE).get(MealPlanUsageScope.TOTAL).remainingCount()).isZero();
    }

    // 기록이 없는 최초 증가의 1회 저장 확인
    @Test
    @DisplayName("최초 성공의 기록 생성과 1회 집계")
    void 최초_성공의_기록_생성과_1회_집계() {
        transaction.executeWithoutResult(status -> mealPlanUsageService.increaseTotal(user, USAGE_DATE));

        assertThat(mealPlanUsageService.findUsages(user.getId(), USAGE_DATE).get(MealPlanUsageScope.TOTAL).remainingCount())
                .isEqualTo(LIMIT - 1);
    }

    // 기존 기록의 증가와 한도 도달 후 추가 증가 거부 확인
    @Test
    @DisplayName("기존 기록의 증가와 한도 도달 후 증가 거부")
    void 기존_기록의_증가와_한도_도달_후_증가_거부() {
        사용_횟수_설정(LIMIT - 1);

        transaction.executeWithoutResult(status -> mealPlanUsageService.increaseTotal(user, USAGE_DATE));
        assertThat(mealPlanUsageService.findUsages(user.getId(), USAGE_DATE)
                .get(MealPlanUsageScope.TOTAL).remainingCount()).isZero();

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

        DailyUsage usage = mealPlanUsageService.findUsages(user.getId(), usageDate).get(MealPlanUsageScope.TOTAL);

        assertThat(usage.resetsAt()).isEqualTo(resetsAt);
        assertThat(usage.remainingCount()).isEqualTo(usageDate.equals(USAGE_DATE) ? 0 : LIMIT);
    }

    // 다른 집계 구분을 합산하지 않고 TOTAL 기록으로 전체 제안 횟수 조회
    @Test
    @DisplayName("전체 이용 횟수의 TOTAL 기록 기준 조회")
    void 전체_이용_횟수의_TOTAL_기록_기준_조회() {
        MealPlanUsageCount weekly = mealPlanUsageCountRepository.save(
                new MealPlanUsageCount(user, USAGE_DATE, MealPlanUsageScope.WEEKLY_RESUGGESTION));
        jdbcTemplate.update("UPDATE meal_plan_usage_counts SET success_count = ? WHERE id = ?",
                LIMIT, weekly.getId());

        assertThat(mealPlanUsageService.findUsages(user.getId(), USAGE_DATE).get(MealPlanUsageScope.TOTAL).remainingCount())
                .isEqualTo(LIMIT);
        mealPlanUsageService.ensureTotalAvailable(user.getId(), USAGE_DATE);
    }

    // 기록이 없어도 모든 구분의 남은 횟수와 공통 초기화 시각 반환 검증
    @Test
    @DisplayName("미사용 날짜의 전체 구분 조회와 기록 미생성")
    void 미사용_날짜의_전체_구분_조회와_기록_미생성() {
        Map<MealPlanUsageScope, DailyUsage> usages = mealPlanUsageService.findUsages(user.getId(), USAGE_DATE);

        assertThat(usages).hasSize(MealPlanUsageScope.values().length);
        usages.forEach((scope, usage) -> {
            assertThat(usage.remainingCount()).isEqualTo(scope == MealPlanUsageScope.TOTAL ? LIMIT : 2);
            assertThat(usage.resetsAt()).isEqualTo(Instant.parse("2026-11-19T15:00:00Z"));
        });
        assertThat(기록_수()).isZero();
    }

    // 주간 계획과 각 요일 계획의 0회와 1회 허용 및 2회 소진 오류 검증
    @ParameterizedTest
    @CsvSource({
            "WEEKLY_RESUGGESTION, 오늘은 주간 계획을 더 바꿀 수 없습니다. 내일 다시 이용해 주세요.",
            "DAY_RESUGGESTION_MONDAY, 오늘은 월요일 메뉴를 더 바꿀 수 없습니다. 내일 다시 이용해 주세요.",
            "DAY_RESUGGESTION_TUESDAY, 오늘은 화요일 메뉴를 더 바꿀 수 없습니다. 내일 다시 이용해 주세요.",
            "DAY_RESUGGESTION_WEDNESDAY, 오늘은 수요일 메뉴를 더 바꿀 수 없습니다. 내일 다시 이용해 주세요.",
            "DAY_RESUGGESTION_THURSDAY, 오늘은 목요일 메뉴를 더 바꿀 수 없습니다. 내일 다시 이용해 주세요.",
            "DAY_RESUGGESTION_FRIDAY, 오늘은 금요일 메뉴를 더 바꿀 수 없습니다. 내일 다시 이용해 주세요."
    })
    @DisplayName("다시 제안 구분별 사용 횟수 경계와 초기화 안내")
    void 다시_제안_구분별_사용_횟수_경계와_초기화_안내(MealPlanUsageScope scope, String message) {
        for (int used = 0; used <= 2; used++) {
            사용_횟수_설정(scope, used);

            if (used < 2) {
                mealPlanUsageService.ensureResuggestionAvailable(user.getId(), USAGE_DATE, scope);
            } else {
                BusinessException exception = assertThrows(BusinessException.class,
                        () -> mealPlanUsageService.ensureResuggestionAvailable(user.getId(), USAGE_DATE, scope));
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.MEALPLAN_RESUGGESTION_LIMIT_EXCEEDED);
                assertThat(exception.getMessage()).isEqualTo(message);
                assertThat(exception.getErrorCode().getStatus().value()).isEqualTo(429);
                assertThat(exception.getDetails())
                        .isEqualTo(Map.of("resetsAt", Instant.parse("2026-11-19T15:00:00Z")));
                BusinessException saving = assertThrows(BusinessException.class, () -> transaction.executeWithoutResult(
                        status -> mealPlanUsageService.increaseResuggestion(user, USAGE_DATE, scope)));
                assertThat(saving.getMessage()).isEqualTo(message);
            }
            assertThat(mealPlanUsageService.findUsages(user.getId(), USAGE_DATE).get(scope).remainingCount())
                    .isEqualTo(2 - used);
        }
        assertThat(mealPlanUsageService.findUsages(user.getId(), USAGE_DATE).get(MealPlanUsageScope.TOTAL).remainingCount()).isEqualTo(LIMIT);
        assertThat(기록_수()).isEqualTo(1);
    }

    // 다시 제안 성공 시 전체 제안과 지정 구분만 증가하고 기능 한도 소진 후 둘 다 유지되는지 검증
    @ParameterizedTest
    @EnumSource(value = MealPlanUsageScope.class, names = "TOTAL", mode = EnumSource.Mode.EXCLUDE)
    @DisplayName("다시 제안 성공의 두 구분 집계와 소진 후 증가 거부")
    void 다시_제안_성공의_두_구분_집계와_소진_후_증가_거부(MealPlanUsageScope scope) {
        transaction.executeWithoutResult(status ->
                mealPlanUsageService.increaseResuggestion(user, USAGE_DATE, scope));

        Map<MealPlanUsageScope, DailyUsage> first = mealPlanUsageService.findUsages(user.getId(), USAGE_DATE);
        assertThat(first.get(MealPlanUsageScope.TOTAL).remainingCount()).isEqualTo(14);
        assertThat(first.get(scope).remainingCount()).isEqualTo(1);
        first.forEach((otherScope, usage) -> {
            if (otherScope != MealPlanUsageScope.TOTAL && otherScope != scope) {
                assertThat(usage.remainingCount()).isEqualTo(2);
            }
        });

        transaction.executeWithoutResult(status ->
                mealPlanUsageService.increaseResuggestion(user, USAGE_DATE, scope));
        BusinessException exception = assertThrows(BusinessException.class, () -> transaction.executeWithoutResult(
                status -> mealPlanUsageService.increaseResuggestion(user, USAGE_DATE, scope)));

        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.MEALPLAN_RESUGGESTION_LIMIT_EXCEEDED);
        Map<MealPlanUsageScope, DailyUsage> exhausted = mealPlanUsageService.findUsages(user.getId(), USAGE_DATE);
        assertThat(exhausted.get(MealPlanUsageScope.TOTAL).remainingCount()).isEqualTo(13);
        assertThat(exhausted.get(scope).remainingCount()).isZero();
        assertThat(기록_수()).isEqualTo(2);
    }

    // 전체 14회에서 마지막 성공 허용과 15회 소진 오류 우선 적용 검증
    @ParameterizedTest
    @CsvSource({"14, 0", "15, 0", "15, 2"})
    @DisplayName("다시 제안의 전체 한도 경계와 전체 오류 우선 적용")
    void 다시_제안의_전체_한도_경계와_전체_오류_우선_적용(int totalUsed, int weeklyUsed) {
        MealPlanUsageScope scope = MealPlanUsageScope.WEEKLY_RESUGGESTION;
        사용_횟수_설정(totalUsed);
        사용_횟수_설정(scope, weeklyUsed);

        if (totalUsed < LIMIT) {
            mealPlanUsageService.ensureResuggestionAvailable(user.getId(), USAGE_DATE, scope);
            transaction.executeWithoutResult(status ->
                    mealPlanUsageService.increaseResuggestion(user, USAGE_DATE, scope));
        } else {
            BusinessException before = assertThrows(BusinessException.class,
                    () -> mealPlanUsageService.ensureResuggestionAvailable(user.getId(), USAGE_DATE, scope));
            BusinessException saving = assertThrows(BusinessException.class, () -> transaction.executeWithoutResult(
                    status -> mealPlanUsageService.increaseResuggestion(user, USAGE_DATE, scope)));
            assertThat(before.getErrorCode()).isEqualTo(ErrorCode.MEALPLAN_DAILY_LIMIT_EXCEEDED);
            assertThat(saving.getErrorCode()).isEqualTo(ErrorCode.MEALPLAN_DAILY_LIMIT_EXCEEDED);
            assertThat(saving.getMessage()).isEqualTo("오늘의 총 제안 횟수를 모두 사용했습니다. 내일 다시 이용해 주세요.");
            assertThat(saving.getDetails())
                    .isEqualTo(Map.of("resetsAt", Instant.parse("2026-11-19T15:00:00Z")));
        }

        Map<MealPlanUsageScope, DailyUsage> usages = mealPlanUsageService.findUsages(user.getId(), USAGE_DATE);
        assertThat(usages.get(MealPlanUsageScope.TOTAL).remainingCount()).isZero();
        assertThat(usages.get(scope).remainingCount()).isEqualTo(2 - weeklyUsed - (totalUsed < LIMIT ? 1 : 0));
    }

    // 주간 계획과 요일별 계획 기록을 각각 유지하고 최초 생성은 전체 제안 횟수만 증가하는지 검증
    @Test
    @DisplayName("기능별 독립 집계와 최초 생성의 전체 횟수 증가 유지")
    void 기능별_독립_집계와_최초_생성의_전체_횟수_증가_유지() {
        for (MealPlanUsageScope scope : new MealPlanUsageScope[]{
                MealPlanUsageScope.WEEKLY_RESUGGESTION,
                MealPlanUsageScope.DAY_RESUGGESTION_MONDAY,
                MealPlanUsageScope.DAY_RESUGGESTION_TUESDAY
        }) {
            transaction.executeWithoutResult(status ->
                    mealPlanUsageService.increaseResuggestion(user, USAGE_DATE, scope));
        }
        transaction.executeWithoutResult(status -> mealPlanUsageService.increaseTotal(user, USAGE_DATE));

        Map<MealPlanUsageScope, DailyUsage> usages = mealPlanUsageService.findUsages(user.getId(), USAGE_DATE);
        assertThat(usages.get(MealPlanUsageScope.TOTAL).remainingCount()).isEqualTo(11);
        assertThat(usages.get(MealPlanUsageScope.WEEKLY_RESUGGESTION).remainingCount()).isEqualTo(1);
        assertThat(usages.get(MealPlanUsageScope.DAY_RESUGGESTION_MONDAY).remainingCount()).isEqualTo(1);
        assertThat(usages.get(MealPlanUsageScope.DAY_RESUGGESTION_TUESDAY).remainingCount()).isEqualTo(1);
        assertThat(usages.get(MealPlanUsageScope.DAY_RESUGGESTION_WEDNESDAY).remainingCount()).isEqualTo(2);
        assertThat(기록_수()).isEqualTo(4);
    }

    // SQL 반영까지 확인한 신규 기록과 기존 기록 증가가 함께 롤백되는지 검증
    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    @DisplayName("다시 제안의 최초 기록과 기존 기록 증가의 전체 롤백")
    void 다시_제안의_최초_기록과_기존_기록_증가의_전체_롤백(int used) {
        MealPlanUsageScope scope = MealPlanUsageScope.WEEKLY_RESUGGESTION;
        if (used > 0) {
            사용_횟수_설정(3);
            사용_횟수_설정(scope, used);
        }

        assertThrows(IllegalStateException.class, () -> transaction.executeWithoutResult(status -> {
            mealPlanUsageService.increaseResuggestion(user, USAGE_DATE, scope);
            mealPlanUsageCountRepository.flush();
            Integer total = jdbcTemplate.queryForObject(
                    "SELECT success_count FROM meal_plan_usage_counts WHERE user_id = ? AND usage_date = ? AND scope = ?",
                    Integer.class,
                    user.getId(),
                    USAGE_DATE,
                    MealPlanUsageScope.TOTAL.name()
            );
            Integer weekly = jdbcTemplate.queryForObject(
                    "SELECT success_count FROM meal_plan_usage_counts WHERE user_id = ? AND usage_date = ? AND scope = ?",
                    Integer.class,
                    user.getId(),
                    USAGE_DATE,
                    scope.name()
            );
            assertThat(total).isEqualTo(used == 0 ? 1 : 4);
            assertThat(weekly).isEqualTo(used + 1);
            throw new IllegalStateException("계획 교체 실패");
        }));

        Map<MealPlanUsageScope, DailyUsage> usages = mealPlanUsageService.findUsages(user.getId(), USAGE_DATE);
        assertThat(usages.get(MealPlanUsageScope.TOTAL).remainingCount()).isEqualTo(used == 0 ? LIMIT : LIMIT - 3);
        assertThat(usages.get(scope).remainingCount()).isEqualTo(2 - used);
        assertThat(기록_수()).isEqualTo(used == 0 ? 0 : 2);
    }

    // 다시 제안 증가 경로의 호출자 트랜잭션 필수 조건 검증
    @Test
    @DisplayName("트랜잭션 없는 다시 제안 횟수 증가 거부")
    void 트랜잭션_없는_다시_제안_횟수_증가_거부() {
        assertThrows(IllegalTransactionStateException.class,
                () -> mealPlanUsageService.increaseResuggestion(user, USAGE_DATE, MealPlanUsageScope.WEEKLY_RESUGGESTION));
        assertThat(기록_수()).isZero();
    }

    // 전체 구분이나 누락을 다시 제안 구분으로 사용하는 잘못된 요청 거부 검증
    @ParameterizedTest
    @NullSource
    @EnumSource(value = MealPlanUsageScope.class, names = "TOTAL")
    @DisplayName("다시 제안 집계 구분의 전체 지정과 누락 거부")
    void 다시_제안_집계_구분의_전체_지정과_누락_거부(MealPlanUsageScope scope) {
        assertThrows(IllegalArgumentException.class,
                () -> mealPlanUsageService.ensureResuggestionAvailable(user.getId(), USAGE_DATE, scope));
        assertThrows(IllegalArgumentException.class, () -> transaction.executeWithoutResult(
                status -> mealPlanUsageService.increaseResuggestion(user, USAGE_DATE, scope)));
        assertThat(기록_수()).isZero();
    }

    // 새 조회와 증가 경로에서 사용자와 집계 날짜 누락의 명시적 거부 검증
    @Test
    @DisplayName("다시 제안 집계의 사용자와 날짜 누락 거부")
    void 다시_제안_집계의_사용자와_날짜_누락_거부() {
        MealPlanUsageScope scope = MealPlanUsageScope.WEEKLY_RESUGGESTION;
        assertThrows(IllegalArgumentException.class, () -> mealPlanUsageService.findUsages(null, USAGE_DATE));
        assertThrows(IllegalArgumentException.class, () -> mealPlanUsageService.findUsages(user.getId(), null));
        assertThrows(IllegalArgumentException.class, () -> transaction.executeWithoutResult(
                status -> mealPlanUsageService.increaseResuggestion(null, USAGE_DATE, scope)));
        assertThrows(IllegalArgumentException.class, () -> transaction.executeWithoutResult(
                status -> mealPlanUsageService.increaseResuggestion(user, null, scope)));
        assertThat(기록_수()).isZero();
    }

    // 전날의 전체 제안과 기능별 한도 소진이 다음 집계 날짜에 영향을 주지 않는지 검증
    @Test
    @DisplayName("다음 날짜의 다시 제안 한도와 초기화 시각")
    void 다음_날짜의_다시_제안_한도와_초기화_시각() {
        MealPlanUsageScope scope = MealPlanUsageScope.WEEKLY_RESUGGESTION;
        사용_횟수_설정(LIMIT);
        사용_횟수_설정(scope, 2);
        LocalDate nextDate = USAGE_DATE.plusDays(1);

        Map<MealPlanUsageScope, DailyUsage> usages = mealPlanUsageService.findUsages(user.getId(), nextDate);
        assertThat(usages.get(MealPlanUsageScope.TOTAL).remainingCount()).isEqualTo(LIMIT);
        assertThat(usages.get(scope).remainingCount()).isEqualTo(2);
        assertThat(usages.get(scope).resetsAt()).isEqualTo(Instant.parse("2026-11-20T15:00:00Z"));
        mealPlanUsageService.ensureResuggestionAvailable(user.getId(), nextDate, scope);
        transaction.executeWithoutResult(status ->
                mealPlanUsageService.increaseResuggestion(user, nextDate, scope));

        assertThat(mealPlanUsageService.findUsages(user.getId(), nextDate).get(scope).remainingCount()).isEqualTo(1);
        assertThat(mealPlanUsageService.findUsages(user.getId(), USAGE_DATE).get(scope).remainingCount()).isZero();
    }

    // 한도 경계 검증을 위한 전체 구분 사용 횟수 사전 설정
    private void 사용_횟수_설정(int count) {
        사용_횟수_설정(MealPlanUsageScope.TOTAL, count);
    }

    // 구분별 경계 검증을 위해 기존 기록 또는 최초 기록의 사용 횟수 설정
    private void 사용_횟수_설정(MealPlanUsageScope scope, int count) {
        MealPlanUsageCount usage = mealPlanUsageCountRepository
                .findByUserIdAndUsageDateAndScope(user.getId(), USAGE_DATE, scope)
                .orElseGet(() -> mealPlanUsageCountRepository.save(new MealPlanUsageCount(user, USAGE_DATE, scope)));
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
