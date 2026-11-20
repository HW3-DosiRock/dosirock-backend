package com.dosirock.mealplan.domain;

// 하루 도시락의 조리 요리 구성 유형
public enum MealPlanDayType {
    ONE,  // 한그릇형: 덮밥, 볶음밥, 비빔밥류 중 1개
    SIDE, // 반찬형: 조리 반찬 2개
    SOUP  // 국물 포함형: 국 또는 찌개 1개와 조리 반찬 1개
}
