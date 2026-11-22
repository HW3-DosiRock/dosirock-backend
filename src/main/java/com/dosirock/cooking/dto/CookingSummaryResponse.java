package com.dosirock.cooking.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

// 한국 기준 이번 달의 조리 완료 횟수와 예상 절약액 및 가격 산정 상태별 기록 수
public record CookingSummaryResponse(
        @Schema(description = "한국 기준 대상 월", example = "2026-11")
        String month,
        @Schema(description = "미산정을 포함한 전체 조리 완료 횟수", minimum = "0")
        long completedCount,
        @Schema(description = "완료 당시 절약액 합계, 음수 유지, 미산정 제외, 합산할 금액이 없으면 0")
        BigDecimal estimatedSavings,
        @Schema(description = "부분 산정 기록 수, 해당 절약액은 합계에 포함", minimum = "0")
        long partialEstimationCount,
        @Schema(description = "미산정 기록 수, 해당 절약액은 합계에서 제외", minimum = "0")
        long unavailableEstimationCount
) {
}
