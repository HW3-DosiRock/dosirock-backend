package com.dosirock.auth.repository;

import com.dosirock.auth.domain.EmailVerification;
import com.dosirock.auth.domain.VerificationPurpose;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

// 이메일 인증 이력 저장과 조회를 담당하는 Repository
public interface EmailVerificationRepository extends JpaRepository<EmailVerification, Long> {

    // 최초 발송 전에도 같은 이메일의 회원가입 인증 요청을 한 번에 하나씩 처리하기 위한 락
    // pg_advisory_xact_lock: 트랜잭션이 끝나면 PostgreSQL이 자동으로 해제하는 락
    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(hashtextextended('signup-email-verification:' || :email, 0))",
            nativeQuery = true)
    int lockSignupEmail(String email);

    // 이메일과 인증 목적에 해당하는 최신 인증 이력 1건 조회
    // 동시각 기록에서도 같은 행이 선택되도록 id를 보조 정렬 기준으로 사용
    Optional<EmailVerification> findTopByEmailAndPurposeOrderByCreatedAtDescIdDesc(
            String email,
            VerificationPurpose purpose
    );

    // 재설정 발송과 확인에 사용할 최신 인증 이력 1건의 비관적 쓰기 락 조회
    // 호출 전 사용자 행 락 획득, 사용자 행 다음 인증 이력 순서로 락 적용
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<EmailVerification> findFirstByEmailAndPurposeOrderByCreatedAtDescIdDesc(
            String email,
            VerificationPurpose purpose
    );

    // 같은 이메일과 인증 목적에서 만료 시각이 지나지 않은 이력의 해시만 조회
    @Query("""
            SELECT verification.codeHash FROM EmailVerification verification
            WHERE verification.email = :email AND verification.purpose = :purpose
              AND verification.expiresAt > :requestedAt
            """)
    List<String> findUnexpiredCodeHashes(String email, VerificationPurpose purpose, Instant requestedAt);

    // 가입 완료 등 인증 목적을 달성한 이메일의 해당 목적 이력 전체 삭제
    void deleteByEmailAndPurpose(String email, VerificationPurpose purpose);

    // 회원 탈퇴 시 해당 이메일의 모든 목적 인증 이력 삭제
    void deleteByEmail(String email);

    // 인증 코드가 만료된 이력 중 목적별 유효기간이 모두 끝난 이력 삭제
    // 회원가입 토큰이 발급된 이력은 verifiedAt 기준의 추가 유효기간까지 확인
    @Modifying
    @Query("""
            DELETE FROM EmailVerification verification
            WHERE verification.expiresAt <= :now
              AND (
                  verification.purpose = com.dosirock.auth.domain.VerificationPurpose.PASSWORD_RESET
                  OR (
                      verification.purpose = com.dosirock.auth.domain.VerificationPurpose.SIGNUP
                      AND (
                          verification.verifiedAt IS NULL
                          OR verification.signupTokenHash IS NULL
                          OR verification.verifiedAt <= :signupTokenCutoff
                      )
                  )
              )
            """)
    void deleteExpiredVerifications(Instant now, Instant signupTokenCutoff);
}
