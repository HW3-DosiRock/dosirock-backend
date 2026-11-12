package com.dosirock.global.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

// @Scheduled 메서드의 주기 실행 활성화 설정
// app.scheduling.enabled: 자동 실행 여부, 미설정 시 활성화
// 테스트에서는 false로 설정해 예약 작업과 테스트의 DB 처리 간섭 방지
@Configuration
@EnableScheduling
@ConditionalOnProperty(
        name = "app.scheduling.enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class SchedulingConfig {
}
