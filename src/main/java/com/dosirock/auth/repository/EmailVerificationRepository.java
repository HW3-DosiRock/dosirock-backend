package com.dosirock.auth.repository;

import com.dosirock.auth.domain.EmailVerification;
import com.dosirock.auth.domain.VerificationPurpose;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

// 이메일 인증 이력 저장과 조회를 담당하는 Repository
public interface EmailVerificationRepository extends JpaRepository<EmailVerification, Long> {

    // 이메일과 인증 목적에 해당하는 최신 인증 이력 1건 조회
    // 동시각 기록에서도 같은 행이 선택되도록 id를 보조 정렬 기준으로 사용
    Optional<EmailVerification> findTopByEmailAndPurposeOrderByCreatedAtDescIdDesc(
            String email,
            VerificationPurpose purpose
    );
}
