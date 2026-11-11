package com.dosirock.auth.repository;

import com.dosirock.auth.domain.TermsAgreement;
import org.springframework.data.jpa.repository.JpaRepository;

// 가입 계정의 약관 동의 이력을 관리하는 Repository
public interface TermsAgreementRepository extends JpaRepository<TermsAgreement, Long> {
}
