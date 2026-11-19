package com.dosirock.mealplan.domain;

// 이번 주 도시락 계획의 상태
// NONE, GENERATING, READY는 조회 응답 전용이고 DRAFT, CONFIRMED만 DB에 저장
public enum MealPlanStatus {
    NONE,        // 이번 주 계획 없음, 추천 조건 입력 대상
    GENERATING,  // AI 생성 진행 중
    READY,       // 이번 주 계획 있음, 요일별 메뉴 조회 가능
    DRAFT,       // 저장된 계획의 확정 전 상태, 다시 제안과 조건 변경 허용
    CONFIRMED    // 저장된 계획의 확정 완료 상태, 메뉴 변경 불가
}
