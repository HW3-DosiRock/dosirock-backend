package com.dosirock.inventory.dto;

import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.inventory.domain.InventoryItem;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;

// 사용 우선순위 재료의 보유 정보와 소비기한 및 남은 일수
@Schema(description = "사용 우선순위 재료")
public record InventoryPriorityItemResponse(
        @Schema(description = "서비스 공통 재료 ID", example = "1")
        Long ingredientId,

        @Schema(description = "재료 이름", example = "양파")
        String name,

        @Schema(description = "현재 보유량", example = "300")
        BigDecimal quantity,

        @Schema(description = "재료 단위", allowableValues = {"g", "ml", "개"}, example = "g")
        String unit,

        @Schema(description = "저장된 소비기한", format = "date", example = "2026-11-16")
        LocalDate expirationDate,

        @Schema(description = "한국 날짜 기준 남은 일수, 오늘은 0이며 지난 날짜는 음수", example = "-2")
        long remainingDays
) {

    // 우선순위 재고와 계산된 남은 일수의 응답 변환
    public static InventoryPriorityItemResponse from(InventoryItem item, long remainingDays) {
        Ingredient ingredient = item.getIngredient();
        return new InventoryPriorityItemResponse(
                ingredient.getId(),
                ingredient.getName(),
                item.getQuantity(),
                ingredient.getUnit().getSymbol(),
                item.getExpirationDate(),
                remainingDays
        );
    }
}
