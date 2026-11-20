package com.dosirock.mealplan.domain;

// 주간 제안 이용 횟수의 집계 구분, 구분마다 일일 한도가 다름
public enum MealPlanUsageScope {
    TOTAL,                       // 제안과 다시 제안 전체
    WEEKLY_RESUGGESTION,         // 주간 전체 다시 제안
    DAY_RESUGGESTION_MONDAY,     // 월요일 다시 제안
    DAY_RESUGGESTION_TUESDAY,    // 화요일 다시 제안
    DAY_RESUGGESTION_WEDNESDAY,  // 수요일 다시 제안
    DAY_RESUGGESTION_THURSDAY,   // 목요일 다시 제안
    DAY_RESUGGESTION_FRIDAY      // 금요일 다시 제안
}
