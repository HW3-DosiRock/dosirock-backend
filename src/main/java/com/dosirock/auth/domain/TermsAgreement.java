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

// 회원가입 시 확인한 연령과 동의한 문서 버전을 저장하는 엔티티
@Entity
@Table(name = "terms_agreements")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TermsAgreement {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 가입 계정당 동의 이력 1건 연결
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    private User user;

    // 만 14세 이상 확인 여부
    @Column(name = "age_confirmed", nullable = false)
    private boolean ageConfirmed;

    // 동의한 서비스 이용약관 버전
    @Column(name = "service_terms_version", nullable = false, length = 32)
    private String serviceTermsVersion;

    // 동의한 개인정보 수집 및 이용 동의 문서 버전
    @Column(name = "privacy_consent_version", nullable = false, length = 32)
    private String privacyConsentVersion;

    // 서버에서 동의를 기록한 시각
    @Column(name = "agreed_at", nullable = false)
    private Instant agreedAt;

    // 생성자: 가입 계정의 필수 확인과 약관 동의 이력 생성
    public TermsAgreement(
            User user,
            boolean ageConfirmed,
            String serviceTermsVersion,
            String privacyConsentVersion,
            Instant agreedAt
    ) {
        this.user = user;
        this.ageConfirmed = ageConfirmed;
        this.serviceTermsVersion = serviceTermsVersion;
        this.privacyConsentVersion = privacyConsentVersion;
        this.agreedAt = agreedAt;
    }
}
