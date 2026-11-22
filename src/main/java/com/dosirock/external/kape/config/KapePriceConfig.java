package com.dosirock.external.kape.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

// KAPE 가격 호출의 요청별 연결과 응답 제한시간 구성
@Configuration
public class KapePriceConfig {

    // KAPE 요청 한 건의 연결 제한시간
    public static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    // KAPE 요청 한 건의 응답 제한시간, 날짜 탐색 전체 시간과 구분
    public static final Duration READ_TIMEOUT = Duration.ofSeconds(10);

    // Spring Boot의 메시지 변환 설정을 유지한 KAPE 전용 Client
    @Bean
    public RestClient kapePriceRestClient(RestClient.Builder builder) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .build();
        // JdkClientHttpRequestFactory: Java 기본 HttpClient로 전송할 요청 생성과 응답 제한시간 적용
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(READ_TIMEOUT);
        return builder.requestFactory(factory).build();
    }
}
