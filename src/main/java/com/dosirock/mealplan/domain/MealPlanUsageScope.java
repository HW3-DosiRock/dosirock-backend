package com.dosirock.mealplan.domain;

import java.time.DayOfWeek;

// 주간 제안 이용 횟수의 집계 구분, 구분마다 일일 한도가 다름
public enum MealPlanUsageScope {
    TOTAL,                       // 전체 제안, 최초 생성과 모든 다시 제안 합산
    WEEKLY_RESUGGESTION,         // 주간 계획 다시 제안
    DAY_RESUGGESTION_MONDAY,     // 월요일 계획 다시 제안
    DAY_RESUGGESTION_TUESDAY,    // 화요일 계획 다시 제안
    DAY_RESUGGESTION_WEDNESDAY,  // 수요일 계획 다시 제안
    DAY_RESUGGESTION_THURSDAY,   // 목요일 계획 다시 제안
    DAY_RESUGGESTION_FRIDAY;     // 금요일 계획 다시 제안

    // 월~금의 요일을 해당 다시 제안 집계 구분으로 변환
    public static MealPlanUsageScope fromDayOfWeek(DayOfWeek dayOfWeek) {
        if (dayOfWeek == null) {
            throw new IllegalArgumentException("집계할 요일은 필수입니다.");
        }
        return switch (dayOfWeek) {
            case MONDAY -> DAY_RESUGGESTION_MONDAY;
            case TUESDAY -> DAY_RESUGGESTION_TUESDAY;
            case WEDNESDAY -> DAY_RESUGGESTION_WEDNESDAY;
            case THURSDAY -> DAY_RESUGGESTION_THURSDAY;
            case FRIDAY -> DAY_RESUGGESTION_FRIDAY;
            default -> throw new IllegalArgumentException("집계할 요일은 월요일부터 금요일까지 허용합니다.");
        };
    }
}
