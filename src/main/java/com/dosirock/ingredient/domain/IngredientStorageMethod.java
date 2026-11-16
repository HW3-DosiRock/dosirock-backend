package com.dosirock.ingredient.domain;

// 권장 사용일의 보관 기준 안내용 코드, DB 저장값과 API 응답값으로 사용
// 재료별 고정값이며 사용자 선택 및 변경 기능 없음
public enum IngredientStorageMethod {
    ROOM_TEMPERATURE, // 실온
    REFRIGERATED,     // 냉장
    FROZEN            // 냉동
}
