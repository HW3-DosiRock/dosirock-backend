package com.dosirock.ingredient.domain;

import lombok.Getter;

// 재료 계산 단위의 코드와 공통 표기 정의
@Getter
public enum IngredientUnit {
    G("g"),      // 그램
    ML("ml"),    // 밀리리터
    PIECE("개"); // 개

    // API 응답과 가격의 baseUnit에 사용할 단위 표기
    private final String symbol;

    // 생성자: 단위 코드에 대응하는 표기 연결
    IngredientUnit(String symbol) {
        this.symbol = symbol;
    }
}
