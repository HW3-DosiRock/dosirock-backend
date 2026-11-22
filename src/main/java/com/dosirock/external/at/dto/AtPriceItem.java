package com.dosirock.external.at.dto;

// aT 최근일자 가격 응답 한 행의 원문 값, 숫자와 날짜 해석은 가격 선택 단계에서 수행
// 잘못된 행을 수집 전체가 아닌 해당 후보만 제외하도록 문자열 그대로 보관하며 미제공 값은 null
public record AtPriceItem(
        // surveyDate: 조사일 exmn_ymd, YYYYMMDD
        String surveyDate,
        // seCode: 도매, 소매 구분 코드 se_cd
        String seCode,
        // categoryCode: 부류 코드 ctgry_cd
        String categoryCode,
        // itemCode, itemName: 품목 코드와 이름 item_cd, item_nm
        String itemCode,
        String itemName,
        // varietyCode, varietyName: 품종 코드와 이름 vrty_cd, vrty_nm
        String varietyCode,
        String varietyName,
        // gradeCode, gradeName: 등급 코드와 이름 grd_cd, grd_nm
        String gradeCode,
        String gradeName,
        // unit, unitSize: 조사 단위와 가격 기준 수량 원문 unit, unit_sz
        String unit,
        String unitSize,
        // price: 조사일 평균가격 exmn_dd_prc, 원
        String price,
        // weekAgoPrice: 같은 행의 1주일 전 가격 ww1_bfr_prc, 원
        String weekAgoPrice
) {
}
