package com.dosirock.auth.controller;

import com.dosirock.auth.service.EmailVerificationService;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import jakarta.mail.Multipart;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Properties;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// 이메일 인증 API의 HTTP 응답과 Swagger 경로 검증
@SpringBootTest(properties = {"spring.mail.username=sender@example.com", "springdoc.api-docs.enabled=true"})
@AutoConfigureMockMvc
class EmailVerificationControllerTest {

    private static final String SEND_PATH = "/api/auth/email-verifications";
    private static final String CONFIRM_PATH = SEND_PATH + "/confirm";
    private static final String SUCCESS_RESPONSE = """
            {"success":true,"data":null,"error":null}
            """;
    private static final Instant SENT_AT = Instant.parse("2026-11-09T00:00:00Z");
    private static final Pattern VERIFICATION_CODE = Pattern.compile("인증번호: ([0-9]{6})");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private EmailVerificationService emailVerificationService;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    // 실제 SMTP 통신을 대신하는 메일 발송기와 발송 시각 고정용 Clock
    @MockitoBean
    private JavaMailSender mailSender;
    @MockitoBean
    private Clock clock;

    private String email;

    // 테스트별 이메일 생성과 발송 메시지 준비
    @BeforeEach
    void 인증_요청_준비() {
        email = "verification-api-" + UUID.randomUUID() + "@example.com";
        when(clock.instant()).thenReturn(SENT_AT);
        when(mailSender.createMimeMessage())
                .thenAnswer(invocation -> new MimeMessage(Session.getInstance(new Properties())));
        doAnswer(invocation -> {
            MimeMessage message = invocation.getArgument(0);
            message.saveChanges();
            return null;
        }).when(mailSender).send(any(MimeMessage.class));
    }

    // 테스트 이메일로 저장한 인증 이력과 사용자 정리
    @AfterEach
    void 테스트_기록_정리() {
        jdbcTemplate.update("DELETE FROM email_verifications WHERE email = ?", email);
        jdbcTemplate.update("DELETE FROM users WHERE email = ?", email);
    }

    // 인증 없는 발송과 확인 요청의 성공 응답 및 회원가입 토큰 반환 확인
    @Test
    @DisplayName("인증 없는 코드 발송과 확인 성공")
    void 인증_없는_코드_발송과_확인_성공() throws Exception {
        JSON_요청(SEND_PATH, """
                {"email":" %s ","purpose":"SIGNUP"}
                """.formatted(email.toUpperCase(Locale.ROOT)))
                .andExpect(status().isOk())
                .andExpect(content().json(SUCCESS_RESPONSE, JsonCompareMode.STRICT));

        확인_요청(발송된_코드())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.signupToken").value(matchesPattern("[A-Za-z0-9_-]{43}")))
                .andExpect(jsonPath("$.error").value(nullValue()));

        assertThat(emailVerificationService.isVerified(email)).isTrue();
    }

    // 이메일 형식과 회원가입 외 인증 목적의 필드별 검증 오류 확인
    @Test
    @DisplayName("잘못된 발송 요청의 필드별 검증 오류")
    void 잘못된_발송_요청의_필드별_검증_오류() throws Exception {
        JSON_요청(SEND_PATH, """
                {"email":"invalid-email","purpose":"PASSWORD_RESET"}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.email").value("올바른 이메일 주소를 입력해 주세요."))
                .andExpect(jsonPath("$.error.details.purpose").isString());

        verifyNoInteractions(mailSender);
    }

    // 6자리가 아닌 코드의 필드별 검증 오류 확인
    @Test
    @DisplayName("인증 코드 형식 오류의 필드별 안내")
    void 인증_코드_형식_오류의_필드별_안내() throws Exception {
        확인_요청("12345")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.code").value("인증 코드는 숫자 6자리여야 합니다."));
    }

    // 발송된 코드와 다른 6자리 번호의 불일치 응답 확인
    @Test
    @DisplayName("인증 코드 불일치 오류 응답")
    void 인증_코드_불일치_오류_응답() throws Exception {
        발송_요청().andExpect(status().isOk());
        String wrongCode = "000000".equals(발송된_코드()) ? "000001" : "000000";

        확인_요청(wrongCode)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("AUTH_VERIFICATION_CODE_MISMATCH"));
    }

    // 발송 성공 후 60초 이내의 재발송 요청 거부 확인
    @Test
    @DisplayName("대기시간 내 재발송 요청의 429 응답")
    void 대기시간_내_재발송_요청의_429_응답() throws Exception {
        발송_요청().andExpect(status().isOk());

        발송_요청()
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("AUTH_VERIFICATION_RESEND_TOO_SOON"));
    }

    // 이미 가입한 이메일의 발송 요청 거부 확인
    @Test
    @DisplayName("이미 가입한 이메일의 409 응답")
    void 이미_가입한_이메일의_409_응답() throws Exception {
        userRepository.saveAndFlush(new User(email, "test-password-hash", "테스트사용자", SENT_AT));

        발송_요청()
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("AUTH_EMAIL_ALREADY_REGISTERED"));

        verifyNoInteractions(mailSender);
    }

    // SMTP 실패 시 공통 서버 오류 응답과 내부 오류 정보 미노출 확인
    @Test
    @DisplayName("메일 발송 실패의 공통 500 응답")
    void 메일_발송_실패의_공통_500_응답() throws Exception {
        doThrow(new MailSendException("internal SMTP error")).when(mailSender).send(any(MimeMessage.class));

        발송_요청()
                .andExpect(status().isInternalServerError())
                .andExpect(content().json("""
                        {"success":false,"data":null,"error":{"code":"INTERNAL_SERVER_ERROR",
                        "message":"서버 오류가 발생했습니다.","details":null}}
                        """, JsonCompareMode.STRICT));
    }

    // Swagger 문서의 이메일 인증 POST 경로와 확인 성공 응답의 회원가입 토큰 예시 확인
    @Test
    @DisplayName("Swagger 문서의 이메일 인증 경로와 회원가입 토큰 예시 확인")
    void Swagger_문서의_이메일_인증_경로와_가입_토큰_예시_확인() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(jsonPath("$.paths['" + SEND_PATH + "'].post").exists())
                .andExpect(jsonPath("$.paths['" + CONFIRM_PATH
                        + "'].post.responses['200'].content['application/json'].example.data.signupToken").isString());
    }

    // 현재 테스트 이메일로 코드 발송 요청
    private ResultActions 발송_요청() throws Exception {
        return JSON_요청(SEND_PATH, """
                {"email":"%s","purpose":"SIGNUP"}
                """.formatted(email));
    }

    // 현재 테스트 이메일과 지정한 코드로 확인 요청
    private ResultActions 확인_요청(String code) throws Exception {
        return JSON_요청(CONFIRM_PATH, """
                {"email":"%s","purpose":"SIGNUP","code":"%s"}
                """.formatted(email, code));
    }

    // JSON 본문을 포함한 인증 API 요청 전송
    private ResultActions JSON_요청(String path, String body) throws Exception {
        return mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    // 메일의 일반 텍스트 본문에서 실제로 발송된 인증 코드 추출
    private String 발송된_코드() throws Exception {
        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender).send(captor.capture());
        // 로고를 포함한 related 파트의 첫 항목에서 일반 텍스트와 HTML을 묶은 alternative 파트 조회
        Multipart related = (Multipart) captor.getValue().getContent();
        Multipart alternative = (Multipart) related.getBodyPart(0).getContent();
        Matcher matcher = VERIFICATION_CODE.matcher(alternative.getBodyPart(0).getContent().toString());
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }
}
