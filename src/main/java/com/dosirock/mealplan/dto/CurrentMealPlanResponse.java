package com.dosirock.mealplan.dto;

import com.dosirock.mealplan.domain.MealPlanStatus;

// 이번 주 탭 진입 시 받는 계획 조회 응답
public record CurrentMealPlanResponse(
        boolean hasInventory,     // 냉장고 재료 보유 여부, false면 재료 등록 안내 대상
        MealPlanStatus status,    // 계획 조회 상태, NONE / GENERATING / READY만 사용
        MealPlanResponse plan     // 계획 내용, READY가 아니면 null
) {
}
