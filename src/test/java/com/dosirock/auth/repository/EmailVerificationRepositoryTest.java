package com.dosirock.auth.repository;

import com.dosirock.auth.domain.EmailVerification;
import com.dosirock.auth.domain.VerificationPurpose;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

// EmailVerification 엔티티 저장과 최신 인증 이력 조회의 PostgreSQL 연동 검증
@SpringBootTest
@Transactional
class EmailVerificationRepositoryTest {

    @Autowired
    private EmailVerificationRepository emailVerificationRepository;

    // 동일 이메일과 인증 목적의 최신 발송 시각 우선 및 같은 시각의 ID 비교 확인
    @Test
    @DisplayName("이메일과 인증 목적별 최신 인증 이력 조회")
    void 이메일과_인증_목적별_최신_인증_이력_조회() {
        String email = "verification-" + UUID.randomUUID() + "@example.com";
        Instant sentAt = Instant.parse("2026-11-06T00:00:00Z");
        인증_이력_저장(email, VerificationPurpose.SIGNUP, sentAt);
        EmailVerification expected = 인증_이력_저장(email, VerificationPurpose.SIGNUP, sentAt);
        인증_이력_저장(email, VerificationPurpose.SIGNUP, sentAt.minusSeconds(60));
        인증_이력_저장(email, VerificationPurpose.PASSWORD_RESET, sentAt.plusSeconds(60));
        인증_이력_저장("other-" + email, VerificationPurpose.SIGNUP, sentAt.plusSeconds(60));

        EmailVerification found = emailVerificationRepository
                .findTopByEmailAndPurposeOrderByCreatedAtDescIdDesc(email, VerificationPurpose.SIGNUP)
                .orElseThrow();

        assertEquals(expected.getId(), found.getId());
    }

    // 조회 조건 검증용 이메일 인증 이력 저장
    private EmailVerification 인증_이력_저장(String email, VerificationPurpose purpose, Instant sentAt) {
        return emailVerificationRepository.saveAndFlush(
                new EmailVerification(
                        email,
                        purpose,
                        "test-code-hash",
                        sentAt.plusSeconds(300),
                        sentAt
                )
        );
    }
}
