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
import java.util.Map;

// 주간 제안의 일일 이용 한도 확인과 이용 횟수 집계
@Service
@RequiredArgsConstructor
public class MealPlanUsageService {

    // 제안과 다시 제안을 합친 하루 전체 한도
    private static final int TOTAL_DAILY_LIMIT = 15;
    // 초기화 시각 계산의 기준 시간대
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    // 사용자와 날짜 및 집계 구분별 이용 횟수 조회와 저장
    private final MealPlanUsageCountRepository mealPlanUsageCountRepository;

    // 남은 전체 이용 횟수와 다음 초기화 시각 조회, 조회만으로 기록을 만들지 않음
    @Transactional(readOnly = true)
    public DailyUsage findTotalUsage(Long userId, LocalDate usageDate) {
        return new DailyUsage(TOTAL_DAILY_LIMIT - findTotalCount(userId, usageDate), resetsAt(usageDate));
    }

    // 외부 호출 전 전체 한도 확인, 초과하면 초기화 시각과 함께 거부
    @Transactional(readOnly = true)
    public void ensureTotalAvailable(Long userId, LocalDate usageDate) {
        if (findTotalCount(userId, usageDate) >= TOTAL_DAILY_LIMIT) {
            throw limitExceeded(usageDate);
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
            throw limitExceeded(usageDate);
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

    // 한도 초과 안내에 다음 초기화 시각을 함께 전달
    private BusinessException limitExceeded(LocalDate usageDate) {
        return new BusinessException(
                ErrorCode.MEALPLAN_DAILY_LIMIT_EXCEEDED,
                ErrorCode.MEALPLAN_DAILY_LIMIT_EXCEEDED.getMessage(),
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
