package com.dosirock.mealplan.dto;

import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.price.domain.CostEstimationStatus;
import com.dosirock.price.domain.PriceSource;
import com.dosirock.price.domain.PriceStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

// 주간 계획의 부족 재료와 부족 사용량 기준 예상 비용
public record MealPlanShortageResponse(
        @Schema(description = "부족량이 양수인 재료 목록, 분류 코드와 분류 안 표시 순서 적용")
        List<Item> items,

        @Schema(description = "부족 사용량의 예상 비용 합계(원), 판매 포장 전체 구매금액과 구분")
        BigDecimal totalCost,

        @Schema(description = "전체 산정 COMPLETE, 부분 산정 PARTIAL, 미산정 UNAVAILABLE. 부족 재료가 없으면 COMPLETE와 0원")
        CostEstimationStatus costEstimationStatus,

        @Schema(description = "가격이 없어 비용 계산에서 제외한 부족 재료 ID 목록")
        List<Long> missingPriceIngredientIds
) {

    // 부족 재료의 수량과 관리 방식, 사용 메뉴 및 참고 가격과 구매 링크
    @Schema(name = "MealPlanShortageItem")
    public record Item(
            @Schema(description = "서비스 공통 재료 ID")
            Long ingredientId,

            @Schema(description = "재료 이름")
            String name,

            @Schema(description = "주간 부족량, 기본 재료도 미보유 시 실제 필요량 반환", exclusiveMinimumValue = 0)
            BigDecimal amount,

            @Schema(description = "부족량의 단위", allowableValues = {"g", "ml", "개"})
            String unit,

            @Schema(description = "수량 관리 QUANTITY, 보유 여부 관리 PRESENCE")
            IngredientManagementType managementType,

            @Schema(description = "이 재료를 사용하는 메뉴 이름, 월~금 순서로 중복 제거. 상비 반찬은 재료 이름")
            List<String> menuNames,

            @Schema(description = "부족 사용량 비용 계산의 기준이 된 참고 가격 정보")
            PriceInfo priceInfo,

            @Schema(description = "쿠팡 구매용 제휴 URL, 미등록 시 null", types = {"string", "null"}, format = "uri")
            String purchaseUrl
    ) {
    }

    // 기준 수량의 표시 가격과 출처 및 자료 사용 가능 여부
    public record PriceInfo(
            @Schema(description = "기준 수량에 대한 원 단위 표시 가격, 가격 정보가 없으면 null", types = {"number", "null"})
            BigDecimal price,

            @Schema(description = "가격에 대응하는 기준 수량, 가격 정보가 없으면 null", types = {"number", "null"})
            BigDecimal baseQuantity,

            @Schema(description = "기준 수량의 단위, 가격 정보가 없으면 null", types = {"string", "null"})
            String unit,

            @Schema(description = "가격 출처")
            PriceSource source,

            @Schema(description = "실제 조사일, 가격 이력이 없으면 null", types = {"string", "null"}, format = "date")
            LocalDate surveyDate,

            @Schema(description = "정상 AVAILABLE, 오래된 자료 STALE, 가격 정보 없음 UNAVAILABLE. STALE도 비용 계산에 포함")
            PriceStatus status
    ) {
    }
}
