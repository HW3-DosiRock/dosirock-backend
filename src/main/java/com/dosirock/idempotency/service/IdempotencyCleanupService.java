package com.dosirock.idempotency.service;

import com.dosirock.idempotency.repository.IdempotencyKeyRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;

// 보관 기간이 지난 요청 처리 기록과 성공 응답의 정기 삭제
@Service
@RequiredArgsConstructor
public class IdempotencyCleanupService {

    // 만료 조건에 따른 요청 처리 기록 삭제
    private final IdempotencyKeyRepository idempotencyKeyRepository;
    // 보관 기간 만료 판정용 Clock
    private final Clock clock;

    // 만료 시각이 현재 시각 이하인 기록 삭제, 한국 시간 매시간 정각 실행
    @Scheduled(cron = "0 0 * * * *", zone = "Asia/Seoul")
    @Transactional
    public void deleteExpiredKeys() {
        Instant now = clock.instant();
        idempotencyKeyRepository.deleteExpiredKeys(now);
    }
}
