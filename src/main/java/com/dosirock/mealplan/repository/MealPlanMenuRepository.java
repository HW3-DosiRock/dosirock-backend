package com.dosirock.mealplan.repository;

import com.dosirock.mealplan.domain.MealPlanMenu;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

// 계획의 조리 메뉴와 재료 사용량을 조회하는 Repository
public interface MealPlanMenuRepository extends JpaRepository<MealPlanMenu, Long> {

    // 소유 메뉴와 요일 및 계획, 재료 기준 정보 조회, 다른 사용자 메뉴는 결과에서 제외
    @Query("""
            SELECT menu FROM MealPlanMenu menu
            JOIN FETCH menu.day day
            JOIN FETCH day.mealPlan plan
            LEFT JOIN FETCH menu.ingredients amount
            LEFT JOIN FETCH amount.ingredient
            WHERE menu.id = :menuId AND plan.user.id = :userId
            """)
    Optional<MealPlanMenu> findWithIngredientsByIdAndUserId(
            @Param("menuId") Long menuId,
            @Param("userId") Long userId
    );

    // 메뉴별 재료와 기준 정보 일괄 조회, 요일별 표시 순서 적용
    @Query("""
            SELECT menu FROM MealPlanMenu menu
            JOIN FETCH menu.day day
            LEFT JOIN FETCH menu.ingredients amount
            LEFT JOIN FETCH amount.ingredient
            WHERE day.mealPlan.id = :mealPlanId
            ORDER BY CASE day.weekday
                WHEN MONDAY THEN 1 WHEN TUESDAY THEN 2 WHEN WEDNESDAY THEN 3
                WHEN THURSDAY THEN 4 ELSE 5 END, menu.displayOrder
            """)
    List<MealPlanMenu> findAllWithIngredientsByMealPlanId(@Param("mealPlanId") Long mealPlanId);
}
