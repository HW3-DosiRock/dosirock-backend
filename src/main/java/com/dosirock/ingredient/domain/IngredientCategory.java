package com.dosirock.ingredient.domain;

// 재료 분류 코드, DB 저장값과 API 응답값으로 사용
public enum IngredientCategory {
    VEGETABLE, // 채소
    MUSHROOM,  // 버섯
    MEAT,      // 육류
    SEAFOOD,   // 수산
    OTHER,     // 기타
    BASIC      // 기본 재료
}
