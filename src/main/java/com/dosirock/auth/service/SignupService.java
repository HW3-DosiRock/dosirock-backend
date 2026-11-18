package com.dosirock.auth.service;

import com.dosirock.auth.domain.TermsAgreement;
import com.dosirock.auth.domain.VerificationPurpose;
import com.dosirock.auth.dto.SignupRequest;
import com.dosirock.auth.repository.EmailVerificationRepository;
import com.dosirock.auth.repository.TermsAgreementRepository;
import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;

// 이메일 인증을 완료한 사용자의 회원가입과 약관 동의 이력 저장
@Service
@RequiredArgsConstructor
public class SignupService {

    // 서비스 이용약관 버전: 1.0
    private static final String SERVICE_TERMS_VERSION = "1.0";
    // 개인정보 수집 및 이용 동의 문서 버전: 1.0
    private static final String PRIVACY_CONSENT_VERSION = "1.0";

    // 이메일 중복 확인과 가입 계정 저장
    private final UserRepository userRepository;
    // 약관 동의 이력 저장
    private final TermsAgreementRepository termsAgreementRepository;
    // 회원가입 이메일 락과 가입 완료 후 인증 이력 삭제
    private final EmailVerificationRepository emailVerificationRepository;

    // EmailVerificationService의 회원가입 토큰 해시 비교, 만료 검증과 인증 완료 시각 조회 로직 재사용
    private final EmailVerificationService emailVerificationService;

    // 비밀번호 원문을 저장용 BCrypt 해시로 변환
    private final PasswordEncoder passwordEncoder;
    // 회원가입 토큰 만료 판정과 약관 동의 시각 기록용 Clock
    private final Clock clock;

    // 계정 생성, 약관 동의 이력 저장, 가입용 인증 이력 삭제의 단일 트랜잭션 처리
    // 처리 실패 시 저장과 삭제를 함께 롤백해 유효기간 내 같은 회원가입 토큰으로 재시도 가능
    @Transactional
    public void signup(SignupRequest request) {
        // 현재 문서 버전과 다른 약관 동의 거부
        if (!SERVICE_TERMS_VERSION.equals(request.serviceTermsVersion())
                || !PRIVACY_CONSENT_VERSION.equals(request.privacyConsentVersion())) {
            throw new BusinessException(ErrorCode.AUTH_AGREEMENT_VERSION_MISMATCH);
        }

        String email = request.email();

        // 발송, 확인과 동시에 처리되지 않도록 같은 이메일 락 사용
        emailVerificationRepository.lockSignupEmail(email);
        // 이미 가입된 이메일의 중복 가입 거부
        if (userRepository.existsByEmail(email)) {
            throw new BusinessException(ErrorCode.AUTH_EMAIL_ALREADY_REGISTERED);
        }

        // 락 획득 후의 시각을 토큰 만료 판정과 동의 기록에 함께 사용
        Instant now = clock.instant();
        // 회원가입 토큰 검증과 실제 이메일 인증 완료 시각 조회
        Instant verifiedAt = emailVerificationService
                .requireValidSignupToken(
                        email,
                        request.signupToken(),
                        now
        );
        // 비밀번호 원문 대신 BCrypt 해시로 변환
        String passwordHash = passwordEncoder.encode(request.password());

        // 실제 이메일 인증 완료 시각을 포함한 계정 저장
        User user = userRepository.save(
                new User(
                        email,
                        passwordHash,
                        request.nickname(),
                        verifiedAt
                )
        );
        // 가입 계정의 연령 확인 결과, 동의 문서 버전과 동의 시각 저장
        termsAgreementRepository.save(
                new TermsAgreement(
                        user,
                        request.ageConfirmed(),
                        request.serviceTermsVersion(),
                        request.privacyConsentVersion(),
                        now
                )
        );
        // 가입 성공 시 해당 이메일의 SIGNUP 이력 전체 삭제
        emailVerificationRepository.deleteByEmailAndPurpose(email, VerificationPurpose.SIGNUP);
    }
}
