package com.dosirock.idempotency.domain;

import com.dosirock.user.domain.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

// 사용자와 작업별 요청 해시 및 재요청에 반환할 성공 응답을 저장하는 엔티티
@Entity
@Table(name = "idempotency_keys")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class IdempotencyKey {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 요청 처리 기록이 연결되는 사용자 계정
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    // 같은 사용자와 요청 키를 구분하는 작업 종류
    @Enumerated(EnumType.STRING)
    @Column(name = "operation", nullable = false, length = 32)
    private IdempotencyOperation operation;

    // 클라이언트가 같은 요청에 유지하는 UUID
    @Column(name = "idempotency_key", nullable = false)
    private UUID idempotencyKey;

    // 요청을 처리하는 Service가 정규화한 요청 내용의 SHA-256 해시값
    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    // 최초 처리와 재요청에 공통으로 반환할 성공 응답 JSON 본문
    @Column(name = "response_body", nullable = false, columnDefinition = "text")
    private String responseBody;

    // Service의 Clock으로 계산한 성공 기록 만료 시각
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    // 생성자: 요청 식별 정보와 성공 응답 및 만료 시각 확인 후 기록 생성
    public IdempotencyKey(
            User user,
            IdempotencyOperation operation,
            UUID idempotencyKey,
            String requestHash,
            String responseBody,
            Instant expiresAt
    ) {
        if (user == null || operation == null || idempotencyKey == null || expiresAt == null) {
            throw new IllegalArgumentException("사용자와 작업, 요청 키 및 만료 시각은 null일 수 없습니다.");
        }
        if (requestHash == null || !requestHash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("요청 해시는 소문자 16진수 64자리여야 합니다.");
        }
        if (responseBody == null || responseBody.isBlank()) {
            throw new IllegalArgumentException("성공 응답 본문은 null이나 빈 문자열일 수 없습니다.");
        }
        this.user = user;
        this.operation = operation;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
        this.responseBody = responseBody;
        this.expiresAt = expiresAt;
    }
}
