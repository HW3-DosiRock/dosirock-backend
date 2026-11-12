package com.dosirock.auth.service;

import com.dosirock.auth.repository.RefreshTokenRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;

// 만료된 Refresh 토큰과 로그인 세션 정보의 정기 삭제
@Service
@RequiredArgsConstructor
public class RefreshTokenCleanupService {

    // 만료 조건에 따른 토큰과 세션 행 삭제
    private final RefreshTokenRepository refreshTokenRepository;
    // 세션 만료 판정용 Clock
    private final Clock clock;

    // 만료 시각이 현재 시각 이하인 세션 삭제, 한국 시간 매시간 정각 실행
    @Scheduled(cron = "0 0 * * * *", zone = "Asia/Seoul")
    @Transactional
    public void deleteExpiredTokens() {
        Instant now = clock.instant();
        refreshTokenRepository.deleteExpiredTokens(now);
    }
}
