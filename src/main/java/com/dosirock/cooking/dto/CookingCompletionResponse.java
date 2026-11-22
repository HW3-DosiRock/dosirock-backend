package com.dosirock.cooking.dto;

import com.dosirock.price.domain.CostEstimationStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

// 조리 완료 당시 기록 식별자와 시각, 재료비 및 예상 절약액
public record CookingCompletionResponse(
        @Schema(description = "조리 완료 기록 식별자")
        Long cookingRecordId,
        @Schema(description = "실제 조리 완료 시각")
        Instant completedAt,
        @Schema(description = "하루 전체 필요량 기준 예상 재료비, 미산정이면 0")
        BigDecimal estimatedCost,
        @Schema(description = "전체 산정 COMPLETE, 부분 산정 PARTIAL, 미산정 UNAVAILABLE")
        CostEstimationStatus estimationStatus,
        @Schema(description = "완료 당시 가격이 누락된 재료 ID")
        List<Long> missingPriceIngredientIds,
        @Schema(description = "당시 외식 기준 금액에서 재료비를 뺀 값, 음수 허용, 미산정이면 null", types = {"number", "null"})
        BigDecimal estimatedSavings
) {
}
