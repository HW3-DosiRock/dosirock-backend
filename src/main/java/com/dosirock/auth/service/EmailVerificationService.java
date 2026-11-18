package com.dosirock.auth.service;

import com.dosirock.auth.domain.EmailVerification;
import com.dosirock.auth.domain.VerificationPurpose;
import com.dosirock.auth.exception.VerificationCodeMismatchException;
import com.dosirock.auth.repository.EmailVerificationRepository;
import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.global.util.EmailNormalizer;
import com.dosirock.user.repository.UserRepository;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage; // HTML, 인라인 이미지, 첨부파일을 포함할 수 있는 이메일 메시지
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

// 이메일 인증 코드 발송과 확인, 회원가입 토큰 발급 및 인증 완료 상태 조회
@Service
public class EmailVerificationService {

    // 인증 코드 유효시간: 5분
    private static final Duration CODE_EXPIRATION = Duration.ofMinutes(5);
    // 인증 코드 재전송 대기시간: 60초
    private static final Duration RESEND_COOLDOWN = Duration.ofSeconds(60);
    // 인증 코드 차단 기준: 불일치 5회
    private static final int MAX_ATTEMPT_COUNT = 5;
    // 회원가입 토큰 생성에 사용할 난수 길이: 32바이트
    private static final int SIGNUP_TOKEN_BYTE_LENGTH = 32;
    // 코드 확인 시각부터 회원가입 토큰 유효시간: 5분
    static final Duration SIGNUP_TOKEN_EXPIRATION = Duration.ofMinutes(5);


    // 6자리 인증 코드와 회원가입 토큰 생성에 사용하는 Java 표준 보안용 난수 생성기
    private static final SecureRandom RANDOM = new SecureRandom();
    // HMAC-SHA256: 인증 코드 후보의 해시를 계산할 때도 서버 비밀키가 필요한 알고리즘
    private static final String HMAC_ALGORITHM = "HmacSHA256";


    // 메일 본문에 포함할 로고의 리소스 경로
    private static final String LOGO_PATH = "mail/logo.png";
    // HTML 본문의 cid:logo와 인라인 이미지를 연결하는 식별자
    private static final String LOGO_CONTENT_ID = "logo";

    // 회원가입 이메일 락과 인증 이력 저장 및 목적별 최신 이력 조회
    private final EmailVerificationRepository emailVerificationRepository;
    // 가입 여부 확인과 비밀번호 재설정의 사용자 행 락
    private final UserRepository userRepository;

    // SMTP를 통해 인증 메일을 발송하는 Spring 인터페이스
    private final JavaMailSender mailSender;

    // 인증 시각 기록과 시간 제한 판정용 Clock
    private final Clock clock;

    // Base64로 저장한 서버 비밀키를 디코딩해 만든 HMAC 키 객체
    private final SecretKeySpec hmacKey;

    // 메일의 From 헤더에 지정할 서비스용 Gmail 주소
    private final String mailFrom;

    // 생성자: 발송과 검증에 사용할 의존성 및 HMAC 비밀키 초기화
    public EmailVerificationService(
            EmailVerificationRepository emailVerificationRepository,
            UserRepository userRepository,
            JavaMailSender mailSender,
            Clock clock,
            // @Value: application.yaml의 인증 코드 비밀키와 Gmail 발신 주소 설정 주입
            @Value("${email.verification.hmac-secret-base64}") String hmacSecretBase64,
            @Value("${spring.mail.username}") String mailFrom
    ) {
        this.emailVerificationRepository = emailVerificationRepository;
        this.userRepository = userRepository;
        this.mailSender = mailSender;
        this.clock = clock;
        this.mailFrom = mailFrom;

        // 설정에서 읽은 Base64 문자열을 원래 비밀키 바이트 배열로 디코딩
        byte[] keyBytes = Base64.getDecoder().decode(hmacSecretBase64);
        // 비밀키 최소 길이: 디코딩 후 32바이트
        if (keyBytes.length < 32) {
            throw new IllegalArgumentException("이메일 인증 코드 비밀키는 32바이트 이상이어야 합니다.");
        }
        // SecretKeySpec: 비밀키 바이트와 알고리즘 이름을 HMAC 계산용 키 객체로 묶는 클래스
        this.hmacKey = new SecretKeySpec(keyBytes, HMAC_ALGORITHM);
    }

    // 인증 목적별 코드 발송과 재발송 대기시간 확인
    // 회원가입은 이메일 락, 비밀번호 재설정은 사용자 행 락 사용
    @Transactional
    public void sendVerificationCode(String rawEmail, VerificationPurpose purpose) {
        // 이메일 정규화(앞뒤 공백 제거 및 소문자 변환)
        String email = EmailNormalizer.normalize(rawEmail);
        if (purpose == VerificationPurpose.SIGNUP) {
            // 가입 전에는 사용자 행이 없으므로 기존 이메일 락 사용
            emailVerificationRepository.lockSignupEmail(email);
            if (userRepository.existsByEmail(email)) {
                throw new BusinessException(ErrorCode.AUTH_EMAIL_ALREADY_REGISTERED);
            }
        } else if (!lockPasswordResetUser(email)) {
            // 미가입 이메일은 메일과 인증 이력 없이 정상 종료
            return;
        }

        // 이전 발송이 있으면 최신 이력의 createdAt을 기준으로 재발송 대기시간 계산
        EmailVerification latest = findLatestVerification(email, purpose).orElse(null);
        // 운영은 시스템 시각, 테스트는 지정한 시각을 사용해 60초 경계 검증
        Instant requestedAt = clock.instant();
        // 발송 이력이 없으면 최초 발송, 이전 발송에서 60초가 되는 순간부터 재발송 허용
        if (latest != null && requestedAt.isBefore(latest.getCreatedAt().plus(RESEND_COOLDOWN))) {
            // 재설정은 재발송 제한 여부를 노출하지 않고 발송과 저장 생략
            if (purpose == VerificationPurpose.PASSWORD_RESET) {
                return;
            }
            throw new BusinessException(ErrorCode.AUTH_VERIFICATION_RESEND_TOO_SOON);
        }

        // 만료 시각이 지나지 않은 이전 코드와 가장 최근에 발송한 코드의 재사용 방지
        Set<String> excludedHashes = new HashSet<>(emailVerificationRepository
                .findUnexpiredCodeHashes(email, purpose, requestedAt));
        if (latest != null) {
            excludedHashes.add(latest.getCodeHash());
        }

        String code;
        String codeHash;
        do {
            code = generateCode();
            codeHash = hash(code);
        } while (excludedHashes.contains(codeHash));

        // DB에는 해시만 저장하고 메일 본문에 코드 원문 사용
        sendEmail(email, code);
        // SMTP 서버가 메일을 접수한 시각을 재발송 대기와 만료의 기준으로 사용
        Instant sentAt = clock.instant();
        emailVerificationRepository.save(
                new EmailVerification(
                        email,
                        purpose,
                        codeHash,
                        sentAt.plus(CODE_EXPIRATION),
                        sentAt
                )
        );
    }

    // 최신 인증 코드 확인, SIGNUP은 회원가입 토큰 반환, PASSWORD_RESET은 null 반환
    // JPA 변경 감지: 실패 횟수, 확인 시각, 회원가입 토큰 해시 변경을 커밋 시 DB에 반영
    // noRollbackFor: 코드 불일치 오류를 반환해도 증가한 실패 횟수는 저장
    @Transactional(noRollbackFor = VerificationCodeMismatchException.class)
    public String confirmCode(String rawEmail, VerificationPurpose purpose, String rawCode) {
        // 이메일 정규화(앞뒤 공백 제거 및 소문자 변환)
        String email = EmailNormalizer.normalize(rawEmail);
        if (purpose == VerificationPurpose.SIGNUP) {
            // 회원가입 발송과 가입 요청에 사용하는 동일한 이메일 락 획득
            emailVerificationRepository.lockSignupEmail(email);
        } else if (!lockPasswordResetUser(email)) {
            // 미가입 이메일도 발송 내역이 없는 경우와 같은 오류 반환
            throw new BusinessException(ErrorCode.AUTH_VERIFICATION_NOT_FOUND);
        }

        // 재발송으로 대체된 코드를 제외한 해당 목적의 최신 인증 이력 조회
        EmailVerification verification = findLatestVerification(email, purpose)
                .orElseThrow(() -> new BusinessException(ErrorCode.AUTH_VERIFICATION_NOT_FOUND));

        // verifiedAt이 기록된 코드는 이미 확인이 끝났으므로 재사용 거부
        if (verification.getVerifiedAt() != null) {
            throw new BusinessException(ErrorCode.AUTH_VERIFICATION_ALREADY_USED);
        }
        Instant now = validateCode(verification, rawCode);

        if (purpose == VerificationPurpose.PASSWORD_RESET) {
            // 재설정은 확인 시각만 기록하고 최초 코드 만료 시각 유지
            verification.markVerified(now);
            return null;
        }

        // 회원가입 확인 성공 시에만 토큰 발급과 해시 저장
        String signupToken = generateSignupToken();
        String signupTokenHash = hash(signupToken);
        verification.markVerified(now, signupTokenHash);
        return signupToken;
    }

    // 재설정 발송과 확인을 같은 사용자 행 락으로 한 번에 하나씩 처리, 미가입 또는 삭제된 계정은 false
    private boolean lockPasswordResetUser(String email) {
        return userRepository.findByEmail(email)
                .flatMap(user -> userRepository.findByIdForUpdate(user.getId()))
                .isPresent();
    }

    // 재설정은 사용자 행 락 이후 최신 인증 이력에도 쓰기 락 적용
    private Optional<EmailVerification> findLatestVerification(String email, VerificationPurpose purpose) {
        if (purpose == VerificationPurpose.PASSWORD_RESET) {
            return emailVerificationRepository.findFirstByEmailAndPurposeOrderByCreatedAtDescIdDesc(email, purpose);
        }
        return emailVerificationRepository.findTopByEmailAndPurposeOrderByCreatedAtDescIdDesc(email, purpose);
    }

    // 비밀번호 변경 전 최신 재설정 코드와 확인 완료 여부 재검증
    // 호출 전 사용자 행 락 획득, 호출 Service의 트랜잭션에서 실패 횟수와 변경을 함께 관리
    void validatePasswordResetAuthorization(String email, String rawCode) {
        EmailVerification verification = findLatestVerification(email, VerificationPurpose.PASSWORD_RESET)
                .orElseThrow(() -> new BusinessException(ErrorCode.AUTH_VERIFICATION_NOT_FOUND));

        // 확인 후에도 최초 코드 만료 시각과 불일치 횟수 기준 유지
        validateCode(verification, rawCode);
        if (verification.getVerifiedAt() == null) {
            throw new BusinessException(ErrorCode.AUTH_VERIFICATION_NOT_CONFIRMED);
        }
    }

    // 코드 만료, 실패 횟수와 해시 검증 및 만료 판정 시각 반환
    private Instant validateCode(EmailVerification verification, String rawCode) {
        Instant now = clock.instant();

        // 만료 시각 전까지만 유효하므로 expiresAt과 같은 순간부터 만료 처리
        if (!now.isBefore(verification.getExpiresAt())) {
            throw new BusinessException(ErrorCode.AUTH_VERIFICATION_EXPIRED);
        }

        // 5번째 불일치 이후에는 올바른 코드를 입력해도 확인 거부
        if (verification.getAttemptCount() >= MAX_ATTEMPT_COUNT) {
            throw new BusinessException(ErrorCode.AUTH_VERIFICATION_ATTEMPT_LIMIT_REACHED);
        }

        // 입력 코드의 해시가 다르면 실패 횟수를 증가시킨 뒤 롤백 제외 대상으로 지정한 예외 발생
        if (!matchesHash(rawCode, verification.getCodeHash())) {
            verification.increaseAttemptCount();
            throw new VerificationCodeMismatchException();
        }
        return now;
    }

    // 회원가입 단계에서 사용할 최신 인증 요청의 확인 완료 여부 조회
    @Transactional(readOnly = true)
    public boolean isVerified(String rawEmail) {
        // 이메일 정규화(앞뒤 공백 제거 및 소문자 변환)
        String email = EmailNormalizer.normalize(rawEmail);
        // 최신 이력이 없거나 verifiedAt이 비어 있으면 미인증으로 처리
        return emailVerificationRepository
                .findTopByEmailAndPurposeOrderByCreatedAtDescIdDesc(email, VerificationPurpose.SIGNUP)
                .map(verification -> verification.getVerifiedAt() != null)
                .orElse(false);
    }

    // 최신 인증 이력의 회원가입 토큰 검증 및 이메일 인증 완료 시각 반환
    // 호출 전 해당 이메일의 락 획득 필요
    Instant requireValidSignupToken(String email, String signupToken, Instant now) {
        EmailVerification verification = emailVerificationRepository
                .findTopByEmailAndPurposeOrderByCreatedAtDescIdDesc(email, VerificationPurpose.SIGNUP)
                .orElseThrow(() -> new BusinessException(ErrorCode.AUTH_SIGNUP_TOKEN_INVALID));
        Instant verifiedAt = verification.getVerifiedAt();
        String signupTokenHash = verification.getSignupTokenHash();

        // 회원가입 토큰 만료 기준: 인증 코드 발송 시각과 별개인 verifiedAt
        if (verifiedAt == null || signupTokenHash == null
                || !now.isBefore(verifiedAt.plus(SIGNUP_TOKEN_EXPIRATION))
                || !matchesHash(signupToken, signupTokenHash)) {
            throw new BusinessException(ErrorCode.AUTH_SIGNUP_TOKEN_INVALID);
        }
        return verifiedAt;
    }

    // === 인증 코드와 회원가입 토큰 생성 및 해시 ===

    // SecureRandom을 사용한 6자리 숫자 코드 생성
    String generateCode() {
        // nextInt(1_000_000): 0부터 999999까지의 숫자 중 하나 선택
        // %06d: 6자리가 되도록 앞에 0을 채움 (1234 → 001234)
        // Locale.ROOT: 시스템 언어 설정과 관계없이 코드에 0~9 숫자 사용
        return String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
    }

    // 회원가입 토큰용 난수를 패딩 없는 URL 안전 Base64 문자열로 변환
    private String generateSignupToken() {
        byte[] randomBytes = new byte[SIGNUP_TOKEN_BYTE_LENGTH];
        RANDOM.nextBytes(randomBytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
    }

    // 인증 코드와 회원가입 토큰 원문을 저장용 HMAC-SHA256 해시로 변환
    private String hash(String rawValue) {
        try {
            // Mac: 원문과 서버 비밀키를 입력으로 HMAC 값을 계산하는 Java 클래스
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            // init: 계산에 앞서 서버 비밀키를 Mac에 설정
            mac.init(hmacKey);
            // doFinal: UTF-8로 바꾼 원문 바이트에서 32바이트 HMAC 결과 계산
            byte[] hashBytes = mac.doFinal(rawValue.getBytes(StandardCharsets.UTF_8));

            // 32바이트 HMAC 결과를 DB 저장용 64자리 16진수 문자열로 변환
            return HexFormat.of().formatHex(hashBytes);
        } catch (GeneralSecurityException e) {
            // 알고리즘 조회 또는 비밀키 적용 실패를 서버 오류로 전달
            throw new IllegalStateException("이메일 인증 정보 해시 계산 실패", e);
        }
    }

    // 입력한 인증 코드 또는 회원가입 토큰의 HMAC 값과 DB에 저장된 HMAC 값의 일치 여부 확인
    private boolean matchesHash(String rawValue, String expectedHash) {
        // 비교 전에 두 16진수 해시 문자열을 바이트 배열로 디코딩
        byte[] actualBytes = HexFormat.of().parseHex(hash(rawValue));
        byte[] expectedBytes = HexFormat.of().parseHex(expectedHash);

        // MessageDigest.isEqual: 입력값으로 계산한 해시와 DB에 저장된 해시가 같은지 비교
        // 중간에 다른 바이트를 만나도 끝까지 비교하므로 어느 자리에서 처음 달랐는지가 비교 시간에 드러나는 것을 줄임
        return MessageDigest.isEqual(actualBytes, expectedBytes);
    }

    // === 인증 메일 구성과 발송 ===

    // 인증 코드 원문을 HTML과 일반 텍스트 본문을 포함한 메일로 발송
    private void sendEmail(String email, String code) {
        try {
            MimeMessage message = mailSender.createMimeMessage();
            // MimeMessageHelper: 수신자, 제목, 본문과 인라인 이미지 설정을 돕는 Spring 클래스
            // MULTIPART_MODE_RELATED: 메일 본문과 cid로 참조하는 인라인 이미지 연결
            // UTF-8: 한글 제목과 본문의 문자 인코딩
            MimeMessageHelper helper = new MimeMessageHelper(
                    message, MimeMessageHelper.MULTIPART_MODE_RELATED, StandardCharsets.UTF_8.name()
            );
            // 발신 주소와 메일 앱에 표시할 서비스 이름 설정
            helper.setFrom(mailFrom, "도시의돌멩이");
            helper.setTo(email);
            helper.setSubject("[도시의 돌멩이] 이메일 인증");
            // 메일 앱이 HTML을 표시할 수 없을 때도 같은 코드를 읽을 수 있도록 두 본문 제공
            helper.setText(buildPlainTextContent(code), buildHtmlContent(code));

            // HTML의 cid:logo에 PNG 로고를 연결해 메일 본문에 표시
            helper.addInline(LOGO_CONTENT_ID, new ClassPathResource(LOGO_PATH), "image/png");
            mailSender.send(message);
        } catch (MessagingException | UnsupportedEncodingException | MailException e) {
            // 메일 구성 또는 SMTP 발송 실패를 공통 서버 오류 처리로 전달
            throw new IllegalStateException("인증 메일 발송 실패", e);
        }
    }

    // 시스템 기본 글꼴과 서비스 색상을 적용한 HTML 메일 본문
    private String buildHtmlContent(String code) {
        // Text Block: 줄바꿈을 포함한 HTML 문자열
        // 첫 번째 %s는 로고 식별자: src="cid:%s" → src="cid:logo" ,
        // 두 번째 %s는 실제 인증 코드
        return """
                <div style="max-width: 480px; margin: 0 auto; font-family: -apple-system, 'Malgun Gothic', sans-serif; border: 1px solid #e5e5e5; border-top: 3px solid #E6D9C7;">
                  <div style="padding: 32px 32px 24px; text-align: center;">
                    <img src="cid:%s" alt="도시의 돌멩이" style="height: 84px; margin-bottom: 24px;" />
                    <h2 style="margin: 0; font-size: 20px;">도시의 돌멩이 인증번호</h2>
                  </div>
                  <div style="border-top: 1px solid #e5e5e5;"></div>
                  <div style="padding: 32px; text-align: center; color: #444; line-height: 1.7;">
                    <p style="margin: 0;">
                      아래 인증번호를 입력하여 이메일 인증을 완료해 주세요.<br/>
                      인증번호는 <strong>5분간</strong> 유효합니다.
                    </p>
                    <div style="font-size: 32px; font-weight: bold; letter-spacing: 8px; background: #E6D9C7; padding: 20px; border-radius: 8px; margin: 24px 0;">
                      %s
                    </div>
                    <p style="margin: 0; font-size: 13px;">인증번호를 타인에게 공유하지 마세요.</p>
                  </div>
                  <div style="padding: 20px; border-top: 1px solid #e5e5e5; text-align: center; color: #666; font-size: 12px;">
                    본 메일은 발신 전용입니다.
                  </div>
                </div>
                """.formatted(LOGO_CONTENT_ID, code);
    }

    // HTML을 표시할 수 없는 환경의 일반 텍스트 메일 본문
    private String buildPlainTextContent(String code) {
        // %s에 HTML 본문과 동일한 6자리 인증 코드 삽입
        return """
                도시의 돌멩이 인증번호

                아래 인증번호를 입력하여 이메일 인증을 완료해 주세요.
                인증번호는 5분간 유효합니다.

                인증번호: %s

                인증번호를 타인에게 공유하지 마세요.
                본 메일은 발신 전용입니다.
                """.formatted(code);
    }
}
