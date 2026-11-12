package com.dosirock.auth.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.Objects;

// 이메일 인증 코드 발송 및 확인 이력을 나타내는 엔티티
// 재발송 시 기존 행을 보존하고 최신 요청을 별도 행으로 추가하는 구조
@Entity
@Table(name = "email_verifications")
@Getter
// 필드 임의 변경 방지를 위한 전체 Setter 미사용
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EmailVerification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 인증 대상 이메일 (서비스에서 정규화한 소문자 이메일)
    @Column(name = "email", nullable = false, length = 255)
    private String email;

    // 인증 목적: SIGNUP(회원가입), PASSWORD_RESET(비밀번호 재설정)
    @Enumerated(EnumType.STRING)
    @Column(name = "purpose", nullable = false, length = 20)
    private VerificationPurpose purpose;

    // 인증 코드 원문 대신 저장하는 해시값
    @Column(name = "code_hash", nullable = false, length = 255)
    private String codeHash;

    // 인증 코드 만료 시각
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    // 인증 코드 확인 완료 시각, 확인 전에는 null
    @Column(name = "verified_at")
    private Instant verifiedAt;

    // 회원가입 토큰 원문 대신 저장하는 해시값, 미발급 시 null
    @Column(name = "signup_token_hash", length = 255)
    private String signupTokenHash;

    // 인증 코드 입력 실패 횟수
    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    // 발송 시각, 재발송 대기시간 판단 기준
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    // 생성자: 같은 발송 시각을 기준으로 계산한 만료 시각을 포함한 인증 요청 생성
    public EmailVerification(
            String email,
            VerificationPurpose purpose,
            String codeHash,
            Instant expiresAt,
            Instant createdAt
    ) {
        this.email = email;
        this.purpose = purpose;
        this.codeHash = codeHash;
        this.expiresAt = expiresAt;
        this.createdAt = createdAt;
    }

    // 인증 성공 시 코드 확인 완료 시각과 회원가입 토큰 해시 기록
    public void markVerified(Instant verifiedAt, String signupTokenHash) {
        this.signupTokenHash = Objects.requireNonNull(signupTokenHash, "회원가입 토큰 해시는 필수입니다.");
        markVerified(verifiedAt);
    }

    // 회원가입 토큰 없이 코드 확인 완료 시각만 기록, 코드 만료 시각 유지
    public void markVerified(Instant verifiedAt) {
        this.verifiedAt = verifiedAt;
    }

    // 인증 코드 불일치 시 실패 횟수 증가
    public void increaseAttemptCount() {
        this.attemptCount++;
    }
}
