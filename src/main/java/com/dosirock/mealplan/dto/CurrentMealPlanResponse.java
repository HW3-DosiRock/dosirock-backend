package com.dosirock.mealplan.dto;

import com.dosirock.mealplan.domain.MealPlanStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;

// 이번 주 계획의 상태와 날짜, 저장된 구성 및 일일 이용 정보
public record CurrentMealPlanResponse(
        @Schema(description = "응답 구성 시점의 재료 보유 여부")
        boolean hasInventory,
        @Schema(description = "계획 없음 NONE, 초안 DRAFT, 확정 CONFIRMED")
        MealPlanStatus status,
        @Schema(description = "대상 주 월요일", example = "2026-11-23")
        LocalDate weekStartDate,
        @Schema(description = "최초 표시의 기본 선택 날짜, 평일은 오늘이고 주말은 대상 주 월요일")
        LocalDate defaultSelectedDate,
        @Schema(description = "저장된 주간 계획, NONE이면 null", types = {"object", "null"})
        MealPlanResponse plan,
        @Schema(description = "전체 제안의 남은 일일 이용 횟수", minimum = "0", maximum = "15")
        int remainingDailyCount,
        @Schema(description = "주간 계획 다시 제안의 남은 일일 횟수", minimum = "0", maximum = "2")
        int remainingWeeklyResuggestionCount,
        @Schema(description = "다음 한국 자정의 초기화 시각", example = "2026-11-23T15:00:00Z")
        Instant resetsAt
) {
}
