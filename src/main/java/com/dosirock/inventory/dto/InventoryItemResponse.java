package com.dosirock.inventory.dto;

import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.domain.IngredientCategory;
import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.ingredient.domain.IngredientStorageMethod;
import com.dosirock.inventory.domain.InventoryItem;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;

// 냉장고의 보유 정보와 목록 표시 및 편집에 필요한 재료 기준 정보
@Schema(description = "사용자별 냉장고 재료")
@JsonInclude(JsonInclude.Include.ALWAYS)
public record InventoryItemResponse(
        @Schema(description = "서비스 공통 재료 ID", example = "1")
        Long ingredientId,

        @Schema(description = "재료 이름", example = "양파")
        String name,

        @Schema(description = "재료 단위", allowableValues = {"g", "ml", "개"}, example = "g")
        String unit,

        @Schema(description = "재료 관리 방식")
        IngredientManagementType managementType,

        @Schema(
                description = "현재 보유량, 기본 재료는 null",
                types = {"number", "null"},
                example = "300"
        )
        BigDecimal quantity,

        @Schema(
                description = "저장된 소비기한, 기본 재료는 null",
                types = {"string", "null"},
                format = "date",
                example = "2026-12-02"
        )
        LocalDate expirationDate,

        @Schema(
                description = "기본 재료는 true, 수량 재료는 null",
                types = {"boolean", "null"},
                example = "true"
        )
        Boolean present,

        @Schema(description = "재료 분류")
        IngredientCategory category,

        @Schema(description = "수량의 허용 소수 자릿수", example = "0")
        short decimalPlaces,

        @Schema(
                description = "권장 사용일 안내용 보관 방법, 기본 재료는 null",
                types = {"string", "null"}
        )
        IngredientStorageMethod storageMethod,

        @Schema(
                description = "소비기한 기본값 계산용 보관 일수, 기본 재료는 null",
                types = {"integer", "null"},
                example = "14"
        )
        Integer storageDays
) {

    // 재고 행의 존재를 기본 재료의 보유 상태로 변환하고 재료 기준 정보 결합
    public static InventoryItemResponse from(InventoryItem item) {
        Ingredient ingredient = item.getIngredient();
        return new InventoryItemResponse(
                ingredient.getId(),
                ingredient.getName(),
                ingredient.getUnit().getSymbol(),
                ingredient.getManagementType(),
                item.getQuantity(),
                item.getExpirationDate(),
                ingredient.getManagementType() == IngredientManagementType.PRESENCE ? Boolean.TRUE : null,
                ingredient.getCategory(),
                ingredient.getDecimalPlaces(),
                ingredient.getStorageMethod(),
                ingredient.getStorageDays()
        );
    }
}
