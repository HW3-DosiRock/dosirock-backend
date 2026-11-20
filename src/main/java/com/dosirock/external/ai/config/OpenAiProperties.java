package com.dosirock.external.ai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

// OpenAI 호출에 사용할 인증키와 모델 설정
@ConfigurationProperties(prefix = "openai")
public record OpenAiProperties(String apiKey, String model) {

    // 설정 객체의 문자열 출력에서 인증키 원문 제외
    @Override
    public String toString() {
        return "OpenAiProperties[apiKey=***, model=" + model + "]";
    }
}
