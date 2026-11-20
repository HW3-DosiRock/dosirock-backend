package com.dosirock.recipe.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.util.List;

// 저장된 메뉴의 이름과 재료 및 기준 수량을 전달하는 AI 상세 조리법 입력
public record AiRecipeRequest(
        // name: 주간 계획에 저장된 메뉴 이름
        @NotBlank String name,

        // ingredients: 보유 여부와 무관한 해당 메뉴의 전체 재료와 양념
        @NotEmpty List<@NotNull @Valid IngredientInput> ingredients
) {

    // AI가 변경하지 않고 조리 단계에 사용할 메뉴의 재료 기준
    public record IngredientInput(
            // ingredientId: 서비스 공통 재료 ID
            @NotNull @Positive Long ingredientId,

            // name: 저장된 재료 이름, 상품 범위 식별에도 사용
            @NotBlank String name,

            // quantity: 계획에서 정한 기준 수량, 계량 안내와 별도로 유지
            @NotNull @DecimalMin(value = "0", inclusive = false) @DecimalMax("99999") BigDecimal quantity,

            // unit: 재료 기준 단위인 g, ml, 개 표기
            @NotBlank String unit
    ) {
    }
}
