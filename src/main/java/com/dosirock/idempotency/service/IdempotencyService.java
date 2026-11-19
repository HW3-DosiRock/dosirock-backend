package com.dosirock.idempotency.service;

import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.idempotency.domain.IdempotencyKey;
import com.dosirock.idempotency.domain.IdempotencyOperation;
import com.dosirock.idempotency.repository.IdempotencyKeyRepository;
import com.dosirock.user.domain.User;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

// 호출자 트랜잭션에 참여하는 동일 요청의 성공 응답 재생과 처리 기록 저장
@Service
@RequiredArgsConstructor
public class IdempotencyService {

    private static final Duration RETENTION = Duration.ofDays(7);

    // 사용자와 작업별 요청 기록 조회 및 성공 응답 저장
    private final IdempotencyKeyRepository idempotencyKeyRepository;
    // 요청 기록의 만료 판정과 7일 보관 만료 시각 계산용 Clock
    private final Clock clock;

    // 호출부의 사용자 락 획득 후 유효한 동일 요청의 응답 재생 또는 만료 키 재사용 준비
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<String> findResponse(
            Long userId,
            IdempotencyOperation operation,
            UUID key,
            String requestHash
    ) {
        Optional<IdempotencyKey> existing = idempotencyKeyRepository.findByUserIdAndOperationAndIdempotencyKey(
                userId,
                operation,
                key
        );
        if (existing.isEmpty()) {
            return Optional.empty();
        }
        IdempotencyKey record = existing.get();
        Instant now = clock.instant();
        // 만료 키는 내용과 관계없이 새 요청으로 처리하므로 해시 비교 전에 삭제
        if (!record.getExpiresAt().isAfter(now)) {
            idempotencyKeyRepository.deleteExpiredKey(record.getId(), now);
            return Optional.empty();
        }
        if (!record.getRequestHash().equals(requestHash)) {
            throw new BusinessException(ErrorCode.IDEMPOTENCY_KEY_CONFLICT);
        }
        return Optional.of(record.getResponseBody());
    }

    // 업무 변경과 함께 커밋하거나 롤백할 성공 응답과 7일 뒤 만료 시각 저장
    @Transactional(propagation = Propagation.MANDATORY)
    public void saveResponse(
            User user,
            IdempotencyOperation operation,
            UUID key,
            String requestHash,
            String responseBody
    ) {
        Instant now = clock.instant();
        idempotencyKeyRepository.save(new IdempotencyKey(
                user,
                operation,
                key,
                requestHash,
                responseBody,
                now.plus(RETENTION)
        ));
    }
}
