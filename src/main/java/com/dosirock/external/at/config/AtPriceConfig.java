package com.dosirock.external.at.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

// aT 가격 호출의 요청별 연결과 응답 제한시간 구성
@Configuration
public class AtPriceConfig {

    // aT 요청 한 건의 연결 제한시간
    public static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    // aT 요청 한 건의 응답 제한시간, 전체 페이지 수집 시간과 구분
    public static final Duration READ_TIMEOUT = Duration.ofSeconds(10);

    // Spring Boot의 메시지 변환 설정을 유지한 aT 전용 Client
    // 요청마다 제한시간이 같아 팩토리(요청 생성기)를 호출별로 만들지 않고 하나만 사용
    // 재시도는 이 Client를 호출하는 수집 계층에서 관리하며 HttpClient의 별도 재시도 설정은 추가하지 않음
    @Bean
    public RestClient atPriceRestClient(RestClient.Builder builder) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .build();
        // JdkClientHttpRequestFactory: RestClient가 실제 HTTP 요청을 만들 때 쓰는 요청 생성기 (Java 기본 HttpClient로 전송, 응답 제한시간 지정)
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(READ_TIMEOUT);
        return builder.requestFactory(factory).build();
    }
}
