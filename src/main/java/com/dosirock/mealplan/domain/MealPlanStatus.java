package com.dosirock.mealplan.domain;

// 이번 주 도시락 계획의 상태
public enum MealPlanStatus {
    NONE,        // 이번 주 계획이 아직 없음 → 앱: 조건 고르기 화면
    GENERATING,  // AI가 만드는 중 → 앱: 기다리는 화면
    READY        // 계획 있음 → 앱: 월~금 레시피 목록
}
