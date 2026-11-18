package com.dosirock.auth.controller;

import com.dosirock.auth.dto.TokenResponse;
import com.dosirock.global.exception.ErrorCode;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.Properties;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// 실제 보안 필터를 포함한 비밀번호 재설정 API와 이후 로그인 및 기존 토큰 거부 검증
@SpringBootTest(properties = {"spring.mail.username=sender@example.com", "springdoc.api-docs.enabled=true"})
@AutoConfigureMockMvc
class PasswordResetControllerTest {

    private static final String RESET_PATH = "/api/auth/password-reset";
    private static final String SEND_PATH = "/api/auth/email-verifications";
    private static final String CONFIRM_PATH = SEND_PATH + "/confirm";
    private static final String CURRENT_PASSWORD = "Current123!";
    private static final String NEW_PASSWORD = "Changed123!";
    private static final Instant NOW = Instant.parse("2026-11-12T00:00:00Z");
    private static final String SUCCESS_RESPONSE = """
            {"success":true,"data":null,"error":null}
            """;
    private static final Pattern VERIFICATION_CODE = Pattern.compile("인증번호: ([0-9]{6})");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    // 실제 SMTP 통신을 대신하는 발송기와 인증 코드 만료 경계 확인용 Clock
    @MockitoBean
    private JavaMailSender mailSender;
    @MockitoBean
    private Clock clock;

    private String email;

    // 테스트별 BCrypt 계정과 실제 코드 추출에 사용할 메일 메시지 준비
    @BeforeEach
    void 계정과_메일_발송_환경_준비() {
        email = "password-reset-api-" + UUID.randomUUID() + "@example.com";
        when(clock.instant()).thenReturn(NOW);
        userRepository.saveAndFlush(new User(
                email, passwordEncoder.encode(CURRENT_PASSWORD), "돌멩이1", NOW.minusSeconds(600)
        ));
        when(mailSender.createMimeMessage())
                .thenAnswer(invocation -> new MimeMessage(Session.getInstance(new Properties())));
        doAnswer(invocation -> {
            MimeMessage message = invocation.getArgument(0);
            message.saveChanges();
            return null;
        }).when(mailSender).send(any(MimeMessage.class));
    }

    // 테스트 이메일의 인증 이력과 계정 삭제, 사용자 FK로 로그인 세션 함께 정리
    @AfterEach
    void 테스트_기록_정리() {
        jdbcTemplate.update("DELETE FROM email_verifications WHERE email = ?", email);
        jdbcTemplate.update("DELETE FROM users WHERE email = ?", email);
    }

    // 발송과 확인 후 변경 성공, 기존 Access 및 Refresh 토큰 거부와 새 비밀번호 로그인 확인
    @Test
    @DisplayName("비밀번호 재설정 전체 흐름과 기존 토큰 거부 및 새 로그인")
    void 비밀번호_재설정_전체_흐름과_기존_토큰_거부_및_새_로그인() throws Exception {
        TokenResponse originalTokens = 로그인(CURRENT_PASSWORD);
        String code = 발송과_확인_완료();

        재설정_요청(code, NEW_PASSWORD)
                .andExpect(status().isOk())
                .andExpect(content().json(SUCCESS_RESPONSE, JsonCompareMode.STRICT));

        mockMvc.perform(post("/api/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + originalTokens.accessToken()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_ACCESS_TOKEN_INVALID"))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\""));
        JSON_요청("/api/auth/refresh", """
                {"refreshToken":"%s"}
                """.formatted(originalTokens.refreshToken()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_REFRESH_TOKEN_INVALID"));

        로그인_요청(CURRENT_PASSWORD)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_LOGIN_FAILED"));
        TokenResponse newTokens = 로그인(NEW_PASSWORD);
        assertThat(newTokens.accessToken()).isNotBlank();
        assertThat(newTokens.refreshToken()).isNotBlank();

        // 사용한 코드의 재요청은 거부하고 새 로그인 세션은 유지
        재설정_요청(code, NEW_PASSWORD)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("AUTH_VERIFICATION_NOT_FOUND"));
        mockMvc.perform(post("/api/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + newTokens.accessToken()))
                .andExpect(status().isOk());
    }

    // 잘못된 Access 토큰이 있어도 공개 재설정 경로의 JWT 필터 생략 확인
    @Test
    @DisplayName("잘못된 Access 토큰이 있는 비밀번호 재설정 요청 허용")
    void 잘못된_Access_토큰이_있는_비밀번호_재설정_요청_허용() throws Exception {
        String code = 발송과_확인_완료();

        mockMvc.perform(post(RESET_PATH)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid-access-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(재설정_요청_본문(code, NEW_PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(content().json(SUCCESS_RESPONSE, JsonCompareMode.STRICT));
    }

    // 형식 위반과 필수값 누락의 HTTP 400 및 요청 필드별 안내 확인
    @Test
    @DisplayName("재설정 요청의 입력 검증 오류와 필드별 안내")
    void 재설정_요청의_입력_검증_오류와_필드별_안내() throws Exception {
        JSON_요청(RESET_PATH, """
                {"email":"invalid-email","code":"12345","newPassword":"abcdefgh"}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.email").value("올바른 이메일 주소를 입력해 주세요."))
                .andExpect(jsonPath("$.error.details.code").value("인증 코드는 숫자 6자리여야 합니다."))
                .andExpect(jsonPath("$.error.details.newPassword").value("비밀번호에 영문과 숫자를 포함해 주세요."));

        JSON_요청(RESET_PATH, "{}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.email").value("이메일을 입력해 주세요."))
                .andExpect(jsonPath("$.error.details.code").value("인증 코드를 입력해 주세요."))
                .andExpect(jsonPath("$.error.details.newPassword").value("새 비밀번호를 입력해 주세요."));
        verifyNoInteractions(mailSender);
    }

    // 파싱할 수 없는 JSON의 공통 요청 형식 오류 응답 확인
    @Test
    @DisplayName("잘못된 재설정 JSON의 400 응답")
    void 잘못된_재설정_JSON의_400_응답() throws Exception {
        JSON_요청(RESET_PATH, "{")
                .andExpect(status().isBadRequest())
                .andExpect(content().json("""
                        {"success":false,"data":null,"error":{"code":"REQUEST_INVALID_FORMAT",
                        "message":"요청 형식이 올바르지 않습니다.","details":null}}
                        """, JsonCompareMode.STRICT));
    }

    // 실제 HTTP 불일치 오류 후 실패 횟수가 DB에 저장되는지 확인
    @Test
    @DisplayName("재설정 코드 불일치의 400 응답과 실패 횟수 저장")
    void 재설정_코드_불일치의_400_응답과_실패_횟수_저장() throws Exception {
        String code = 발송과_확인_완료();
        String wrongCode = "000000".equals(code) ? "000001" : "000000";

        재설정_요청(wrongCode, NEW_PASSWORD)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("AUTH_VERIFICATION_CODE_MISMATCH"));

        assertThat(jdbcTemplate.queryForObject("""
                SELECT attempt_count FROM email_verifications WHERE email = ? AND purpose = 'PASSWORD_RESET'
                ORDER BY created_at DESC, id DESC LIMIT 1
                """, Integer.class, email)).isEqualTo(1);
    }

    // 현재 비밀번호의 400 오류 후 같은 코드로 다른 비밀번호 변경 가능 확인
    @Test
    @DisplayName("현재 비밀번호 재사용의 400 응답과 재시도 성공")
    void 현재_비밀번호_재사용의_400_응답과_재시도_성공() throws Exception {
        String code = 발송과_확인_완료();

        재설정_요청(code, CURRENT_PASSWORD)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("AUTH_PASSWORD_SAME_AS_CURRENT"));
        재설정_요청(code, NEW_PASSWORD)
                .andExpect(status().isOk())
                .andExpect(content().json(SUCCESS_RESPONSE, JsonCompareMode.STRICT));
    }

    // 확인 API를 거치지 않은 코드의 대표 409 응답과 확인 후 변경 성공 확인
    @Test
    @DisplayName("인증 미완료의 409 응답과 코드 확인 후 변경 성공")
    void 인증_미완료의_409_응답과_코드_확인_후_변경_성공() throws Exception {
        String code = 코드_발송();

        재설정_요청(code, NEW_PASSWORD)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("AUTH_VERIFICATION_NOT_CONFIRMED"));
        코드_확인(code);
        재설정_요청(code, NEW_PASSWORD)
                .andExpect(status().isOk());
    }

    // 코드 확인 후에도 최초 발송 후 정확히 5분부터 HTTP 변경 요청 거부 확인
    @Test
    @DisplayName("최초 코드 만료 시각의 재설정 요청 거부")
    void 최초_코드_만료_시각의_재설정_요청_거부() throws Exception {
        String code = 발송과_확인_완료();
        when(clock.instant()).thenReturn(NOW.plusSeconds(300));

        재설정_요청(code, NEW_PASSWORD)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("AUTH_VERIFICATION_EXPIRED"));
    }

    // Swagger 경로와 공개 접근, 요청 스키마와 상태별 예시 및 실제 대표 오류 응답 대조
    @Test
    @DisplayName("Swagger 재설정 요청과 응답 문서 및 실제 응답 일치")
    void Swagger_재설정_요청과_응답_문서_및_실제_응답_일치() throws Exception {
        String operation = "$.paths['" + RESET_PATH + "'].post";
        String schema = "$.components.schemas.PasswordResetRequest";
        String responses = operation + ".responses";
        String success = responses + "['200'].content['application/json']";

        String response = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(jsonPath(operation + ".summary").value("비밀번호 재설정"))
                .andExpect(jsonPath(operation + ".security").doesNotExist())
                .andExpect(jsonPath(operation + ".requestBody.required").value(true))
                .andExpect(jsonPath(operation + ".requestBody.content['application/json'].schema['$ref']")
                        .value("#/components/schemas/PasswordResetRequest"))
                .andExpect(jsonPath(schema + ".required").value(containsInAnyOrder("email", "code", "newPassword")))
                .andExpect(jsonPath(schema + ".properties.code.pattern").value("[0-9]{6}"))
                .andExpect(jsonPath(schema + ".properties.code.example").value("012345"))
                .andExpect(jsonPath(schema + ".properties.newPassword.minLength").value(8))
                .andExpect(jsonPath(schema + ".properties.newPassword.maxLength").value(20))
                .andExpect(jsonPath(schema + ".properties.newPassword.format").value("password"))
                .andExpect(jsonPath(success + ".schema['$ref']").value("#/components/schemas/CommonResponseVoid"))
                .andReturn().getResponse().getContentAsString();

        JsonNode operationNode = objectMapper.readTree(response)
                .path("paths")
                .path(RESET_PATH)
                .path("post");
        JsonNode responseNodes = operationNode.path("responses");
        assertThat(responseNodes.size()).isEqualTo(3);
        assertThat(responseNodes.path("200").at("/content/application~1json/example"))
                .isEqualTo(objectMapper.readTree(SUCCESS_RESPONSE));
        assertThat(responseNodes.path("400").at("/content/application~1json/examples").size()).isEqualTo(4);
        assertThat(responseNodes.path("409").at("/content/application~1json/examples").size()).isEqualTo(4);

        for (ErrorCode code : new ErrorCode[]{
                ErrorCode.VALIDATION_ERROR, ErrorCode.REQUEST_INVALID_FORMAT,
                ErrorCode.AUTH_VERIFICATION_CODE_MISMATCH, ErrorCode.AUTH_PASSWORD_SAME_AS_CURRENT,
                ErrorCode.AUTH_VERIFICATION_NOT_FOUND, ErrorCode.AUTH_VERIFICATION_NOT_CONFIRMED,
                ErrorCode.AUTH_VERIFICATION_EXPIRED, ErrorCode.AUTH_VERIFICATION_ATTEMPT_LIMIT_REACHED
        }) {
            JsonNode example = responseNodes
                    .path(String.valueOf(code.getStatus().value()))
                    .at("/content/application~1json/examples")
                    .path(code.name())
                    .path("value");
            assertThat(example.path("success").asBoolean()).isFalse();
            assertThat(example.path("data").isNull()).isTrue();
            assertThat(example.at("/error/code").asString()).isEqualTo(code.name());
            assertThat(example.at("/error/message").asString()).isEqualTo(code.getMessage());
        }

        String actualError = 재설정_요청("012345", "abcdefgh")
                .andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();
        assertThat(responseNodes.path("400").at("/content/application~1json/examples/VALIDATION_ERROR/value"))
                .isEqualTo(objectMapper.readTree(actualError));
    }

    // 실제 발송과 확인 API를 거친 비밀번호 재설정 코드 준비
    private String 발송과_확인_완료() throws Exception {
        String code = 코드_발송();
        코드_확인(code);
        return code;
    }

    // 발송 API 성공 후 로고 메일의 일반 텍스트 본문에서 인증 코드 추출
    private String 코드_발송() throws Exception {
        JSON_요청(SEND_PATH, """
                {"email":"%s","purpose":"PASSWORD_RESET"}
                """.formatted(email))
                .andExpect(status().isOk())
                .andExpect(content().json(SUCCESS_RESPONSE, JsonCompareMode.STRICT));

        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender).send(captor.capture());
        Multipart related = (Multipart) captor.getValue().getContent();
        Multipart alternative = (Multipart) related.getBodyPart(0).getContent();
        Matcher matcher = VERIFICATION_CODE.matcher(alternative.getBodyPart(0).getContent().toString());
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    // 확인 API의 재설정 성공 응답에 회원가입 토큰이 없는지 확인
    private void 코드_확인(String code) throws Exception {
        JSON_요청(CONFIRM_PATH, """
                {"email":"%s","purpose":"PASSWORD_RESET","code":"%s"}
                """.formatted(email, code))
                .andExpect(status().isOk())
                .andExpect(content().json(SUCCESS_RESPONSE, JsonCompareMode.STRICT));
    }

    // 지정한 비밀번호로 로그인 API 호출과 실제 토큰 응답 추출
    private TokenResponse 로그인(String password) throws Exception {
        String response = 로그인_요청(password)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        TokenResponse tokens = objectMapper.treeToValue(
                objectMapper.readTree(response).path("data"), TokenResponse.class
        );
        assertThat(tokens).isNotNull();
        return tokens;
    }

    // 현재 테스트 이메일과 지정한 비밀번호의 로그인 요청
    private ResultActions 로그인_요청(String password) throws Exception {
        return JSON_요청("/api/auth/login", """
                {"email":"%s","password":"%s"}
                """.formatted(email, password));
    }

    // 현재 테스트 이메일로 비밀번호 재설정 API 요청
    private ResultActions 재설정_요청(String code, String newPassword) throws Exception {
        return JSON_요청(RESET_PATH, 재설정_요청_본문(code, newPassword));
    }

    // 실제 요청 필드명과 문자열 코드를 포함한 재설정 JSON 본문 생성
    private String 재설정_요청_본문(String code, String newPassword) {
        return """
                {"email":"%s","code":"%s","newPassword":"%s"}
                """.formatted(email, code, newPassword);
    }

    // JSON 본문을 포함한 공개 API 요청
    private ResultActions JSON_요청(String path, String body) throws Exception {
        return mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body));
    }
}
