package com.dosirock.mealplan.repository;

import com.dosirock.mealplan.domain.MealPlanUsageCount;
import com.dosirock.mealplan.domain.MealPlanUsageScope;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.Optional;

// 사용자와 날짜 및 집계 구분별 이용 횟수의 저장과 조회를 담당하는 Repository
public interface MealPlanUsageCountRepository extends JpaRepository<MealPlanUsageCount, Long> {

    // 사용자와 한국 날짜 및 집계 구분으로 기록 조회, 사용 이력이 없으면 빈 결과 반환
    Optional<MealPlanUsageCount> findByUserIdAndUsageDateAndScope(
            Long userId,
            LocalDate usageDate,
            MealPlanUsageScope scope
    );
}
