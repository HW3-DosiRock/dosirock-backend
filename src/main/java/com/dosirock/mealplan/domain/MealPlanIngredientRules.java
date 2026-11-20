package com.dosirock.mealplan.domain;

import com.dosirock.mealplan.dto.AiMealPlanRequest.AllowedIngredient;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

// 그대로 내는 상비 반찬의 공통 식별 규칙
public final class MealPlanIngredientRules {

    private static final Set<String> READY_SIDE_NAMES = Set.of("김치", "맛김");

    // 생성자: 정적 규칙 클래스의 객체 생성 방지
    private MealPlanIngredientRules() {
    }

    // 고정 이름을 입력 목록의 실제 ID로 해석, 누락과 중복 이름은 명시적 거부
    public static Set<Long> resolveReadySideIds(List<AllowedIngredient> ingredients) {
        Set<Long> ids = new HashSet<>();
        for (String name : READY_SIDE_NAMES) {
            var matches = ingredients.stream()
                    .filter(ingredient -> name.equals(ingredient.name()))
                    .toList();
            // 식별에 실패하면 상비 반찬 없이 진행하지 않고 입력 오류로 거부
            if (matches.size() != 1 || matches.get(0).ingredientId() == null) {
                throw new IllegalArgumentException("상비 반찬 기준 재료의 누락 또는 중복: " + name);
            }
            ids.add(matches.get(0).ingredientId());
        }
        return Set.copyOf(ids);
    }
}
