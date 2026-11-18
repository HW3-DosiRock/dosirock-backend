package com.dosirock.price.domain;

import com.dosirock.ingredient.domain.IngredientUnit;

import java.math.BigDecimal;

// 레시피 사용량과 계산된 부족 수량을 비용 계산에 전달하는 재료별 수량
public record IngredientAmount(
        // ingredientId: 서비스에 등록된 재료 ID
        Long ingredientId,

        // quantity: 해당 단위의 수량, 용도별 0 허용과 소수 자릿수는 Service에서 검증
        BigDecimal quantity,

        // unit: 재료 기준 단위와 일치해야 하는 계산 단위
        IngredientUnit unit
) {
}
