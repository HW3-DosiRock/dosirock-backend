package com.dosirock.ingredient.domain;

// 재료 관리 방식 코드, DB 저장값과 API 응답값으로 사용
public enum IngredientManagementType {
    QUANTITY, // 수량과 권장 사용일 관리
    PRESENCE  // 있음과 없음만 관리
}
