package com.dosirock.external.kape.dto;

// KAPE 소비자가격 응답 한 행의 원문 값, 날짜와 숫자 해석은 가격 선택 단계에서 수행
public record KapePriceItem(
        // surveyDate: 조사일 standYmd, 평년 행은 평년
        String surveyDate,
        // judgeKind: 축종 코드, 문자열의 선행 0 유지
        String judgeKind,
        // itemCode, itemName: 품목 코드와 이름 itemCd, itemNm
        String itemCode,
        String itemName,
        // gradeName: 매핑 조건과 비교할 가격 구분명 grdNm
        String gradeName,
        // unit: 가격의 원본 규격, 예: 원/100g
        String unit,
        // price: 소비자 평균가격 ntslPrc, 원
        String price
) {
}
