package com.dosirock.idempotency.repository;

import com.dosirock.idempotency.domain.IdempotencyKey;
import com.dosirock.idempotency.domain.IdempotencyOperation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

// 사용자와 작업별 요청 처리 기록 조회 및 만료 기록 삭제
public interface IdempotencyKeyRepository extends JpaRepository<IdempotencyKey, Long> {

    // 동일 사용자와 작업 범위에 저장된 요청 키 조회
    Optional<IdempotencyKey> findByUserIdAndOperationAndIdempotencyKey(
            Long userId,
            IdempotencyOperation operation,
            UUID idempotencyKey
    );

    // 키 재사용 전 해당 만료 기록만 삭제, 호출자 트랜잭션의 사용자와 재고 변경 감지 유지
    @Modifying
    @Query("DELETE FROM IdempotencyKey record WHERE record.id = :id AND record.expiresAt <= :now")
    void deleteExpiredKey(@Param("id") Long id, @Param("now") Instant now);

    // 만료 시각이 현재 시각과 같거나 이전인 성공 기록 일괄 삭제
    @Modifying
    @Query("DELETE FROM IdempotencyKey record WHERE record.expiresAt <= :now")
    void deleteExpiredKeys(@Param("now") Instant now);
}
