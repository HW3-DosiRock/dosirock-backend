package com.dosirock.auth.service;

import com.dosirock.auth.domain.EmailVerification;
import com.dosirock.auth.domain.TermsAgreement;
import com.dosirock.auth.domain.VerificationPurpose;
import com.dosirock.auth.dto.SignupRequest;
import com.dosirock.auth.repository.EmailVerificationRepository;
import com.dosirock.auth.repository.TermsAgreementRepository;
import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

// 실제 PostgreSQL에서 회원가입 검증과 계정, 동의 이력 저장 및 롤백 확인
@SpringBootTest
class SignupServiceTest {

    private static final Instant VERIFIED_AT = Instant.parse("2026-11-09T01:04:00Z");
    private static final Instant AGREED_AT = VERIFIED_AT.plusSeconds(120);
    private static final String CODE = "012345";
    private static final String PASSWORD = "Dosirock12!";
    private static final String VERSION = "1.0";

    @Autowired
    private SignupService signupService;
    @Autowired
    private EmailVerificationService emailVerificationService;
    @Autowired
    private EmailVerificationRepository emailVerificationRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Value("${email.verification.hmac-secret-base64}")
    private String hmacSecretBase64;

    @MockitoBean
    private Clock clock;
    @MockitoSpyBean
    private TermsAgreementRepository termsAgreementRepository;

    private String email;
    private String signupToken;

    // 확인 API에서 사용하는 서비스로 회원가입 토큰 발급, 코드 만료 이후의 가입 시각 준비
    @BeforeEach
    void 가입_요청_준비() throws GeneralSecurityException {
        email = "signup-" + UUID.randomUUID() + "@example.com";
        saveVerification(VerificationPurpose.SIGNUP, VERIFIED_AT.minusSeconds(250));
        saveVerification(VerificationPurpose.SIGNUP, VERIFIED_AT.minusSeconds(240));
        when(clock.instant()).thenReturn(VERIFIED_AT);
        signupToken = emailVerificationService.confirmCode(email, VerificationPurpose.SIGNUP, CODE);
        when(clock.instant()).thenReturn(AGREED_AT);
    }

    // 계정에 연결된 약관 동의 이력은 사용자 삭제 시 함께 정리
    @AfterEach
    void 테스트_데이터_정리() {
        jdbcTemplate.update("DELETE FROM email_verifications WHERE email = ?", email);
        jdbcTemplate.update("DELETE FROM users WHERE email = ?", email);
    }

    // 유효한 회원가입 토큰으로 계정과 동의 이력 저장, 해당 목적의 인증 이력 삭제 확인
    @Test
    @DisplayName("회원가입 성공 시 계정과 약관 동의 이력 저장 및 가입용 인증 이력 삭제")
    void 계정과_동의_이력_저장_및_가입용_인증_이력_삭제() throws GeneralSecurityException {
        saveVerification(VerificationPurpose.PASSWORD_RESET, VERIFIED_AT.minusSeconds(60));

        signupService.signup(validRequest(signupToken));

        jdbcTemplate.queryForObject("""
                SELECT u.email, u.password_hash, u.nickname, u.email_verified_at, t.age_confirmed,
                       t.service_terms_version, t.privacy_consent_version, t.agreed_at
                FROM users u JOIN terms_agreements t ON t.user_id = u.id
                WHERE u.email = ?
                """, (row, rowNum) -> {
            assertThat(row.getString("email")).isEqualTo(email);
            assertThat(row.getString("nickname")).isEqualTo("돌멩이1");
            assertThat(passwordEncoder.matches(PASSWORD, row.getString("password_hash"))).isTrue();
            assertThat(row.getTimestamp("email_verified_at").toInstant()).isEqualTo(VERIFIED_AT);
            assertThat(row.getBoolean("age_confirmed")).isTrue();
            assertThat(row.getString("service_terms_version")).isEqualTo(VERSION);
            assertThat(row.getString("privacy_consent_version")).isEqualTo(VERSION);
            assertThat(row.getTimestamp("agreed_at").toInstant()).isEqualTo(AGREED_AT);
            return rowNum;
        }, email);
        assertThat(jdbcTemplate.queryForList(
                "SELECT purpose FROM email_verifications WHERE email = ?", String.class, email
        )).containsExactly("PASSWORD_RESET");
    }

    // 코드 확인 시각에서 정확히 5분이 되는 순간부터 회원가입 토큰 거부 확인
    @Test
    @DisplayName("코드 확인 후 정확히 5분이 지난 회원가입 토큰 거부")
    void 회원가입_토큰_만료_경계에서_가입_거부() {
        when(clock.instant()).thenReturn(VERIFIED_AT.plusSeconds(300));

        assertInvalidToken(signupToken);
    }

    // 정상 형식의 다른 토큰과 최신 이력에서 대체된 기존 토큰의 가입 거부 확인
    @Test
    @DisplayName("회원가입 토큰 불일치 및 재발송으로 대체된 토큰 거부")
    void 불일치_및_재발송으로_대체된_토큰_거부() throws GeneralSecurityException {
        String differentToken = (signupToken.startsWith("A") ? "B" : "A") + signupToken.substring(1);
        assertInvalidToken(differentToken);

        saveVerification(VerificationPurpose.SIGNUP, AGREED_AT.minusSeconds(10));

        assertInvalidToken(signupToken);
    }

    // 사용한 회원가입 토큰으로 동일 이메일의 계정 중복 생성 방지 확인
    @Test
    @DisplayName("회원가입 완료 후 같은 이메일과 토큰으로 재요청 거부")
    void 사용한_회원가입_토큰으로_재요청_거부() {
        signupService.signup(validRequest(signupToken));

        BusinessException error = assertThrows(
                BusinessException.class, () -> signupService.signup(validRequest(signupToken))
        );
        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.AUTH_EMAIL_ALREADY_REGISTERED);
    }

    // 현재 버전과 일치하지 않는 약관 동의로 계정 생성 방지 확인
    @Test
    @DisplayName("현재 문서와 일치하지 않는 약관 동의 버전 거부")
    void 약관_동의_버전_불일치_거부() {
        SignupRequest request = new SignupRequest(email, PASSWORD, "돌멩이1", signupToken, true,
                true, VERSION, true, "0.9");

        BusinessException error = assertThrows(BusinessException.class, () -> signupService.signup(request));
        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.AUTH_AGREEMENT_VERSION_MISMATCH);
        assertThat(userRepository.existsByEmail(email)).isFalse();
    }

    // 동의 저장 실패 시 계정 생성 롤백과 유효한 회원가입 토큰의 재시도 확인
    @Test
    @DisplayName("동의 이력 저장 실패 시 계정 생성 롤백과 같은 회원가입 토큰으로 재시도")
    void 동의_저장_실패_롤백_및_같은_회원가입_토큰_재시도() {
        SignupRequest request = validRequest(signupToken);
        doThrow(new DataIntegrityViolationException("약관 동의 저장 실패"))
                .when(termsAgreementRepository).save(any(TermsAgreement.class));

        assertThrows(DataIntegrityViolationException.class, () -> signupService.signup(request));
        assertThat(userRepository.existsByEmail(email)).isFalse();

        reset(termsAgreementRepository);
        signupService.signup(request);
        assertThat(userRepository.existsByEmail(email)).isTrue();
    }

    // 이메일 정규화와 닉네임 앞뒤 공백 제거가 필요한 정상 가입 요청
    private SignupRequest validRequest(String token) {
        return new SignupRequest(" " + email.toUpperCase(Locale.ROOT) + " ", PASSWORD, " 돌멩이1 ", token,
                true, true, VERSION, true, VERSION);
    }

    // 인증 메일 발송 없이 실제 확인 서비스에서 사용할 코드 해시와 인증 이력 준비
    private void saveVerification(VerificationPurpose purpose, Instant sentAt) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(Base64.getDecoder().decode(hmacSecretBase64), "HmacSHA256"));
        String codeHash = HexFormat.of().formatHex(mac.doFinal(CODE.getBytes(StandardCharsets.UTF_8)));
        emailVerificationRepository.save(new EmailVerification(email, purpose, codeHash,
                sentAt.plusSeconds(300), sentAt));
    }

    // 인증 이력이 유효하지 않을 때 회원가입 거부와 계정 미생성 확인
    private void assertInvalidToken(String token) {
        BusinessException error = assertThrows(
                BusinessException.class, () -> signupService.signup(validRequest(token))
        );
        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.AUTH_SIGNUP_TOKEN_INVALID);
        assertThat(userRepository.existsByEmail(email)).isFalse();
    }
}
