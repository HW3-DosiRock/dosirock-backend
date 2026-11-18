package com.dosirock.mealplan.dto;

import java.util.List;

// 이번 주 도시락 추천 받기 조건
public record CreateMealPlanRequest(
        List<Long> priorityIngredientIds,   // 먼저 쓸 재료
        List<Long> preferredIngredientIds,  // 이번 주 먹고 싶은 재료
        boolean includeSoup                 // 국물 메뉴 포함 여부
) {
}
