package com.dosirock.auth.controller;

import com.dosirock.auth.domain.EmailVerification;
import com.dosirock.auth.domain.VerificationPurpose;
import com.dosirock.auth.repository.EmailVerificationRepository;
import com.dosirock.auth.service.EmailVerificationService;
import com.dosirock.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasLength;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// 회원가입 API의 실제 HTTP 응답과 Swagger 요청 및 응답 문서 검증
@SpringBootTest(properties = "springdoc.api-docs.enabled=true")
@AutoConfigureMockMvc
class SignupControllerTest {

    private static final String SIGNUP_PATH = "/api/auth/signup";
    private static final Instant VERIFIED_AT = Instant.parse("2026-11-11T01:00:00Z");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private EmailVerificationRepository emailVerificationRepository;
    @Autowired
    private EmailVerificationService emailVerificationService;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Value("${email.verification.hmac-secret-base64}")
    private String hmacSecretBase64;

    // 회원가입 토큰 발급과 가입 요청의 시각 고정용 Clock
    @MockitoBean
    private Clock clock;

    private String email;

    // 테스트마다 독립된 이메일과 토큰 확인 시각 준비
    @BeforeEach
    void 가입_요청_준비() {
        email = "signup-api-" + UUID.randomUUID() + "@example.com";
        when(clock.instant()).thenReturn(VERIFIED_AT);
    }

    // 테스트 인증 이력과 계정 삭제, 계정에 연결된 동의 이력은 DB 연쇄 삭제
    @AfterEach
    void 테스트_기록_정리() {
        jdbcTemplate.update("DELETE FROM email_verifications WHERE email = ?", email);
        jdbcTemplate.update("DELETE FROM users WHERE email = ?", email);
    }

    // 인증 헤더 없는 회원가입 요청의 HTTP 201, 공통 성공 응답과 계정 생성 확인
    @Test
    @DisplayName("인증 없는 회원가입의 201 응답과 계정 생성")
    void 인증_없는_회원가입의_201_응답과_계정_생성() throws Exception {
        String signupToken = 회원가입_토큰_발급();

        가입_요청(정상_가입_요청_본문(signupToken))
                .andExpect(status().isCreated())
                .andExpect(content().json("""
                        {"success":true,"data":null,"error":null}
                        """, JsonCompareMode.STRICT));

        assertThat(userRepository.existsByEmail(email)).isTrue();
    }

    // 계정 정보 형식 오류와 필수 확인 및 동의 누락의 필드별 HTTP 400 안내 확인
    @Test
    @DisplayName("잘못된 회원가입 입력과 필수 동의의 필드별 400 응답")
    void 잘못된_회원가입_입력과_필수_동의의_필드별_400_응답() throws Exception {
        가입_요청("""
                {"email":"invalid-email","password":"short","nickname":"공백 포함",
                 "signupToken":null,"ageConfirmed":false,"serviceTermsAgreed":false,
                 "serviceTermsVersion":"1.0","privacyConsentAgreed":null,"privacyConsentVersion":"1.0"}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data").hasJsonPath())
                .andExpect(jsonPath("$.data").value(nullValue()))
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.email").exists())
                .andExpect(jsonPath("$.error.details.password").exists())
                .andExpect(jsonPath("$.error.details.nickname").exists())
                .andExpect(jsonPath("$.error.details.signupToken").exists())
                .andExpect(jsonPath("$.error.details.ageConfirmed").exists())
                .andExpect(jsonPath("$.error.details.serviceTermsAgreed").value("서비스 이용약관에 동의해 주세요."))
                .andExpect(jsonPath("$.error.details.privacyConsentAgreed").exists());
    }

    // 파싱할 수 없는 JSON 요청의 공통 형식 오류 응답 확인
    @Test
    @DisplayName("잘못된 회원가입 JSON의 400 응답")
    void 잘못된_회원가입_JSON의_400_응답() throws Exception {
        가입_요청("{")
                .andExpect(status().isBadRequest())
                .andExpect(content().json("""
                        {"success":false,"data":null,"error":{"code":"REQUEST_INVALID_FORMAT",
                        "message":"요청 형식이 올바르지 않습니다.","details":null}}
                        """, JsonCompareMode.STRICT));
    }

    // 정상 형식이지만 발급된 이력이 없는 토큰의 대표 HTTP 409 응답 확인
    @Test
    @DisplayName("사용할 수 없는 회원가입 토큰의 409 응답")
    void 사용할_수_없는_회원가입_토큰의_409_응답() throws Exception {
        가입_요청(정상_가입_요청_본문("A".repeat(43)))
                .andExpect(status().isConflict())
                .andExpect(content().json("""
                        {"success":false,"data":null,"error":{"code":"AUTH_SIGNUP_TOKEN_INVALID",
                        "message":"이메일 인증을 다시 진행해 주세요.","details":null}}
                        """, JsonCompareMode.STRICT));
    }

    // 회원가입 경로, 필수 입력 스키마와 상태별 오류 코드 예시 확인
    @Test
    @DisplayName("Swagger 문서의 회원가입 경로와 요청 및 응답 예시")
    void Swagger_문서의_회원가입_경로와_요청_및_응답_예시() throws Exception {
        String operation = "$.paths['" + SIGNUP_PATH + "'].post";
        String responses = operation + ".responses";
        String successContent = responses + "['201'].content['application/json']";
        String badRequestContent = responses + "['400'].content['application/json']";
        String conflictContent = responses + "['409'].content['application/json']";
        String requestSchema = "$.components.schemas.SignupRequest";

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(jsonPath(operation + ".summary").value("회원가입"))
                .andExpect(jsonPath(operation + ".security").doesNotExist())
                .andExpect(jsonPath(operation + ".requestBody.required").value(true))
                .andExpect(jsonPath(operation + ".requestBody.content['application/json'].schema['$ref']")
                        .value("#/components/schemas/SignupRequest"))
                .andExpect(jsonPath(successContent + ".schema['$ref']").value("#/components/schemas/CommonResponseVoid"))
                .andExpect(jsonPath(successContent + ".example.success").value(true))
                .andExpect(jsonPath(successContent + ".example.data").hasJsonPath())
                .andExpect(jsonPath(successContent + ".example.data").value(nullValue()))
                .andExpect(jsonPath(successContent + ".example.error").hasJsonPath())
                .andExpect(jsonPath(successContent + ".example.error").value(nullValue()))
                .andExpect(jsonPath(badRequestContent + ".examples").value(aMapWithSize(2)))
                .andExpect(jsonPath(badRequestContent + ".examples.VALIDATION_ERROR.value.error.code")
                        .value("VALIDATION_ERROR"))
                .andExpect(jsonPath(badRequestContent + ".examples.REQUEST_INVALID_FORMAT.value.error.code")
                        .value("REQUEST_INVALID_FORMAT"))
                .andExpect(jsonPath(conflictContent + ".examples").value(aMapWithSize(3)))
                .andExpect(jsonPath(conflictContent + ".examples.AUTH_SIGNUP_TOKEN_INVALID.value.error.code")
                        .value("AUTH_SIGNUP_TOKEN_INVALID"))
                .andExpect(jsonPath(conflictContent + ".examples.AUTH_AGREEMENT_VERSION_MISMATCH.value.error.code")
                        .value("AUTH_AGREEMENT_VERSION_MISMATCH"))
                .andExpect(jsonPath(conflictContent + ".examples.AUTH_EMAIL_ALREADY_REGISTERED.value.error.code")
                        .value("AUTH_EMAIL_ALREADY_REGISTERED"))
                .andExpect(jsonPath(requestSchema + ".required").value(containsInAnyOrder(
                        "email", "password", "nickname", "signupToken", "ageConfirmed",
                        "serviceTermsAgreed", "serviceTermsVersion", "privacyConsentAgreed", "privacyConsentVersion"
                )))
                .andExpect(jsonPath(requestSchema + ".properties.password.minLength").value(8))
                .andExpect(jsonPath(requestSchema + ".properties.password.maxLength").value(20))
                .andExpect(jsonPath(requestSchema + ".properties.nickname.minLength").value(2))
                .andExpect(jsonPath(requestSchema + ".properties.nickname.maxLength").value(10))
                .andExpect(jsonPath(requestSchema + ".properties.signupToken.example").value(hasLength(43)))
                .andExpect(jsonPath(requestSchema + ".properties.ageConfirmed.example").value(true))
                .andExpect(jsonPath(requestSchema + ".properties.serviceTermsVersion.example").value("1.0"))
                .andExpect(jsonPath(requestSchema + ".properties.privacyConsentVersion.example").value("1.0"));
    }

    // 메일 발송 없이 실제 인증 확인 서비스로 회원가입 토큰 발급
    private String 회원가입_토큰_발급() throws GeneralSecurityException {
        String code = "012345";
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(Base64.getDecoder().decode(hmacSecretBase64), "HmacSHA256"));
        String codeHash = HexFormat.of().formatHex(mac.doFinal(code.getBytes(StandardCharsets.UTF_8)));
        emailVerificationRepository.save(new EmailVerification(
                email,
                VerificationPurpose.SIGNUP,
                codeHash,
                VERIFIED_AT.plusSeconds(300),
                VERIFIED_AT
        ));
        return emailVerificationService.confirmCode(email, VerificationPurpose.SIGNUP, code);
    }

    // 현재 이메일과 지정한 토큰을 포함한 정상 형식의 회원가입 요청 본문
    private String 정상_가입_요청_본문(String signupToken) {
        return """
                {"email":"%s","password":"Dosirock12!","nickname":"돌멩이1",
                 "signupToken":"%s","ageConfirmed":true,"serviceTermsAgreed":true,
                 "serviceTermsVersion":"1.0","privacyConsentAgreed":true,"privacyConsentVersion":"1.0"}
                """.formatted(email, signupToken);
    }

    // JSON 본문을 포함한 회원가입 API 요청 전송
    private ResultActions 가입_요청(String body) throws Exception {
        return mockMvc.perform(post(SIGNUP_PATH).contentType(MediaType.APPLICATION_JSON).content(body));
    }
}
