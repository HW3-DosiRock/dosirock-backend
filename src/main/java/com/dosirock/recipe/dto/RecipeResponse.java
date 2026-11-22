package com.dosirock.recipe.dto;

import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.price.domain.CostEstimationStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;

// 저장된 조리 단계와 현재 재고 및 가격을 반영한 메뉴별 상세 레시피
public record RecipeResponse(
        @Schema(description = "주간 계획의 메뉴 ID", example = "1")
        Long menuId,
        @Schema(description = "메뉴 이름", example = "달걀국")
        String name,
        @Schema(description = "기본 재료를 포함한 메뉴의 전체 재료")
        List<Ingredient> ingredients,
        @Schema(description = "저장된 조리 순서")
        List<Step> steps,
        @Schema(description = "보유 여부와 무관한 메뉴 전체 사용량 기준 예상 재료비, 원 단위")
        BigDecimal estimatedCost,
        @Schema(description = "전체 산정 COMPLETE, 부분 산정 PARTIAL, 미산정 UNAVAILABLE")
        CostEstimationStatus estimationStatus,
        @Schema(description = "비용 계산에서 가격이 누락된 재료 ID")
        List<Long> missingPriceIngredientIds
) {
    // 기준 수량과 해당 메뉴에 사용할 수 있는 양 및 표시용 계량 안내
    @Schema(name = "RecipeIngredient")
    public record Ingredient(
            @Schema(description = "재료 ID")
            Long ingredientId,
            @Schema(description = "재료 이름")
            String name,
            @Schema(description = "수량 관리 QUANTITY, 보유 여부 관리 PRESENCE")
            IngredientManagementType managementType,
            @Schema(description = "계획에 저장된 메뉴 필요량")
            BigDecimal quantity,
            @Schema(description = "기준 단위", allowableValues = {"g", "ml", "개"})
            String unit,
            @Schema(description = "앞선 구성 배분 후 이 메뉴에 사용할 수 있는 양, 냉장고 전체 보유량과 구분")
            BigDecimal availableQuantity,
            @Schema(description = "메뉴 필요량에서 사용 가능량을 뺀 부족량")
            BigDecimal shortageQuantity,
            @Schema(description = "기준 수량을 함께 표시한 계량 안내, 환산하지 않으면 null", types = {"string", "null"})
            String measurementHint
    ) {
    }

    // 순서가 정해진 조리 설명과 해당 단계에서 사용하는 재료 ID
    @Schema(name = "RecipeStepResponse")
    public record Step(
            @Schema(description = "1부터 시작하는 조리 순서")
            int stepNumber,
            @Schema(description = "단계별 조리 설명")
            String instruction,
            @Schema(description = "사용 재료 ID, 재료를 다루지 않는 대기 단계는 빈 목록")
            List<Long> ingredientIds
    ) {
    }
}
