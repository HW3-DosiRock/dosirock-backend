package com.dosirock.auth.service;

import com.dosirock.auth.domain.EmailVerification;
import com.dosirock.auth.domain.VerificationPurpose;
import com.dosirock.auth.repository.EmailVerificationRepository;
import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// 이메일 인증 서비스의 실제 PostgreSQL 저장과 메일 메시지 구성 검증
@SpringBootTest(properties = "spring.mail.username=sender@example.com")
class EmailVerificationServiceTest {

    private static final Instant SENT_AT = Instant.parse("2026-11-06T01:00:00Z");
    private static final Pattern VERIFICATION_CODE = Pattern.compile("인증번호: ([0-9]{6})");

    @MockitoSpyBean
    private EmailVerificationService service;
    @Autowired
    private EmailVerificationRepository repository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Value("${email.verification.hmac-secret-base64}")
    private String hmacSecretBase64;

    // 실제 SMTP 통신을 대신하는 메일 발송기와 시간 경계 검증용 시계
    @MockitoBean
    private JavaMailSender mailSender;
    @MockitoBean
    private Clock clock;

    private String email;

    // 테스트마다 독립된 이메일과 최초 발송 시각 준비
    @BeforeEach
    void 발송_환경_준비() {
        email = "verification-" + UUID.randomUUID() + "@example.com";
        when(clock.instant()).thenReturn(SENT_AT);
        when(mailSender.createMimeMessage())
                .thenAnswer(invocation -> new MimeMessage(Session.getInstance(new Properties())));
        doAnswer(invocation -> {
            MimeMessage message = invocation.getArgument(0);
            message.saveChanges();
            return null;
        }).when(mailSender).send(any(MimeMessage.class));
    }

    // 실제 트랜잭션 커밋 검증 후 해당 테스트의 이메일 데이터 정리
    @AfterEach
    void 테스트_기록_정리() {
        jdbcTemplate.update("DELETE FROM email_verifications WHERE email = ?", email);
        jdbcTemplate.update("DELETE FROM users WHERE email = ?", email);
    }

    // 정규화한 주소로 메일 발송, 코드 해시와 SMTP 접수 시각 저장 확인
    @Test
    @DisplayName("회원가입 인증 메일 발송과 해시 저장")
    void 회원가입_인증_메일_발송과_해시_저장() throws Exception {
        when(clock.instant()).thenReturn(SENT_AT.minusSeconds(5));
        doAnswer(invocation -> {
            MimeMessage message = invocation.getArgument(0);
            message.saveChanges();
            // 발송에 5초가 걸린 뒤 SMTP 서버가 메일을 접수한 상황 재현
            when(clock.instant()).thenReturn(SENT_AT);
            return null;
        }).when(mailSender).send(any(MimeMessage.class));

        service.sendVerificationCode(" " + email.toUpperCase(Locale.ROOT) + " ", VerificationPurpose.SIGNUP);

        MimeMessage message = 발송_메일(1);
        String code = 인증_코드(message);
        assertThat(message.getAllRecipients()).hasSize(1);
        assertThat(message.getAllRecipients()[0].toString()).isEqualTo(email);
        InternetAddress from = (InternetAddress) message.getFrom()[0];
        assertThat(from.getAddress()).isEqualTo("sender@example.com");
        assertThat(from.getPersonal()).isEqualTo("도시의돌멩이");
        assertThat(message.getSubject()).isEqualTo("[도시의 돌멩이] 이메일 인증");
        assertThat(메일_파트(message, "text/html").getContent().toString())
                .contains(code, "cid:logo", "#E6D9C7");
        assertThat(메일_파트(message, "image/png").getHeader("Content-ID")).contains("<logo>");

        EmailVerification verification = 최신_이력();
        assertThat(verification.getCodeHash()).matches("[0-9a-f]{64}").isNotEqualTo(code);
        assertThat(verification.getCreatedAt()).isEqualTo(SENT_AT);
        assertThat(verification.getExpiresAt()).isEqualTo(SENT_AT.plusSeconds(300));
        assertThat(service.isVerified(email)).isFalse();
    }

    // 올바른 코드의 회원가입 토큰 발급과 해시 저장, 같은 코드의 재사용 거부 확인
    @Test
    @DisplayName("회원가입 토큰 발급과 인증 코드 재사용 거부")
    void 가입_토큰_발급과_인증_코드_재사용_거부() throws Exception {
        service.sendVerificationCode(email, VerificationPurpose.SIGNUP);
        String code = 인증_코드(발송_메일(1));
        Instant verifiedAt = SENT_AT.plusSeconds(299);
        when(clock.instant()).thenReturn(verifiedAt);

        String signupToken = service.confirmCode(email, VerificationPurpose.SIGNUP, code);

        EmailVerification verification = 최신_이력();
        assertThat(verification.getVerifiedAt()).isEqualTo(verifiedAt);
        assertThat(Base64.getUrlDecoder().decode(signupToken)).hasSize(32);

        // 반환된 회원가입 토큰 원문으로 계산한 HMAC과 DB에 저장된 해시 비교
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(Base64.getDecoder().decode(hmacSecretBase64), "HmacSHA256"));
        String expectedHash = HexFormat.of().formatHex(mac.doFinal(signupToken.getBytes(StandardCharsets.UTF_8)));
        assertThat(verification.getSignupTokenHash()).isEqualTo(expectedHash).isNotEqualTo(signupToken);
        assertThat(service.isVerified(email)).isTrue();
        오류_확인(ErrorCode.AUTH_VERIFICATION_ALREADY_USED,
                () -> service.confirmCode(email, VerificationPurpose.SIGNUP, code));
        assertThat(최신_이력().getSignupTokenHash()).isEqualTo(expectedHash);
    }

    // 정확히 5분이 되는 시점의 인증 코드 만료 검증
    @Test
    @DisplayName("발송 후 정확히 5분에 인증 코드 만료")
    void 발송_후_정확히_5분에_인증_코드_만료() throws Exception {
        service.sendVerificationCode(email, VerificationPurpose.SIGNUP);
        String code = 인증_코드(발송_메일(1));
        when(clock.instant()).thenReturn(SENT_AT.plusSeconds(300));

        오류_확인(ErrorCode.AUTH_VERIFICATION_EXPIRED, () -> service.confirmCode(email, VerificationPurpose.SIGNUP, code));
        assertThat(service.isVerified(email)).isFalse();
    }

    // 60초 직전 요청 거부, 60초부터 재발송 허용과 이전 코드 무효화 검증
    @Test
    @DisplayName("60초 재발송 경계와 이전 인증 코드 무효화")
    void 재발송_경계와_이전_코드_무효화() throws Exception {
        service.sendVerificationCode(email, VerificationPurpose.SIGNUP);
        String previousCode = 인증_코드(발송_메일(1));
        when(clock.instant()).thenReturn(SENT_AT.plusSeconds(59));
        오류_확인(ErrorCode.AUTH_VERIFICATION_RESEND_TOO_SOON,
                () -> service.sendVerificationCode(email, VerificationPurpose.SIGNUP));

        when(clock.instant()).thenReturn(SENT_AT.plusSeconds(60));
        service.sendVerificationCode(email, VerificationPurpose.SIGNUP);
        String latestCode = 인증_코드(발송_메일(2));
        assertThat(latestCode).isNotEqualTo(previousCode);
        assertThat(이력_수()).isEqualTo(2);
        오류_확인(ErrorCode.AUTH_VERIFICATION_CODE_MISMATCH,
                () -> service.confirmCode(email, VerificationPurpose.SIGNUP, previousCode));
        service.confirmCode(email, VerificationPurpose.SIGNUP, latestCode);
        assertThat(service.isVerified(email)).isTrue();
    }

    // 세 번째 발송에서 첫 번째 코드가 다시 생성된 경우 재생성과 이전 코드 거부 검증
    @Test
    @DisplayName("유효기간이 남은 첫 인증 코드의 재발급 방지")
    void 유효기간이_남은_첫_인증_코드의_재발급_방지() throws Exception {
        String firstCode = "100001";
        String secondCode = "100002";
        String latestCode = "100003";
        EmailVerificationService target = AopTestUtils.getUltimateTargetObject(service);
        doReturn(firstCode, secondCode, firstCode, latestCode).when(target).generateCode();

        service.sendVerificationCode(email, VerificationPurpose.SIGNUP);
        when(clock.instant()).thenReturn(SENT_AT.plusSeconds(60));
        service.sendVerificationCode(email, VerificationPurpose.SIGNUP);
        when(clock.instant()).thenReturn(SENT_AT.plusSeconds(120));
        service.sendVerificationCode(email, VerificationPurpose.SIGNUP);

        assertThat(인증_코드(발송_메일(3))).isEqualTo(latestCode);
        오류_확인(ErrorCode.AUTH_VERIFICATION_CODE_MISMATCH,
                () -> service.confirmCode(email, VerificationPurpose.SIGNUP, firstCode));
        service.confirmCode(email, VerificationPurpose.SIGNUP, latestCode);
        assertThat(service.isVerified(email)).isTrue();
    }

    // 다섯 번의 불일치 기록 커밋과 이후 올바른 코드의 거부 검증
    @Test
    @DisplayName("다섯 번째 코드 불일치 직후 차단")
    void 다섯_번째_코드_불일치_직후_차단() throws Exception {
        service.sendVerificationCode(email, VerificationPurpose.SIGNUP);
        String correctCode = 인증_코드(발송_메일(1));
        String wrongCode = "000000".equals(correctCode) ? "000001" : "000000";

        for (int attempts = 1; attempts <= 5; attempts++) {
            오류_확인(ErrorCode.AUTH_VERIFICATION_CODE_MISMATCH,
                    () -> service.confirmCode(email, VerificationPurpose.SIGNUP, wrongCode));
            assertThat(최신_이력().getAttemptCount()).isEqualTo(attempts);
        }

        오류_확인(ErrorCode.AUTH_VERIFICATION_ATTEMPT_LIMIT_REACHED,
                () -> service.confirmCode(email, VerificationPurpose.SIGNUP, correctCode));
        assertThat(service.isVerified(email)).isFalse();
        assertThat(최신_이력().getSignupTokenHash()).isNull();
    }

    // 발송 기록이 없는 주소의 코드 확인 거부 검증
    @Test
    @DisplayName("발송 내역이 없는 인증 요청 거부")
    void 발송_내역이_없는_인증_요청_거부() {
        오류_확인(ErrorCode.AUTH_VERIFICATION_NOT_FOUND,
                () -> service.confirmCode(email, VerificationPurpose.SIGNUP, "123456"));
        assertThat(service.isVerified(email)).isFalse();
    }

    // 이미 가입한 이메일에 대한 코드 발송 거부 검증
    @Test
    @DisplayName("이미 가입한 이메일의 인증 코드 발송 거부")
    void 이미_가입한_이메일의_발송_거부() {
        userRepository.saveAndFlush(new User(
                email,
                "test-password-hash",
                "테스트사용자",
                SENT_AT)
        );

        오류_확인(ErrorCode.AUTH_EMAIL_ALREADY_REGISTERED,
                () -> service.sendVerificationCode(email, VerificationPurpose.SIGNUP));

        assertThat(이력_수()).isZero();
        verifyNoInteractions(mailSender);
    }

    // 최초 발송 실패 시 이력 미생성과 재발송 실패 시 기존 이력 유지 검증
    @Test
    @DisplayName("메일 발송 실패 시 새 인증 이력 미생성")
    void 메일_발송_실패_시_새_인증_이력_미생성() {
        doThrow(new MailSendException("test mail failure"))
                .doNothing().when(mailSender).send(any(MimeMessage.class));

        assertThrows(IllegalStateException.class,
                () -> service.sendVerificationCode(email, VerificationPurpose.SIGNUP));
        assertThat(이력_수()).isZero();

        service.sendVerificationCode(email, VerificationPurpose.SIGNUP);
        Long previousId = 최신_이력().getId();
        when(clock.instant()).thenReturn(SENT_AT.plusSeconds(60));
        doThrow(new MailSendException("test mail failure")).when(mailSender).send(any(MimeMessage.class));

        assertThrows(IllegalStateException.class,
                () -> service.sendVerificationCode(email, VerificationPurpose.SIGNUP));
        assertThat(이력_수()).isEqualTo(1);
        assertThat(최신_이력().getId()).isEqualTo(previousId);
    }

    // 기존 이력이 없는 동일 이메일의 동시 발송 요청 중 한 건만 성공하는지 확인
    @Test
    @DisplayName("동일 이메일의 동시 최초 발송 중복 방지")
    void 동일_이메일의_동시_최초_발송_중복_방지() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        try {
            Future<ErrorCode> first = executor.submit(() -> 동시_발송_요청(ready));
            Future<ErrorCode> second = executor.submit(() -> 동시_발송_요청(ready));

            assertThat(new ErrorCode[]{first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)})
                    .containsExactlyInAnyOrder(null, ErrorCode.AUTH_VERIFICATION_RESEND_TOO_SOON);
            assertThat(이력_수()).isEqualTo(1);
            verify(mailSender).send(any(MimeMessage.class));
        } finally {
            executor.shutdownNow();
        }
    }

    // 가입된 이메일의 재설정 코드 발송과 정규화된 이메일 및 해시 저장 확인
    @Test
    @DisplayName("비밀번호 재설정 인증 메일 발송과 해시 저장")
    void 비밀번호_재설정_인증_메일_발송과_해시_저장() throws Exception {
        가입_사용자_저장();

        service.sendVerificationCode(" " + email.toUpperCase(Locale.ROOT) + " ", VerificationPurpose.PASSWORD_RESET);

        String code = 인증_코드(발송_메일(1));
        EmailVerification verification = 최신_이력(VerificationPurpose.PASSWORD_RESET);
        assertThat(verification.getEmail()).isEqualTo(email);
        assertThat(verification.getCodeHash()).matches("[0-9a-f]{64}").isNotEqualTo(code);
        assertThat(verification.getCreatedAt()).isEqualTo(SENT_AT);
        assertThat(verification.getExpiresAt()).isEqualTo(SENT_AT.plusSeconds(300));
        assertThat(verification.getVerifiedAt()).isNull();
        assertThat(verification.getSignupTokenHash()).isNull();
    }

    // 미가입 이메일의 재설정 요청에 대한 메일 발송과 인증 이력 저장 생략 확인
    @Test
    @DisplayName("미가입 이메일의 재설정 발송과 저장 생략")
    void 미가입_이메일의_재설정_발송과_저장_생략() {
        service.sendVerificationCode(email, VerificationPurpose.PASSWORD_RESET);

        verifyNoInteractions(mailSender);
        assertThat(이력_수()).isZero();
        오류_확인(ErrorCode.AUTH_VERIFICATION_NOT_FOUND,
                () -> service.confirmCode(email, VerificationPurpose.PASSWORD_RESET, "123456"));
    }

    // 재발송 제한 중 정상 종료와 기존 이력 유지, 정확히 60초부터 새 이력 생성 확인
    @Test
    @DisplayName("재설정 재발송 제한 중 발송과 저장 생략")
    void 재설정_재발송_제한_중_발송과_저장_생략() {
        가입_사용자_저장();
        service.sendVerificationCode(email, VerificationPurpose.PASSWORD_RESET);
        Long firstId = 최신_이력(VerificationPurpose.PASSWORD_RESET).getId();
        when(clock.instant()).thenReturn(SENT_AT.plusSeconds(59));

        service.sendVerificationCode(email, VerificationPurpose.PASSWORD_RESET);

        verify(mailSender).send(any(MimeMessage.class));
        assertThat(이력_수()).isEqualTo(1);
        assertThat(최신_이력(VerificationPurpose.PASSWORD_RESET).getId()).isEqualTo(firstId);

        when(clock.instant()).thenReturn(SENT_AT.plusSeconds(60));
        service.sendVerificationCode(email, VerificationPurpose.PASSWORD_RESET);
        verify(mailSender, times(2)).send(any(MimeMessage.class));
        assertThat(이력_수()).isEqualTo(2);
    }

    // 재설정 확인 시 토큰 미발급과 확인 시각 기록, 최초 코드 만료 시각 유지 확인
    @Test
    @DisplayName("재설정 코드 확인의 토큰 미발급과 만료 시각 유지")
    void 재설정_코드_확인의_토큰_미발급과_만료_시각_유지() throws Exception {
        가입_사용자_저장();
        service.sendVerificationCode(email, VerificationPurpose.PASSWORD_RESET);
        String code = 인증_코드(발송_메일(1));
        Instant verifiedAt = SENT_AT.plusSeconds(299);
        when(clock.instant()).thenReturn(verifiedAt);

        assertThat(service.confirmCode(email, VerificationPurpose.PASSWORD_RESET, code)).isNull();

        EmailVerification verification = 최신_이력(VerificationPurpose.PASSWORD_RESET);
        assertThat(verification.getVerifiedAt()).isEqualTo(verifiedAt);
        assertThat(verification.getSignupTokenHash()).isNull();
        assertThat(verification.getExpiresAt()).isEqualTo(SENT_AT.plusSeconds(300));
        assertThat(service.isVerified(email)).isFalse();
        오류_확인(ErrorCode.AUTH_VERIFICATION_ALREADY_USED,
                () -> service.confirmCode(email, VerificationPurpose.PASSWORD_RESET, code));
    }

    // 최초 발송 후 정확히 5분이 되는 재설정 코드의 확인 거부 검증
    @Test
    @DisplayName("재설정 코드의 최초 발송 후 5분 만료")
    void 재설정_코드의_최초_발송_후_5분_만료() throws Exception {
        가입_사용자_저장();
        service.sendVerificationCode(email, VerificationPurpose.PASSWORD_RESET);
        String code = 인증_코드(발송_메일(1));
        when(clock.instant()).thenReturn(SENT_AT.plusSeconds(300));

        오류_확인(ErrorCode.AUTH_VERIFICATION_EXPIRED,
                () -> service.confirmCode(email, VerificationPurpose.PASSWORD_RESET, code));

        assertThat(최신_이력(VerificationPurpose.PASSWORD_RESET).getVerifiedAt()).isNull();
    }

    // 재설정 코드의 다섯 번째 불일치 저장과 이후 올바른 코드의 거부 검증
    @Test
    @DisplayName("재설정 코드의 다섯 번째 불일치 직후 차단")
    void 재설정_코드의_다섯_번째_불일치_직후_차단() throws Exception {
        가입_사용자_저장();
        service.sendVerificationCode(email, VerificationPurpose.PASSWORD_RESET);
        String code = 인증_코드(발송_메일(1));
        String wrongCode = "000000".equals(code) ? "000001" : "000000";

        for (int attempts = 1; attempts <= 5; attempts++) {
            오류_확인(ErrorCode.AUTH_VERIFICATION_CODE_MISMATCH,
                    () -> service.confirmCode(email, VerificationPurpose.PASSWORD_RESET, wrongCode));
            assertThat(최신_이력(VerificationPurpose.PASSWORD_RESET).getAttemptCount()).isEqualTo(attempts);
        }

        오류_확인(ErrorCode.AUTH_VERIFICATION_ATTEMPT_LIMIT_REACHED,
                () -> service.confirmCode(email, VerificationPurpose.PASSWORD_RESET, code));
        assertThat(최신_이력(VerificationPurpose.PASSWORD_RESET).getVerifiedAt()).isNull();
    }

    // 재설정 코드 재발송 시 기존 코드 무효화와 가장 최근 코드의 확인 성공 검증
    @Test
    @DisplayName("재설정 재발송의 이전 코드 무효화")
    void 재설정_재발송의_이전_코드_무효화() throws Exception {
        가입_사용자_저장();
        EmailVerificationService target = AopTestUtils.getUltimateTargetObject(service);
        doReturn("100001", "100001", "100002").when(target).generateCode();
        service.sendVerificationCode(email, VerificationPurpose.PASSWORD_RESET);
        String previousCode = 인증_코드(발송_메일(1));
        when(clock.instant()).thenReturn(SENT_AT.plusSeconds(60));
        service.sendVerificationCode(email, VerificationPurpose.PASSWORD_RESET);
        String latestCode = 인증_코드(발송_메일(2));

        assertThat(latestCode).isEqualTo("100002");
        오류_확인(ErrorCode.AUTH_VERIFICATION_CODE_MISMATCH,
                () -> service.confirmCode(email, VerificationPurpose.PASSWORD_RESET, previousCode));
        assertThat(service.confirmCode(email, VerificationPurpose.PASSWORD_RESET, latestCode)).isNull();
    }

    // 동일 이메일의 회원가입과 재설정 코드, 재발송 제한과 확인 이력의 독립 처리 확인
    @Test
    @DisplayName("회원가입과 재설정 인증 목적의 분리")
    void 회원가입과_재설정_인증_목적의_분리() throws Exception {
        EmailVerificationService target = AopTestUtils.getUltimateTargetObject(service);
        doReturn("100001", "100002").when(target).generateCode();
        service.sendVerificationCode(email, VerificationPurpose.SIGNUP);
        String signupCode = 인증_코드(발송_메일(1));
        가입_사용자_저장();
        service.sendVerificationCode(email, VerificationPurpose.PASSWORD_RESET);
        String resetCode = 인증_코드(발송_메일(2));

        오류_확인(ErrorCode.AUTH_VERIFICATION_CODE_MISMATCH,
                () -> service.confirmCode(email, VerificationPurpose.PASSWORD_RESET, signupCode));
        assertThat(최신_이력().getAttemptCount()).isZero();
        assertThat(최신_이력(VerificationPurpose.PASSWORD_RESET).getAttemptCount()).isEqualTo(1);
        assertThat(service.confirmCode(email, VerificationPurpose.SIGNUP, signupCode)).hasSize(43);
        assertThat(최신_이력(VerificationPurpose.PASSWORD_RESET).getVerifiedAt()).isNull();
        assertThat(service.confirmCode(email, VerificationPurpose.PASSWORD_RESET, resetCode)).isNull();
        assertThat(이력_수()).isEqualTo(2);
    }

    // 재설정 메일 발송 실패 시 이력 미생성과 재발송 실패 시 기존 이력 유지 검증
    @Test
    @DisplayName("재설정 메일 발송 실패의 기존 이력 유지")
    void 재설정_메일_발송_실패의_기존_이력_유지() {
        가입_사용자_저장();
        doThrow(new MailSendException("test mail failure"))
                .doNothing().when(mailSender).send(any(MimeMessage.class));
        assertThrows(IllegalStateException.class,
                () -> service.sendVerificationCode(email, VerificationPurpose.PASSWORD_RESET));
        assertThat(이력_수()).isZero();

        service.sendVerificationCode(email, VerificationPurpose.PASSWORD_RESET);
        Long previousId = 최신_이력(VerificationPurpose.PASSWORD_RESET).getId();
        when(clock.instant()).thenReturn(SENT_AT.plusSeconds(60));
        doThrow(new MailSendException("test mail failure")).when(mailSender).send(any(MimeMessage.class));

        assertThrows(IllegalStateException.class,
                () -> service.sendVerificationCode(email, VerificationPurpose.PASSWORD_RESET));
        assertThat(이력_수()).isEqualTo(1);
        assertThat(최신_이력(VerificationPurpose.PASSWORD_RESET).getId()).isEqualTo(previousId);
    }

    // 인증 이력이 없는 가입 계정의 동시 재설정 발송 요청에 대한 중복 발송 방지 확인
    @Test
    @DisplayName("재설정 동시 최초 발송의 중복 방지")
    void 재설정_동시_최초_발송의_중복_방지() throws Exception {
        가입_사용자_저장();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        try {
            Future<ErrorCode> first = executor.submit(() -> 동시_발송_요청(ready, VerificationPurpose.PASSWORD_RESET));
            Future<ErrorCode> second = executor.submit(() -> 동시_발송_요청(ready, VerificationPurpose.PASSWORD_RESET));

            assertThat(new ErrorCode[]{first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)})
                    .containsOnlyNulls();
            assertThat(이력_수()).isEqualTo(1);
            verify(mailSender).send(any(MimeMessage.class));
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    // 재설정 코드를 발송할 기존 사용자 저장
    private void 가입_사용자_저장() {
        userRepository.saveAndFlush(new User(email, "test-password-hash", "테스트사용자", SENT_AT));
    }

    // 기존 회원가입 동시 발송 테스트의 요청 목적 지정
    private ErrorCode 동시_발송_요청(CountDownLatch ready) throws InterruptedException {
        return 동시_발송_요청(ready, VerificationPurpose.SIGNUP);
    }

    // 두 작업이 모두 준비된 후 목적별 발송을 시작하고 실패 시 오류 코드 반환
    private ErrorCode 동시_발송_요청(CountDownLatch ready, VerificationPurpose purpose) throws InterruptedException {
        ready.countDown();
        if (!ready.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("동시 발송 테스트 준비 시간 초과");
        }
        try {
            service.sendVerificationCode(email, purpose);
            return null;
        } catch (BusinessException e) {
            return e.getErrorCode();
        }
    }

    // 성공적인 발송 요청 중 마지막 메일 메시지 조회
    private MimeMessage 발송_메일(int sendCount) {
        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender, times(sendCount)).send(captor.capture());
        return captor.getValue();
    }

    // 일반 텍스트 본문에 포함된 6자리 코드 추출
    private String 인증_코드(MimeMessage message) throws Exception {
        Matcher matcher = VERIFICATION_CODE.matcher(메일_파트(message, "text/plain").getContent().toString());
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    // HTML, 일반 텍스트, 인라인 이미지가 중첩된 MIME 구조의 파트 조회
    private Part 메일_파트(Part part, String mimeType) throws Exception {
        if (part.isMimeType(mimeType)) {
            return part;
        }
        if (part.getContent() instanceof Multipart multipart) {
            for (int index = 0; index < multipart.getCount(); index++) {
                Part found = 메일_파트(multipart.getBodyPart(index), mimeType);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    // 테스트 이메일의 최신 회원가입 인증 이력 조회
    private EmailVerification 최신_이력() {
        return 최신_이력(VerificationPurpose.SIGNUP);
    }

    // 테스트 이메일과 목적에 해당하는 최신 인증 이력 조회
    private EmailVerification 최신_이력(VerificationPurpose purpose) {
        return repository.findTopByEmailAndPurposeOrderByCreatedAtDescIdDesc(email, purpose)
                .orElseThrow();
    }

    // 테스트 이메일에 저장된 인증 이력 수 조회
    private Integer 이력_수() {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM email_verifications WHERE email = ?", Integer.class, email
        );
    }

    // 인증 요청에서 반환할 공통 오류 코드 검증
    private void 오류_확인(ErrorCode expected, Runnable action) {
        assertThat(assertThrows(BusinessException.class, action::run).getErrorCode()).isEqualTo(expected);
    }
}
