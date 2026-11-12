package com.dosirock.auth.service;

import com.dosirock.auth.domain.EmailVerification;
import com.dosirock.auth.domain.RefreshToken;
import com.dosirock.auth.domain.VerificationPurpose;
import com.dosirock.auth.dto.LoginRequest;
import com.dosirock.auth.dto.PasswordResetRequest;
import com.dosirock.auth.dto.TokenResponse;
import com.dosirock.auth.repository.EmailVerificationRepository;
import com.dosirock.auth.repository.RefreshTokenRepository;
import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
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
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

// 실제 PostgreSQL에서 비밀번호 변경, 실패 횟수 저장과 이력 및 세션 삭제의 트랜잭션 검증
@SpringBootTest
class PasswordResetServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-12T00:00:00Z");
    private static final String CURRENT_PASSWORD = "Current123!";
    private static final String NEW_PASSWORD = "Changed123!";
    private static final String CODE = "012345";
    private static final String WRONG_CODE = "999999";

    @Autowired
    private PasswordResetService passwordResetService;
    @Autowired
    private EmailVerificationService emailVerificationService;
    @Autowired
    private AuthService authService;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private EmailVerificationRepository verificationRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Value("${email.verification.hmac-secret-base64}")
    private String hmacSecretBase64;

    // 삭제 직후 오류를 발생시키기 전에 실제 DB 변경을 반영할 JPA 객체
    @PersistenceContext
    private EntityManager entityManager;

    @MockitoBean
    private Clock clock;
    @MockitoSpyBean
    private RefreshTokenRepository refreshTokenRepository;

    private String email;
    private User user;
    private String originalPasswordHash;
    private TokenResponse originalTokens;
    private RefreshToken originalSession;

    // BCrypt 계정, 로그인 세션과 목적별 인증 이력 준비, 각 저장 작업의 실제 커밋
    @BeforeEach
    void 계정과_인증_이력_및_세션_준비() throws GeneralSecurityException {
        email = "password-reset-" + UUID.randomUUID() + "@example.com";
        when(clock.instant()).thenReturn(NOW);
        originalPasswordHash = passwordEncoder.encode(CURRENT_PASSWORD);
        user = userRepository.saveAndFlush(new User(email, originalPasswordHash, "돌멩이1", NOW.minusSeconds(600)));
        originalTokens = authService.login(new LoginRequest(email, CURRENT_PASSWORD));
        originalSession = refreshTokenRepository.findByUserId(user.getId()).orElseThrow();

        인증_이력_저장(VerificationPurpose.PASSWORD_RESET, "654321", NOW.minusSeconds(600), false);
        인증_이력_저장(VerificationPurpose.PASSWORD_RESET, CODE, NOW.minusSeconds(240), true);
        인증_이력_저장(VerificationPurpose.SIGNUP, "987654", NOW.minusSeconds(10), false);
    }

    // 서비스 트랜잭션 검증 후 테스트 이메일의 인증 이력과 계정 및 세션 정리
    @AfterEach
    void 테스트_기록_정리() {
        jdbcTemplate.update("DELETE FROM email_verifications WHERE email = ?", email);
        jdbcTemplate.update("DELETE FROM users WHERE email = ?", email);
    }

    // 변경한 해시, 목적별 이력 삭제와 세션 종료, 이전 비밀번호 거부 및 새 비밀번호 로그인 확인
    @Test
    @DisplayName("비밀번호 변경과 재설정 이력 삭제 및 로그인 세션 종료")
    void 비밀번호_변경과_재설정_이력_삭제_및_로그인_세션_종료() {
        passwordResetService.resetPassword(요청(CODE, NEW_PASSWORD));

        String savedHash = 저장된_비밀번호_해시();
        assertThat(savedHash).isNotEqualTo(originalPasswordHash).isNotEqualTo(NEW_PASSWORD);
        assertThat(passwordEncoder.matches(NEW_PASSWORD, savedHash)).isTrue();
        assertThat(passwordEncoder.matches(CURRENT_PASSWORD, savedHash)).isFalse();
        assertThat(인증_이력_수(VerificationPurpose.PASSWORD_RESET)).isZero();
        assertThat(인증_이력_수(VerificationPurpose.SIGNUP)).isEqualTo(1);
        assertThat(refreshTokenRepository.findByUserId(user.getId())).isEmpty();
        assertThat(refreshTokenRepository.existsByUserIdAndSessionIdAndExpiresAtAfter(
                user.getId(), originalSession.getSessionId(), NOW
        )).isFalse();
        오류_확인(ErrorCode.AUTH_REFRESH_TOKEN_INVALID,
                () -> authService.refresh(originalTokens.refreshToken()));
        오류_확인(ErrorCode.AUTH_VERIFICATION_NOT_FOUND,
                () -> passwordResetService.resetPassword(요청(CODE, NEW_PASSWORD)));
        오류_확인(ErrorCode.AUTH_LOGIN_FAILED,
                () -> authService.login(new LoginRequest(email, CURRENT_PASSWORD)));
        assertThat(authService.login(new LoginRequest(email, NEW_PASSWORD)).accessToken()).isNotBlank();

        User saved = userRepository.findById(user.getId()).orElseThrow();
        assertThat(saved.getEmail()).isEqualTo(email);
        assertThat(saved.getNickname()).isEqualTo(user.getNickname());
        assertThat(saved.getEmailVerifiedAt()).isEqualTo(user.getEmailVerifiedAt());
    }

    // PostgreSQL 시각 정밀도에 맞춘 최초 만료 시각 1마이크로초 전 변경 허용 확인
    @Test
    @DisplayName("최초 코드 만료 시각 직전의 비밀번호 변경 허용")
    void 최초_코드_만료_시각_직전의_비밀번호_변경_허용() {
        when(clock.instant()).thenReturn(NOW.plusSeconds(60).minusNanos(1_000));

        passwordResetService.resetPassword(요청(CODE, NEW_PASSWORD));

        assertThat(passwordEncoder.matches(NEW_PASSWORD, 저장된_비밀번호_해시())).isTrue();
    }

    // 확인을 완료했어도 최초 코드 만료 시각과 같은 순간부터 변경 거부 확인
    @Test
    @DisplayName("확인 완료 후에도 최초 코드 만료 시각부터 변경 거부")
    void 확인_완료_후에도_최초_코드_만료_시각부터_변경_거부() {
        when(clock.instant()).thenReturn(NOW.plusSeconds(60));

        오류_확인(ErrorCode.AUTH_VERIFICATION_EXPIRED,
                () -> passwordResetService.resetPassword(요청(CODE, NEW_PASSWORD)));

        비밀번호와_세션_유지_확인();
        assertThat(인증_이력_수(VerificationPurpose.PASSWORD_RESET)).isEqualTo(2);
    }

    // 올바른 코드라도 확인 API를 거치지 않은 인증 이력의 변경 거부 확인
    @Test
    @DisplayName("확인을 완료하지 않은 코드의 비밀번호 변경 거부")
    void 확인을_완료하지_않은_코드의_비밀번호_변경_거부() {
        jdbcTemplate.update("UPDATE email_verifications SET verified_at = NULL WHERE id = ?", 최신_이력().getId());

        오류_확인(ErrorCode.AUTH_VERIFICATION_NOT_CONFIRMED,
                () -> passwordResetService.resetPassword(요청(CODE, NEW_PASSWORD)));

        비밀번호와_세션_유지_확인();
        assertThat(최신_이력().getAttemptCount()).isZero();
    }

    // 미가입 이메일과 발송 이력이 없는 가입 계정에 동일한 발송 내역 오류 적용 확인
    @Test
    @DisplayName("미가입 이메일과 재설정 이력이 없는 계정의 변경 거부")
    void 미가입_이메일과_재설정_이력이_없는_계정의_변경_거부() {
        PasswordResetRequest missing = new PasswordResetRequest("missing-" + email, CODE, NEW_PASSWORD);
        오류_확인(ErrorCode.AUTH_VERIFICATION_NOT_FOUND,
                () -> passwordResetService.resetPassword(missing));
        jdbcTemplate.update(
                "DELETE FROM email_verifications WHERE email = ? AND purpose = 'PASSWORD_RESET'", email
        );

        오류_확인(ErrorCode.AUTH_VERIFICATION_NOT_FOUND,
                () -> passwordResetService.resetPassword(요청(CODE, NEW_PASSWORD)));

        비밀번호와_세션_유지_확인();
    }

    // SIGNUP 이력의 코드가 일치해도 PASSWORD_RESET 인증으로 인정하지 않는지 확인
    @Test
    @DisplayName("회원가입 인증 코드의 비밀번호 재설정 사용 거부")
    void 회원가입_인증_코드의_비밀번호_재설정_사용_거부() {
        jdbcTemplate.update(
                "DELETE FROM email_verifications WHERE email = ? AND purpose = 'PASSWORD_RESET'", email
        );

        오류_확인(ErrorCode.AUTH_VERIFICATION_NOT_FOUND,
                () -> passwordResetService.resetPassword(요청("987654", NEW_PASSWORD)));

        비밀번호와_세션_유지_확인();
        assertThat(인증_이력_수(VerificationPurpose.SIGNUP)).isEqualTo(1);
    }

    // 재발송 후 이전 완료 이력의 사용 거부와 최신 코드 확인 후 변경 성공 검증
    @Test
    @DisplayName("재발송으로 대체된 코드 거부와 최신 코드의 확인 필요")
    void 재발송으로_대체된_코드_거부와_최신_코드의_확인_필요() throws GeneralSecurityException {
        인증_이력_저장(VerificationPurpose.PASSWORD_RESET, "654321", NOW.minusSeconds(1), false);

        오류_확인(ErrorCode.AUTH_VERIFICATION_CODE_MISMATCH,
                () -> passwordResetService.resetPassword(요청(CODE, NEW_PASSWORD)));
        오류_확인(ErrorCode.AUTH_VERIFICATION_NOT_CONFIRMED,
                () -> passwordResetService.resetPassword(요청("654321", NEW_PASSWORD)));
        비밀번호와_세션_유지_확인();

        emailVerificationService.confirmCode(email, VerificationPurpose.PASSWORD_RESET, "654321");
        passwordResetService.resetPassword(요청("654321", NEW_PASSWORD));
        assertThat(passwordEncoder.matches(NEW_PASSWORD, 저장된_비밀번호_해시())).isTrue();
    }

    // 바깥 서비스 경계를 통과한 코드 불일치 예외에도 실패 횟수 커밋과 다른 정보 유지 확인
    @Test
    @DisplayName("코드 불일치 시 실패 횟수만 저장")
    void 코드_불일치_시_실패_횟수만_저장() {
        Instant verifiedAt = 최신_이력().getVerifiedAt();

        오류_확인(ErrorCode.AUTH_VERIFICATION_CODE_MISMATCH,
                () -> passwordResetService.resetPassword(요청(WRONG_CODE, NEW_PASSWORD)));

        assertThat(최신_이력().getAttemptCount()).isEqualTo(1);
        assertThat(최신_이력().getVerifiedAt()).isEqualTo(verifiedAt);
        assertThat(인증_이력_수(VerificationPurpose.PASSWORD_RESET)).isEqualTo(2);
        비밀번호와_세션_유지_확인();
    }

    // 코드 확인 단계의 세 번과 변경 단계의 두 번을 합산해 다섯 번째 불일치 직후 차단 확인
    @Test
    @DisplayName("확인과 변경 단계의 불일치 합산 및 다섯 번째 차단")
    void 확인과_변경_단계의_불일치_합산_및_다섯_번째_차단() {
        jdbcTemplate.update("UPDATE email_verifications SET verified_at = NULL WHERE id = ?", 최신_이력().getId());
        for (int attempts = 0; attempts < 3; attempts++) {
            오류_확인(ErrorCode.AUTH_VERIFICATION_CODE_MISMATCH,
                    () -> emailVerificationService.confirmCode(email, VerificationPurpose.PASSWORD_RESET, WRONG_CODE));
        }
        emailVerificationService.confirmCode(email, VerificationPurpose.PASSWORD_RESET, CODE);

        for (int attempts = 4; attempts <= 5; attempts++) {
            오류_확인(ErrorCode.AUTH_VERIFICATION_CODE_MISMATCH,
                    () -> passwordResetService.resetPassword(요청(WRONG_CODE, NEW_PASSWORD)));
            assertThat(최신_이력().getAttemptCount()).isEqualTo(attempts);
        }
        오류_확인(ErrorCode.AUTH_VERIFICATION_ATTEMPT_LIMIT_REACHED,
                () -> passwordResetService.resetPassword(요청(CODE, NEW_PASSWORD)));
        비밀번호와_세션_유지_확인();
    }

    // 현재 비밀번호 거부 후 인증 이력과 세션 유지 및 다른 비밀번호로 재시도 성공 확인
    @Test
    @DisplayName("현재 비밀번호 재사용 거부와 다른 비밀번호로 재시도")
    void 현재_비밀번호_재사용_거부와_다른_비밀번호로_재시도() {
        오류_확인(ErrorCode.AUTH_PASSWORD_SAME_AS_CURRENT,
                () -> passwordResetService.resetPassword(요청(CODE, CURRENT_PASSWORD)));

        비밀번호와_세션_유지_확인();
        assertThat(인증_이력_수(VerificationPurpose.PASSWORD_RESET)).isEqualTo(2);
        passwordResetService.resetPassword(요청(CODE, NEW_PASSWORD));
        assertThat(passwordEncoder.matches(NEW_PASSWORD, 저장된_비밀번호_해시())).isTrue();
    }

    // 독립된 두 서비스 트랜잭션이 같은 코드로 요청해 한 건만 변경되는지 확인
    @Test
    @DisplayName("동시 비밀번호 재설정 요청 중 한 건만 성공")
    void 동시_비밀번호_재설정_요청_중_한_건만_성공() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        try {
            Future<ErrorCode> first = executor.submit(() -> 동시_변경_요청(ready));
            Future<ErrorCode> second = executor.submit(() -> 동시_변경_요청(ready));

            assertThat(new ErrorCode[]{first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)})
                    .containsExactlyInAnyOrder(null, ErrorCode.AUTH_VERIFICATION_NOT_FOUND);
            assertThat(passwordEncoder.matches(NEW_PASSWORD, 저장된_비밀번호_해시())).isTrue();
            assertThat(인증_이력_수(VerificationPurpose.PASSWORD_RESET)).isZero();
            assertThat(refreshTokenRepository.findByUserId(user.getId())).isEmpty();
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    // 실제 비밀번호 UPDATE와 이력 및 세션 DELETE 후 오류를 발생시켜 전체 롤백과 재시도 확인
    @Test
    @DisplayName("변경과 삭제 실패 시 전체 롤백 및 같은 코드로 재시도")
    void 변경과_삭제_실패_시_전체_롤백_및_같은_코드로_재시도() {
        AtomicBoolean writesApplied = new AtomicBoolean();
        doAnswer(invocation -> {
            // JPA 변경과 삭제를 DB에 반영한 뒤 같은 트랜잭션에서 세션도 직접 삭제
            entityManager.flush();
            jdbcTemplate.update("DELETE FROM refresh_tokens WHERE user_id = ?", user.getId());
            writesApplied.set(passwordEncoder.matches(NEW_PASSWORD, 저장된_비밀번호_해시())
                    && 인증_이력_수(VerificationPurpose.PASSWORD_RESET) == 0
                    && jdbcTemplate.queryForObject(
                            "SELECT COUNT(*) FROM refresh_tokens WHERE user_id = ?", Integer.class, user.getId()
                    ) == 0);
            throw new DataIntegrityViolationException("test session deletion failure");
        }).when(refreshTokenRepository).deleteByUserId(user.getId());

        assertThrows(DataIntegrityViolationException.class,
                () -> passwordResetService.resetPassword(요청(CODE, NEW_PASSWORD)));

        assertThat(writesApplied).isTrue();
        비밀번호와_세션_유지_확인();
        assertThat(인증_이력_수(VerificationPurpose.PASSWORD_RESET)).isEqualTo(2);
        assertThat(최신_이력().getVerifiedAt()).isNotNull();
        reset(refreshTokenRepository);

        passwordResetService.resetPassword(요청(CODE, NEW_PASSWORD));
        assertThat(passwordEncoder.matches(NEW_PASSWORD, 저장된_비밀번호_해시())).isTrue();
        assertThat(인증_이력_수(VerificationPurpose.PASSWORD_RESET)).isZero();
    }

    // 로그인 세션이 이미 없는 가입 계정도 이메일 인증을 통해 변경 가능한지 확인
    @Test
    @DisplayName("로그인 세션이 없는 계정의 비밀번호 재설정 성공")
    void 로그인_세션이_없는_계정의_비밀번호_재설정_성공() {
        jdbcTemplate.update("DELETE FROM refresh_tokens WHERE user_id = ?", user.getId());

        passwordResetService.resetPassword(요청(CODE, NEW_PASSWORD));

        assertThat(passwordEncoder.matches(NEW_PASSWORD, 저장된_비밀번호_해시())).isTrue();
        assertThat(refreshTokenRepository.findByUserId(user.getId())).isEmpty();
    }

    // 두 요청의 시작 시점 동기화와 각 서비스 호출 결과의 오류 코드 반환
    private ErrorCode 동시_변경_요청(CountDownLatch ready) throws InterruptedException {
        ready.countDown();
        if (!ready.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("동시 재설정 테스트 준비 시간 초과");
        }
        try {
            passwordResetService.resetPassword(요청(CODE, NEW_PASSWORD));
            return null;
        } catch (BusinessException exception) {
            return exception.getErrorCode();
        }
    }

    // 목적별 코드 해시와 확인 상태를 포함한 인증 이력 저장
    private void 인증_이력_저장(
            VerificationPurpose purpose, String code, Instant sentAt, boolean verified
    ) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(Base64.getDecoder().decode(hmacSecretBase64), "HmacSHA256"));
        String hash = HexFormat.of().formatHex(mac.doFinal(code.getBytes(StandardCharsets.UTF_8)));
        EmailVerification verification = new EmailVerification(email, purpose, hash, sentAt.plusSeconds(300), sentAt);
        if (verified) {
            verification.markVerified(NOW.minusSeconds(30));
        }
        verificationRepository.saveAndFlush(verification);
    }

    // 현재 테스트 이메일로 비밀번호 변경 요청 생성
    private PasswordResetRequest 요청(String code, String newPassword) {
        return new PasswordResetRequest(email, code, newPassword);
    }

    // DB에 실제 저장된 비밀번호 해시 조회
    private String 저장된_비밀번호_해시() {
        return jdbcTemplate.queryForObject("SELECT password_hash FROM users WHERE id = ?", String.class, user.getId());
    }

    // 현재 테스트 이메일과 목적별 인증 이력의 실제 DB 행 수 조회
    private int 인증_이력_수(VerificationPurpose purpose) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM email_verifications WHERE email = ? AND purpose = ?",
                Integer.class, email, purpose.name()
        );
    }

    // 현재 테스트 이메일의 최신 비밀번호 재설정 인증 이력 조회
    private EmailVerification 최신_이력() {
        return verificationRepository.findTopByEmailAndPurposeOrderByCreatedAtDescIdDesc(
                email, VerificationPurpose.PASSWORD_RESET
        ).orElseThrow();
    }

    // 인증 실패 시 기존 비밀번호와 로그인 세션의 모든 값 유지 확인
    private void 비밀번호와_세션_유지_확인() {
        assertThat(저장된_비밀번호_해시()).isEqualTo(originalPasswordHash);
        RefreshToken session = refreshTokenRepository.findByUserId(user.getId()).orElseThrow();
        assertThat(session.getId()).isEqualTo(originalSession.getId());
        assertThat(session.getTokenHash()).isEqualTo(originalSession.getTokenHash());
        assertThat(session.getSessionId()).isEqualTo(originalSession.getSessionId());
        assertThat(session.getExpiresAt()).isEqualTo(originalSession.getExpiresAt());
    }

    // 서비스에서 반환하는 업무 오류 코드 확인
    private void 오류_확인(ErrorCode expected, Runnable action) {
        assertThat(assertThrows(BusinessException.class, action::run).getErrorCode()).isEqualTo(expected);
    }
}
