package com.dosirock.mealplan.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import java.time.DayOfWeek;

// 저장된 주간 구성과 추천 조건을 유지하는 요일별 AI 다시 제안 입력
public record AiMealPlanDayRequest(
        // input: 현재 재료 기준과 보유 상태 및 저장된 추천 조건
        @NotNull @Valid AiMealPlanRequest input,

        // previousPlan: 교체 전 주간 전체 구성, 나머지 요일 유지와 기존 메뉴 제외의 기준
        @NotNull @Valid AiMealPlanResponse previousPlan,

        // dayOfWeek: 새로 생성할 하루, 월요일부터 금요일까지 허용
        @NotNull DayOfWeek dayOfWeek
) {
}
