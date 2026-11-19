package com.dosirock.mealplan.dto;

import com.dosirock.ingredient.domain.IngredientManagementType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

// AI 주간 제안에 필요한 재료 기준과 보유 상태 및 추천 조건 스냅샷
public record AiMealPlanRequest(
        // weekStartDate: 대상 주 시작일, 월요일만 허용
        @NotNull LocalDate weekStartDate,

        // servings: 1인분 고정, 응답의 servings와 비교해 AI가 바꾸지 않았는지 확인
        @NotNull @Min(1) @Max(1) Integer servings,

        // allowedIngredients: 보유 여부와 무관한 58종 전체, DB 조회 없이 이 목록으로만 재료 기준을 판정
        @NotNull @Size(min = 58, max = 58) List<@NotNull @Valid AllowedIngredient> allowedIngredients,

        // inventory: 등록된 재료만 포함, 미등록과 수량 0은 미보유로 판정
        @NotNull List<@NotNull @Valid OwnedIngredient> inventory,

        // priorityIngredientIds: 먼저 쓸 재료, 각각 월~화 중 최소 1일 사용이 검증 기준
        @NotNull List<@NotNull @Positive Long> priorityIngredientIds,

        // preferredIngredientIds: 먹고 싶은 재료, AI 입력에서는 wantedIngredientIds로 전달
        @NotNull List<@NotNull @Positive Long> preferredIngredientIds,

        // includeSoup: false면 SOUP 구성 금지, true여도 주 3일까지
        @NotNull Boolean includeSoup
) {
    // API와 동일한 단위 표기와 정밀도를 가진 허용 재료
    public record AllowedIngredient(
            // ingredientId: 서비스 공통 재료 ID
            @NotNull @Positive Long ingredientId,

            // name: 재료 이름, 상비 반찬과 상품 범위 식별에도 사용
            @NotBlank String name,

            // unit: Enum 코드가 아닌 g, ml, 개 표기
            @NotBlank String unit,

            // decimalPlaces: 허용 소수 자릿수, AI 입력에서는 quantityScale로 전달
            @NotNull @Min(0) @Max(1) Integer decimalPlaces,

            // managementType: 수량 관리와 기본 재료 구분
            @NotNull IngredientManagementType managementType
    ) {
    }

    // 수량 재료의 보유량 또는 기본 재료의 보유 여부
    public record OwnedIngredient(
            // ingredientId: 허용 재료 목록에 있는 재료 ID
            @NotNull @Positive Long ingredientId,

            // quantity: 수량 재료의 보유량, 기본 재료는 null
            BigDecimal quantity,

            // present: 기본 재료의 보유 여부, 수량 재료는 null
            Boolean present
    ) {
    }
}
