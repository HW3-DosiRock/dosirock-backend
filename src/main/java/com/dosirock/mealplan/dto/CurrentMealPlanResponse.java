package com.dosirock.mealplan.dto;

import com.dosirock.mealplan.domain.MealPlanStatus;

// 이번 주 탭을 열 때 받는 응답: 앱은 이 값만 보고 화면을 고른다
public record CurrentMealPlanResponse(
        boolean hasInventory,     // false면 앱: 재료 없음 화면
        MealPlanStatus status,    // NONE / GENERATING / READY
        MealPlanResponse plan     // READY일 때만 있음, 나머지는 null
) {
}
