package com.dosirock.ingredient.dto;

import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.domain.IngredientCategory;
import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.ingredient.domain.IngredientStorageMethod;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

// 냉장고와 레시피 및 가격 계산에 사용할 재료 기준 정보 응답
@Schema(description = "서비스 공통 재료 기준 정보")
@JsonInclude(JsonInclude.Include.ALWAYS) // 기본 재료의 보관 정보도 null 필드로 유지
public record IngredientResponse(
        @Schema(description = "재료 식별자", example = "1")
        Long id,

        @Schema(description = "서비스 표시용 재료 이름", example = "양파")
        String name,

        @Schema(description = "재료 분류 코드", example = "VEGETABLE")
        IngredientCategory category,

        @Schema(description = "수량과 가격 계산에 사용할 단위", allowableValues = {"g", "ml", "개"}, example = "g")
        String unit,

        @Schema(description = "허용 소수 자릿수, 기본 재료는 0", minimum = "0", maximum = "1", example = "0")
        short decimalPlaces,

        @Schema(description = "관리 방식 코드: QUANTITY(수량 관리), PRESENCE(보유 여부 관리)", example = "QUANTITY")
        IngredientManagementType managementType,

        @Schema(
                description = "권장 사용일 안내용 고정 보관 방법(실온, 냉장, 냉동), 기본 재료는 null",
                types = {"string", "null"},
                example = "ROOM_TEMPERATURE"
        )
        IngredientStorageMethod storageMethod,

        @Schema(
                description = "권장 사용일 기본값 계산과 안내에 사용할 보관 일수, 기본 재료는 null",
                types = {"integer", "null"},
                minimum = "1",
                example = "14"
        )
        Integer storageDays
) {

    // Ingredient 엔티티를 외부 단위 표기를 사용하는 재료 목록 항목으로 변환
    public static IngredientResponse from(Ingredient ingredient) {
        return new IngredientResponse(
                ingredient.getId(),
                ingredient.getName(),
                ingredient.getCategory(),
                ingredient.getUnit().getSymbol(),
                ingredient.getDecimalPlaces(),
                ingredient.getManagementType(),
                ingredient.getStorageMethod(),
                ingredient.getStorageDays()
        );
    }
}
