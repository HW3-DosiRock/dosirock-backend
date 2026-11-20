package com.dosirock.mealplan.service;

import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.mealplan.domain.MealPlanUsageCount;
import com.dosirock.mealplan.domain.MealPlanUsageScope;
import com.dosirock.mealplan.repository.MealPlanUsageCountRepository;
import com.dosirock.user.domain.User;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.Map;

// 주간 제안의 일일 이용 한도 확인과 이용 횟수 집계
@Service
@RequiredArgsConstructor
public class MealPlanUsageService {

    // 제안과 다시 제안을 합친 하루 전체 한도
    private static final int TOTAL_DAILY_LIMIT = 15;
    // 주간 전체와 각 요일의 다시 제안 한도
    private static final int RESUGGESTION_DAILY_LIMIT = 2;
    // 초기화 시각 계산의 기준 시간대
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    // 사용자와 날짜 및 집계 구분별 이용 횟수 조회와 저장
    private final MealPlanUsageCountRepository mealPlanUsageCountRepository;

    // 남은 전체 이용 횟수와 다음 초기화 시각 조회, 조회만으로 기록을 만들지 않음
    @Transactional(readOnly = true)
    public DailyUsage findTotalUsage(Long userId, LocalDate usageDate) {
        return new DailyUsage(TOTAL_DAILY_LIMIT - findTotalCount(userId, usageDate), resetsAt(usageDate));
    }

    // 모든 집계 구분의 남은 횟수 조회, 기록이 없는 구분은 한도 전체 반환
    @Transactional(readOnly = true)
    public Map<MealPlanUsageScope, DailyUsage> findUsages(Long userId, LocalDate usageDate) {
        Map<MealPlanUsageScope, MealPlanUsageCount> counts = findCounts(userId, usageDate);
        Map<MealPlanUsageScope, DailyUsage> usages = new EnumMap<>(MealPlanUsageScope.class);
        Instant resetsAt = resetsAt(usageDate);

        // 구분마다 조회하지 않고 같은 날짜의 기록으로 전체 응답 구성
        for (MealPlanUsageScope scope : MealPlanUsageScope.values()) {
            int limit = scope == MealPlanUsageScope.TOTAL ? TOTAL_DAILY_LIMIT : RESUGGESTION_DAILY_LIMIT;
            usages.put(scope, new DailyUsage(limit - usedCount(counts, scope), resetsAt));
        }
        return Map.copyOf(usages);
    }

    // 다시 제안 전 전체 한도와 해당 주간 또는 요일 한도의 동시 확인
    @Transactional(readOnly = true)
    public void ensureResuggestionAvailable(
            Long userId,
            LocalDate usageDate,
            MealPlanUsageScope scope
    ) {
        ensureResuggestionScope(scope);
        ensureAvailable(findCounts(userId, usageDate), usageDate, scope);
    }

    // 다시 제안 성공의 전체와 해당 구분 횟수 증가, 계획 교체와 같은 트랜잭션에서만 사용
    // 사용 전에 계획 저장 Service에서 사용자 행 락 획득 필수
    @Transactional(propagation = Propagation.MANDATORY)
    public void increaseResuggestion(
            User user,
            LocalDate usageDate,
            MealPlanUsageScope scope
    ) {
        if (user == null) {
            throw new IllegalArgumentException("이용 횟수를 증가시킬 사용자는 필수입니다.");
        }
        ensureResuggestionScope(scope);
        Map<MealPlanUsageScope, MealPlanUsageCount> counts = findCounts(user.getId(), usageDate);

        // AI 처리 중 다른 요청이 한도를 채웠을 수 있어 두 한도를 먼저 재확인
        ensureAvailable(counts, usageDate, scope);

        // 한도 확인을 모두 통과한 뒤 두 기록 생성과 증가를 같은 트랜잭션에 반영
        increaseUsage(user, usageDate, MealPlanUsageScope.TOTAL, counts);
        increaseUsage(user, usageDate, scope, counts);
    }

    // 외부 호출 전 전체 한도 확인, 초과하면 초기화 시각과 함께 거부
    @Transactional(readOnly = true)
    public void ensureTotalAvailable(Long userId, LocalDate usageDate) {
        if (findTotalCount(userId, usageDate) >= TOTAL_DAILY_LIMIT) {
            throw limitExceeded(ErrorCode.MEALPLAN_DAILY_LIMIT_EXCEEDED, usageDate);
        }
    }

    // 최종 성공한 요청의 전체 횟수 1회 증가, 계획 저장과 같은 트랜잭션에서만 호출
    // 호출한 Service가 사용자 행 락을 획득한 트랜잭션에서 사용
    @Transactional(propagation = Propagation.MANDATORY)
    public void increaseTotal(User user, LocalDate usageDate) {
        if (user == null || usageDate == null) {
            throw new IllegalArgumentException("이용 횟수를 증가시킬 사용자와 날짜는 필수입니다.");
        }
        MealPlanUsageCount usage = mealPlanUsageCountRepository
                .findByUserIdAndUsageDateAndScope(user.getId(), usageDate, MealPlanUsageScope.TOTAL)
                .orElseGet(() -> mealPlanUsageCountRepository.save(
                        new MealPlanUsageCount(user, usageDate, MealPlanUsageScope.TOTAL)));
        // 확인 이후 AI 호출 동안 다른 요청이 한도를 채웠을 수 있어 증가 직전에 다시 확인
        if (usage.getSuccessCount() >= TOTAL_DAILY_LIMIT) {
            throw limitExceeded(ErrorCode.MEALPLAN_DAILY_LIMIT_EXCEEDED, usageDate);
        }
        usage.increase();
    }

    // 사용 이력이 없으면 0회로 판정
    private int findTotalCount(Long userId, LocalDate usageDate) {
        return mealPlanUsageCountRepository
                .findByUserIdAndUsageDateAndScope(userId, usageDate, MealPlanUsageScope.TOTAL)
                .map(MealPlanUsageCount::getSuccessCount)
                .orElse(0);
    }

    // 동일 사용자와 날짜의 기록을 집계 구분으로 묶어 일괄 조회
    private Map<MealPlanUsageScope, MealPlanUsageCount> findCounts(Long userId, LocalDate usageDate) {
        if (userId == null || usageDate == null) {
            throw new IllegalArgumentException("이용 횟수의 사용자와 집계 날짜는 필수입니다.");
        }
        Map<MealPlanUsageScope, MealPlanUsageCount> counts = new EnumMap<>(MealPlanUsageScope.class);
        for (MealPlanUsageCount count : mealPlanUsageCountRepository.findAllByUserIdAndUsageDate(userId, usageDate)) {
            counts.put(count.getScope(), count);
        }
        return counts;
    }

    // 다시 제안 경로에 전체 구분이나 구분 누락을 전달하는 잘못된 사용 거부
    private void ensureResuggestionScope(MealPlanUsageScope scope) {
        if (scope == null || scope == MealPlanUsageScope.TOTAL) {
            throw new IllegalArgumentException("주간 전체 또는 요일별 다시 제안 구분이 필요합니다.");
        }
    }

    // 전체 한도를 우선 확인한 뒤 해당 다시 제안 한도 확인
    private void ensureAvailable(
            Map<MealPlanUsageScope, MealPlanUsageCount> counts,
            LocalDate usageDate,
            MealPlanUsageScope scope
    ) {
        if (usedCount(counts, MealPlanUsageScope.TOTAL) >= TOTAL_DAILY_LIMIT) {
            throw limitExceeded(ErrorCode.MEALPLAN_DAILY_LIMIT_EXCEEDED, usageDate);
        }
        if (usedCount(counts, scope) >= RESUGGESTION_DAILY_LIMIT) {
            throw resuggestionLimitExceeded(scope, usageDate);
        }
    }

    // 해당 구분의 사용 이력이 없으면 0회로 판정
    private int usedCount(Map<MealPlanUsageScope, MealPlanUsageCount> counts, MealPlanUsageScope scope) {
        MealPlanUsageCount count = counts.get(scope);
        return count == null ? 0 : count.getSuccessCount();
    }

    // 확인한 기존 기록 증가 또는 사용하지 않은 구분의 최초 기록 생성과 증가
    private void increaseUsage(
            User user,
            LocalDate usageDate,
            MealPlanUsageScope scope,
            Map<MealPlanUsageScope, MealPlanUsageCount> counts
    ) {
        MealPlanUsageCount usage = counts.get(scope);
        if (usage == null) {
            usage = mealPlanUsageCountRepository.save(new MealPlanUsageCount(user, usageDate, scope));
        }
        usage.increase();
    }

    // 한도 초과 안내에 다음 초기화 시각을 함께 전달
    private BusinessException limitExceeded(ErrorCode errorCode, LocalDate usageDate) {
        return new BusinessException(
                errorCode,
                errorCode.getMessage(),
                Map.of("resetsAt", resetsAt(usageDate))
        );
    }

    // 주간 전체 또는 요청한 요일에 맞춘 변경 제한 안내와 초기화 시각 구성
    private BusinessException resuggestionLimitExceeded(MealPlanUsageScope scope, LocalDate usageDate) {
        String target = switch (scope) {
            case WEEKLY_RESUGGESTION -> "주간 계획을";
            case DAY_RESUGGESTION_MONDAY -> "월요일 메뉴를";
            case DAY_RESUGGESTION_TUESDAY -> "화요일 메뉴를";
            case DAY_RESUGGESTION_WEDNESDAY -> "수요일 메뉴를";
            case DAY_RESUGGESTION_THURSDAY -> "목요일 메뉴를";
            case DAY_RESUGGESTION_FRIDAY -> "금요일 메뉴를";
            case TOTAL -> throw new IllegalArgumentException("다시 제안 구분이 필요합니다.");
        };
        return new BusinessException(
                ErrorCode.MEALPLAN_RESUGGESTION_LIMIT_EXCEEDED,
                "오늘은 " + target + " 더 바꿀 수 없어요. 내일 다시 이용해 주세요.",
                Map.of("resetsAt", resetsAt(usageDate))
        );
    }

    // 다음 한국 날짜의 자정, 서버 기본 시간대에 의존하지 않도록 시간대 명시
    private Instant resetsAt(LocalDate usageDate) {
        return usageDate.plusDays(1).atStartOfDay(KOREA).toInstant();
    }

    // 남은 이용 횟수와 다음 초기화 시각
    public record DailyUsage(int remainingCount, Instant resetsAt) {
    }
}
