package com.dosirock.mealplan.domain;

// 이번 주 도시락 계획의 상태
// NONE은 조회 응답 전용이고 DRAFT, CONFIRMED만 DB에 저장
public enum MealPlanStatus {
    NONE,        // 대상 주의 계획 없음
    DRAFT,       // 저장된 계획의 확정 전 상태, 다시 제안과 조건 변경 허용
    CONFIRMED    // 저장된 계획의 확정 완료 상태, 메뉴 변경 불가
}
