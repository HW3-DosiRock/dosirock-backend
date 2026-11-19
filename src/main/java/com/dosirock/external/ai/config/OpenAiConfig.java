package com.dosirock.external.ai.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.ThreadPoolExecutor;

// OpenAI 호출의 기본 HTTP 설정과 공유 연결 자원 구성
@Configuration
public class OpenAiConfig {

    // 호출별 응답 대기 제한과 달리 공유 Client에 두는 연결 제한시간
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);

    // 본문 전송 자원의 초기 운영 상한, 전체 생성 요청 수 제한과 구분
    private static final int REQUEST_THREADS = 4;
    private static final int REQUEST_QUEUE_CAPACITY = 8;

    // Spring Boot의 메시지 변환 설정을 유지한 OpenAI 기본 Client
    @Bean
    public RestClient openAiRestClient(RestClient.Builder builder) {
        return builder.baseUrl("https://api.openai.com").build();
    }

    // 호출마다 연결 풀을 다시 만들지 않기 위한 공유 JDK Client
    @Bean
    public HttpClient openAiHttpClient() {
        return HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .build();
    }

    // 기본 Executor를 대체하지 않는 본문 전송 풀, 포화 시 대기 없이 거부
    @Bean(defaultCandidate = false)
    public ThreadPoolTaskExecutor openAiRequestExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("openai-request-");
        executor.setCorePoolSize(REQUEST_THREADS);
        executor.setMaxPoolSize(REQUEST_THREADS);
        executor.setQueueCapacity(REQUEST_QUEUE_CAPACITY);
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        return executor;
    }
}
