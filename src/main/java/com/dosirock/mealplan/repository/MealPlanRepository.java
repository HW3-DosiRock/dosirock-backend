package com.dosirock.mealplan.repository;

import com.dosirock.mealplan.domain.MealPlan;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.Optional;

// 사용자별 주간 도시락 계획의 저장과 조회를 담당하는 Repository
public interface MealPlanRepository extends JpaRepository<MealPlan, Long> {

    // 사용자와 대상 주 시작일로 계획 조회, 계획이 없으면 빈 결과 반환
    Optional<MealPlan> findByUserIdAndWeekStartDate(Long userId, LocalDate weekStartDate);

    // 사용자와 계획 ID로 소유한 계획 조회
    Optional<MealPlan> findByIdAndUserId(Long id, Long userId);
}
