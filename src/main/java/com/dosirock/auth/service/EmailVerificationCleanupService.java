package com.dosirock.auth.service;

import com.dosirock.auth.repository.EmailVerificationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;

// 유효기간이 끝난 이메일 인증 이력의 정기 삭제
@Service
@RequiredArgsConstructor
public class EmailVerificationCleanupService {

    // 만료된 인증 코드와 회원가입 토큰 행 일괄 삭제
    private final EmailVerificationRepository emailVerificationRepository;

    // 인증 코드와 회원가입 토큰의 만료 판정용 Clock
    private final Clock clock;

    // 인증 목적별 만료 이력 삭제, 한국 시간 매시간 정각 실행
    @Scheduled(cron = "0 0 * * * *", zone = "Asia/Seoul")
    @Transactional
    public void deleteExpiredVerifications() {
        Instant now = clock.instant();
        // verifiedAt이 이 기준 시각 이하이면 회원가입 토큰의 유효시간 5분 경과
        Instant signupTokenCutoff = now.minus(EmailVerificationService.SIGNUP_TOKEN_EXPIRATION);

        emailVerificationRepository.deleteExpiredVerifications(
                now,
                signupTokenCutoff
        );
    }
}
