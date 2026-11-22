package com.dosirock.external.at.dto;

import java.util.List;

// aT 가격 응답 한 페이지의 전체 건수와 행 목록
public record AtPricePage(
        // totalCount: 조건에 해당하는 전체 행 수, 전체 페이지 수 계산에 사용
        int totalCount,
        // items: 이 페이지의 행 목록, 수신 후 변경하지 않도록 불변 복사
        List<AtPriceItem> items
) {

    // 생성자: 행 목록의 불변 복사
    public AtPricePage {
        items = List.copyOf(items);
    }
}
