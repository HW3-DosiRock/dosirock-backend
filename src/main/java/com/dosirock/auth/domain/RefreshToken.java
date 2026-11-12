package com.dosirock.auth.domain;

import com.dosirock.user.domain.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

// 사용자별 현재 Refresh 토큰 해시와 로그인 세션을 저장하는 엔티티
@Entity
@Table(name = "refresh_tokens")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RefreshToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 사용자 계정당 현재 로그인 세션 1개 연결
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    private User user;

    // Refresh 토큰 원문 대신 저장하는 SHA-256 해시값 (64자리 16진수)
    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    private String tokenHash;

    // 새 로그인 시 교체하고 토큰 재발급 시 유지하는 세션 식별자
    @Column(name = "session_id", nullable = false)
    private UUID sessionId;

    // Refresh 토큰과 현재 로그인 세션의 만료 시각
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    // 생성자: Service에서 전달한 토큰 해시와 로그인 세션 정보 저장
    public RefreshToken(User user, String tokenHash, UUID sessionId, Instant expiresAt) {
        this.user = user;
        this.tokenHash = tokenHash;
        this.sessionId = sessionId;
        this.expiresAt = expiresAt;
    }

    // 세션 식별자를 유지한 Refresh 토큰 해시와 만료 시각 교체
    public void rotate(String tokenHash, Instant expiresAt) {
        this.tokenHash = tokenHash;
        this.expiresAt = expiresAt;
    }
}
