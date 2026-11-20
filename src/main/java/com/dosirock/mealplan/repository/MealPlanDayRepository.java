package com.dosirock.mealplan.repository;

import com.dosirock.mealplan.domain.MealPlanDay;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

// 계획에 속한 요일 구성과 조리 메뉴 및 상비 반찬을 조회하는 Repository
public interface MealPlanDayRepository extends JpaRepository<MealPlanDay, Long> {

    // 메뉴 교체를 위한 요일과 메뉴 일괄 조회, 상비 반찬과 재료 사용량 조회는 분리
    @Query("""
            SELECT day FROM MealPlanDay day
            LEFT JOIN FETCH day.menus menu
            WHERE day.mealPlan.id = :mealPlanId
            ORDER BY CASE day.weekday
                WHEN MONDAY THEN 1 WHEN TUESDAY THEN 2 WHEN WEDNESDAY THEN 3
                WHEN THURSDAY THEN 4 ELSE 5 END, menu.displayOrder
            """)
    List<MealPlanDay> findAllWithMenusByMealPlanId(@Param("mealPlanId") Long mealPlanId);

    // 상비 반찬과 재료 기준 정보 함께 조회, 메뉴 컬렉션은 별도 조회로 분리
    @Query("""
            SELECT day FROM MealPlanDay day
            LEFT JOIN FETCH day.readySides readySide
            LEFT JOIN FETCH readySide.ingredient
            WHERE day.mealPlan.id = :mealPlanId
            ORDER BY CASE day.weekday
                WHEN MONDAY THEN 1 WHEN TUESDAY THEN 2 WHEN WEDNESDAY THEN 3
                WHEN THURSDAY THEN 4 ELSE 5 END
            """)
    List<MealPlanDay> findAllWithReadySidesByMealPlanId(@Param("mealPlanId") Long mealPlanId);
}
