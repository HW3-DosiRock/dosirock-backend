package com.dosirock.external.at.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

// aT 최근일자 가격 API의 호출 주소와 공공데이터 인증키 설정
@ConfigurationProperties(prefix = "external.at")
public record AtPriceProperties(String priceUrl, String serviceKey) {

    // 설정 객체의 문자열 출력에서 인증키 원문 제외
    @Override
    public String toString() {
        return "AtPriceProperties[priceUrl=" + priceUrl + ", serviceKey=***]";
    }
}
