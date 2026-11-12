package com.dosirock.global.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

// 현재 시각을 사용하는 Service가 운영과 테스트에서 서로 다른 시계를 주입받을 수 있도록 설정
@Configuration
public class TimeConfig {

    // 시각 저장과 비교에 사용할 UTC 기준 시계
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
