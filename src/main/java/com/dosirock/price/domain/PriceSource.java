package com.dosirock.price.domain;

// 외부 API와 서버 등록 자료를 구분하는 가격 출처 코드
public enum PriceSource {
    AT,              // aT 농수산물 API 가격
    KAPE,            // KAPE 축산물 API 가격
    REFERENCE_CSV,   // CSV 기반 기준가격
    REFERENCE_SURVEY // 직접 조사 상품 기준가격
}
