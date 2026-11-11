package com.dosirock.auth.controller;

import com.dosirock.auth.dto.TokenResponse;
import com.dosirock.auth.repository.RefreshTokenRepository;
import com.dosirock.global.config.JwtProperties;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// 실제 보안 필터와 DB를 사용한 로그인, 로그아웃, 세션 인증 및 Swagger 검증
// 로컬 Swagger 노출 설정과 관계없이 API 문서 및 UI 접근을 검증하기 위한 설정
@SpringBootTest(properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
@AutoConfigureMockMvc
class AuthControllerTest {

    private static final String LOGIN_PATH = "/api/auth/login";
    private static final String LOGOUT_PATH = "/api/auth/logout";
    private static final String REFRESH_PATH = "/api/auth/refresh";
    private static final String PASSWORD = "Dosirock12!";
    private static final Instant NOW = Instant.parse("2026-11-11T08:00:00Z");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtProperties jwtProperties;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    // 세션 만료 경계를 대기 없이 확인하기 위한 현재 시각
    @MockitoBean
    private Clock clock;
    // 실제 세션 조회를 유지하고 DB 장애 상황에서만 예외 발생
    @MockitoSpyBean
    private RefreshTokenRepository refreshTokenRepository;

    private String email;
    private User user;

    // 테스트별 독립된 가입 계정과 로그인 기준 시각 준비
    @BeforeEach
    void 로그인_계정과_시각_준비() {
        email = "auth-api-" + UUID.randomUUID() + "@example.com";
        when(clock.instant()).thenReturn(NOW);
        user = userRepository.saveAndFlush(new User(
                email, passwordEncoder.encode(PASSWORD), "돌멩이1", NOW.minusSeconds(60)
        ));
    }

    // 사용자 삭제와 FK 연쇄 삭제를 통한 해당 계정의 세션 정리
    @AfterEach
    void 테스트_데이터_정리() {
        jdbcTemplate.update("DELETE FROM users WHERE email = ?", email);
    }

    // 인증 헤더 없는 로그인과 이메일 정규화, 공통 응답 및 토큰 반환 확인
    @Test
    @DisplayName("인증 없는 로그인의 200 응답과 Access 토큰 및 Refresh 토큰 반환")
    void 인증_없는_로그인의_200_응답과_Access_토큰_및_Refresh_토큰_반환() throws Exception {
        로그인_요청(" " + email.toUpperCase(Locale.ROOT) + " ", PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.accessToken").isString())
                .andExpect(jsonPath("$.data.refreshToken").value(matchesPattern("[A-Za-z0-9_-]{43}")))
                .andExpect(jsonPath("$.error").hasJsonPath())
                .andExpect(jsonPath("$.error").value(nullValue()));

        assertThat(refreshTokenRepository.findByUserId(user.getId())).isPresent();
    }

    // 가입 여부를 구분하지 않는 동일한 401 본문과 기본 Bearer 헤더 확인
    @Test
    @DisplayName("미가입 이메일과 비밀번호 불일치의 동일한 로그인 실패 응답")
    void 미가입_이메일과_비밀번호_불일치의_동일한_로그인_실패_응답() throws Exception {
        for (String requestEmail : List.of("absent-" + email, email)) {
            로그인_요청(requestEmail, "Wrongpass12!")
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                    .andExpect(content().json("""
                            {"success":false,"data":null,"error":{"code":"AUTH_LOGIN_FAILED",
                            "message":"이메일 또는 비밀번호가 올바르지 않습니다.","details":null}}
                            """, JsonCompareMode.STRICT));
        }
    }

    // DTO 검증 실패의 400과 이메일 및 비밀번호별 안내 확인
    @Test
    @DisplayName("잘못된 로그인 입력의 필드별 400 응답")
    void 잘못된_로그인_입력의_필드별_400_응답() throws Exception {
        로그인_요청("invalid-email", "short")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.email").exists())
                .andExpect(jsonPath("$.error.details.password").value("비밀번호는 8자 이상 20자 이하여야 합니다."))
                .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE));
    }

    // 필수값 누락과 비밀번호 최대 길이 초과의 입력 오류 확인
    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"email\":\"stone@example.com\",\"password\":\"123456789012345678901\"}"})
    @DisplayName("로그인 필수값 누락과 비밀번호 길이 초과의 400 응답")
    void 로그인_필수값_누락과_비밀번호_길이_초과의_400_응답(String body) throws Exception {
        mockMvc.perform(post(LOGIN_PATH).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.password").exists());
    }

    // 파싱할 수 없는 로그인 JSON의 공통 형식 오류 확인
    @Test
    @DisplayName("잘못된 로그인 JSON의 400 응답")
    void 잘못된_로그인_JSON의_400_응답() throws Exception {
        mockMvc.perform(post(LOGIN_PATH).contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("REQUEST_INVALID_FORMAT"));
    }

    // 로그인으로 받은 토큰의 인증 성공과 로그아웃 후 Access 인증 및 Refresh 재발급 거부 확인
    @Test
    @DisplayName("정상 로그아웃의 200 응답과 세션 삭제 및 기존 토큰 사용 거부")
    void 정상_로그아웃의_200_응답과_세션_삭제_및_기존_토큰_사용_거부() throws Exception {
        TokenResponse tokens = 로그인();

        로그아웃_요청("Bearer " + tokens.accessToken())
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"success":true,"data":null,"error":null}
                        """, JsonCompareMode.STRICT));

        assertThat(refreshTokenRepository.findByUserId(user.getId())).isEmpty();
        assertThat(userRepository.existsByEmail(email)).isTrue();
        토큰_검증_실패_응답(로그아웃_요청("Bearer " + tokens.accessToken()));
        재발급_거부_응답(재발급_요청(tokens.refreshToken()));

        // 앞선 인증 정보가 다음 요청에 남지 않는지 확인
        mockMvc.perform(post(LOGOUT_PATH))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
    }

    // 토큰 미제출과 지원하지 않는 인증 방식의 공통 401 확인
    @Test
    @DisplayName("인증 없는 로그아웃의 401 공통 응답과 기본 Bearer 헤더")
    void 인증_없는_로그아웃의_401_공통_응답과_기본_Bearer_헤더() throws Exception {
        for (String authorization : List.of("", "Basic credentials")) {
            로그아웃_요청(authorization)
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                    .andExpect(jsonPath("$.error.code").value("AUTH_ACCESS_TOKEN_INVALID"));
        }
    }

    // 실제 보안 필터를 거친 형식 오류, 만료, 위조와 빈 Bearer 토큰 거부 확인
    @ParameterizedTest
    @ValueSource(strings = {"malformed", "expired", "forged", "empty"})
    @DisplayName("유효하지 않은 Access 토큰의 401 응답과 invalid_token 헤더")
    void 유효하지_않은_Access_토큰의_401_응답과_invalid_token_헤더(String situation) throws Exception {
        로그인();
        String token = switch (situation) {
            case "expired" -> 테스트_JWT(true, false);
            case "forged" -> 테스트_JWT(false, true);
            case "empty" -> "";
            default -> "not-a-jwt";
        };

        토큰_검증_실패_응답(로그아웃_요청("Bearer " + token));
        assertThat(refreshTokenRepository.findByUserId(user.getId())).isPresent();
    }

    // 새 로그인으로 교체된 세션의 Access 토큰 거부와 새 세션 유지 확인
    @Test
    @DisplayName("새 로그인 후 이전 Access 토큰 거부와 새 세션 인증")
    void 새_로그인_후_이전_Access_토큰_거부와_새_세션_인증() throws Exception {
        TokenResponse previous = 로그인();
        TokenResponse current = 로그인();

        토큰_검증_실패_응답(로그아웃_요청("Bearer " + previous.accessToken()));
        // Bearer 인증 방식은 대소문자를 구분하지 않는지 함께 확인
        로그아웃_요청("bearer " + current.accessToken()).andExpect(status().isOk());
    }

    // JWT는 유효하고 DB 세션만 만료되는 정확한 경계에서 인증 거부 확인
    @Test
    @DisplayName("세션 만료 시각부터 Access 토큰 인증 거부")
    void 세션_만료_시각부터_Access_토큰_인증_거부() throws Exception {
        TokenResponse tokens = 로그인();
        Instant expiresAt = refreshTokenRepository.findByUserId(user.getId()).orElseThrow().getExpiresAt();
        when(clock.instant()).thenReturn(expiresAt);

        토큰_검증_실패_응답(로그아웃_요청("Bearer " + tokens.accessToken()));
    }

    // DB 세션 만료 직전의 요청 허용과 정확한 비교 조건 확인
    @Test
    @DisplayName("세션 만료 직전의 Access 토큰 인증 허용")
    void 세션_만료_직전의_Access_토큰_인증_허용() throws Exception {
        TokenResponse tokens = 로그인();
        Instant expiresAt = refreshTokenRepository.findByUserId(user.getId()).orElseThrow().getExpiresAt();
        // PostgreSQL 시각 정밀도에 맞춰 만료 1마이크로초 전으로 설정
        when(clock.instant()).thenReturn(expiresAt.minusNanos(1_000));

        로그아웃_요청("Bearer " + tokens.accessToken()).andExpect(status().isOk());
    }

    // 사용자 삭제로 세션이 연쇄 삭제된 뒤 기존 JWT의 인증 거부 확인
    @Test
    @DisplayName("계정 삭제 후 기존 Access 토큰 인증 거부")
    void 계정_삭제_후_기존_Access_토큰_인증_거부() throws Exception {
        TokenResponse tokens = 로그인();
        jdbcTemplate.update("DELETE FROM users WHERE id = ?", user.getId());

        토큰_검증_실패_응답(로그아웃_요청("Bearer " + tokens.accessToken()));
    }

    // 필터의 DB 예외를 인증 실패와 구분하고 고정 500 응답으로 처리하는지 확인
    @Test
    @DisplayName("세션 조회 DB 장애의 500 공통 응답과 내부 메시지 미노출")
    void 세션_조회_DB_장애의_500_공통_응답과_내부_메시지_미노출() throws Exception {
        TokenResponse tokens = 로그인();
        doThrow(new DataAccessResourceFailureException("internal-session-db-detail"))
                .when(refreshTokenRepository).existsByUserIdAndSessionIdAndExpiresAtAfter(any(), any(), any());

        로그아웃_요청("Bearer " + tokens.accessToken())
                .andExpect(status().isInternalServerError())
                .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE))
                .andExpect(content().json("""
                        {"success":false,"data":null,"error":{"code":"INTERNAL_SERVER_ERROR",
                        "message":"서버 오류가 발생했습니다.","details":null}}
                        """, JsonCompareMode.STRICT));

        assertThat(refreshTokenRepository.findByUserId(user.getId())).isPresent();
    }

    // 잘못된 Access 토큰이 남아 있어도 기존 공개 API의 입력 검증과 로그인 진행 확인
    @Test
    @DisplayName("잘못된 Access 토큰을 첨부한 공개 API의 접근 유지")
    void 잘못된_Access_토큰을_첨부한_공개_API의_접근_유지() throws Exception {
        for (String path : List.of(
                "/api/auth/signup", "/api/auth/email-verifications", "/api/auth/email-verifications/confirm"
        )) {
            mockMvc.perform(post(path)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt")
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
        }

        mockMvc.perform(post(LOGIN_PATH)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(로그인_본문(email, PASSWORD)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/health").header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/v3/api-docs").header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/swagger-ui.html").header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
                .andExpect(status().is3xxRedirection());
        mockMvc.perform(get("/swagger-ui/index.html").header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
                .andExpect(status().isOk());
    }

    // 인증 요구, 요청 제약, 상태별 본문 예시와 인증 헤더 문서 확인
    @Test
    @DisplayName("Swagger 문서의 로그인과 로그아웃 인증 및 요청과 응답 예시")
    void Swagger_문서의_로그인과_로그아웃_인증_및_요청과_응답_예시() throws Exception {
        String login = "$.paths['" + LOGIN_PATH + "'].post";
        String logout = "$.paths['" + LOGOUT_PATH + "'].post";
        String loginResponses = login + ".responses";
        String logoutResponses = logout + ".responses";
        String loginSuccess = loginResponses + "['200'].content['application/json']";
        String loginBadRequest = loginResponses + "['400'].content['application/json']";
        String loginUnauthorized = loginResponses + "['401'].content['application/json']";
        String logoutSuccess = logoutResponses + "['200'].content['application/json']";
        String logoutUnauthorized = logoutResponses + "['401'].content['application/json']";
        String requestSchema = "$.components.schemas.LoginRequest";

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(login + ".summary").value("로그인"))
                .andExpect(jsonPath(login + ".security").doesNotExist())
                .andExpect(jsonPath(login + ".requestBody.required").value(true))
                .andExpect(jsonPath(login + ".requestBody.content['application/json'].schema['$ref']")
                        .value("#/components/schemas/LoginRequest"))
                .andExpect(jsonPath(loginResponses).value(aMapWithSize(3)))
                .andExpect(jsonPath(loginSuccess + ".schema['$ref']")
                        .value("#/components/schemas/CommonResponseTokenResponse"))
                .andExpect(jsonPath(loginSuccess + ".example.data.accessToken").isString())
                .andExpect(jsonPath(loginSuccess + ".example.data.refreshToken").isString())
                .andExpect(jsonPath(loginBadRequest + ".examples").value(aMapWithSize(2)))
                .andExpect(jsonPath(loginBadRequest + ".examples.VALIDATION_ERROR.value.error.code")
                        .value("VALIDATION_ERROR"))
                .andExpect(jsonPath(loginBadRequest + ".examples.REQUEST_INVALID_FORMAT.value.error.code")
                        .value("REQUEST_INVALID_FORMAT"))
                .andExpect(jsonPath(loginUnauthorized + ".examples.AUTH_LOGIN_FAILED.value.error.code")
                        .value("AUTH_LOGIN_FAILED"))
                .andExpect(jsonPath(loginResponses + "['401'].headers['WWW-Authenticate'].schema.example")
                        .value("Bearer"))
                .andExpect(jsonPath(requestSchema + ".required").value(containsInAnyOrder("email", "password")))
                .andExpect(jsonPath(requestSchema + ".properties.password.minLength").value(8))
                .andExpect(jsonPath(requestSchema + ".properties.password.maxLength").value(20))
                .andExpect(jsonPath("$.components.schemas.TokenResponse.properties.accessToken.example").isString())
                .andExpect(jsonPath("$.components.schemas.TokenResponse.properties.refreshToken.example").isString())
                .andExpect(jsonPath(logout + ".summary").value("로그아웃"))
                .andExpect(jsonPath(logout + ".security[0].bearerAuth").isArray())
                .andExpect(jsonPath(logout + ".requestBody").doesNotExist())
                .andExpect(jsonPath(logout + ".parameters").doesNotExist())
                .andExpect(jsonPath(logoutResponses).value(aMapWithSize(2)))
                .andExpect(jsonPath(logoutSuccess + ".example.data").hasJsonPath())
                .andExpect(jsonPath(logoutSuccess + ".example.data").value(nullValue()))
                .andExpect(jsonPath(logoutUnauthorized + ".examples.AUTH_ACCESS_TOKEN_INVALID.value.error.code")
                        .value("AUTH_ACCESS_TOKEN_INVALID"))
                .andExpect(jsonPath(logoutResponses + "['401'].headers['WWW-Authenticate'].schema.example")
                        .value("Bearer error=\"invalid_token\""));
    }

    // === 토큰 재발급 ===

    // 재발급 후에도 기존 Access 토큰과 새 Access 토큰이 같은 세션을 인증하는지 확인
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("토큰 재발급 후 기존 Access 토큰과 새 Access 토큰의 인증 유지")
    void 토큰_재발급_후_기존_Access_토큰과_새_Access_토큰의_인증_유지(boolean useNewAccessToken) throws Exception {
        TokenResponse first = 로그인();
        UUID sessionId = refreshTokenRepository.findByUserId(user.getId()).orElseThrow().getSessionId();

        TokenResponse renewed = 재발급(first.refreshToken());

        assertThat(renewed.refreshToken()).isNotEqualTo(first.refreshToken());
        assertThat(refreshTokenRepository.findByUserId(user.getId()).orElseThrow().getSessionId()).isEqualTo(sessionId);
        String accessToken = useNewAccessToken ? renewed.accessToken() : first.accessToken();
        로그아웃_요청("Bearer " + accessToken).andExpect(status().isOk());
    }

    // Refresh 토큰 누락, 빈 값, 길이와 문자 형식 오류의 필드별 안내 확인
    @ParameterizedTest
    @ValueSource(strings = {
            "{}", "{\"refreshToken\":null}", "{\"refreshToken\":\"\"}",
            "{\"refreshToken\":\"short\"}", "{\"refreshToken\":\"+AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA\"}"
    })
    @DisplayName("잘못된 재발급 요청의 필드별 400 응답")
    void 잘못된_재발급_요청의_필드별_400_응답(String body) throws Exception {
        mockMvc.perform(post(REFRESH_PATH).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.refreshToken").exists())
                .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE));
    }

    // 발급받은 토큰의 앞뒤 공백을 임의로 제거하지 않고 형식 오류로 거부하는지 확인
    @Test
    @DisplayName("앞뒤 공백이 포함된 Refresh 토큰의 400 응답")
    void 앞뒤_공백이_포함된_Refresh_토큰의_400_응답() throws Exception {
        TokenResponse first = 로그인();

        재발급_요청(" " + first.refreshToken() + " ")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.refreshToken").exists());
    }

    // 파싱할 수 없는 재발급 JSON의 공통 형식 오류 확인
    @Test
    @DisplayName("잘못된 재발급 JSON의 400 응답")
    void 잘못된_재발급_JSON의_400_응답() throws Exception {
        mockMvc.perform(post(REFRESH_PATH).contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("REQUEST_INVALID_FORMAT"));
    }

    // 교체된 이전 토큰과 미발급 토큰의 동일한 오류 응답 및 현재 세션 유지 확인
    @Test
    @DisplayName("이전 토큰과 미발급 토큰의 401 재발급 거부 및 현재 세션 유지")
    void 이전_토큰과_미발급_토큰의_401_재발급_거부_및_현재_세션_유지() throws Exception {
        TokenResponse first = 로그인();
        TokenResponse renewed = 재발급(first.refreshToken());

        재발급_거부_응답(재발급_요청(first.refreshToken()));
        재발급_거부_응답(재발급_요청("A".repeat(43)));
        로그아웃_요청("Bearer " + renewed.accessToken()).andExpect(status().isOk());
    }

    // 세션의 정확한 만료 시각에 공개 재발급 API도 거부되는지 확인
    @Test
    @DisplayName("만료된 Refresh 토큰의 401 재발급 거부")
    void 만료된_Refresh_토큰의_401_재발급_거부() throws Exception {
        TokenResponse first = 로그인();
        Instant expiresAt = refreshTokenRepository.findByUserId(user.getId()).orElseThrow().getExpiresAt();
        when(clock.instant()).thenReturn(expiresAt);

        재발급_거부_응답(재발급_요청(first.refreshToken()));
    }

    // 만료되거나 잘못된 Access 헤더가 있어도 Refresh 토큰만으로 재발급하는지 확인
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("잘못되거나 만료된 Access 토큰을 첨부한 재발급 성공")
    void 잘못되거나_만료된_Access_토큰을_첨부한_재발급_성공(boolean expired) throws Exception {
        TokenResponse first = 로그인();
        String accessToken = expired ? 테스트_JWT(true, false) : "not-a-jwt";

        mockMvc.perform(post(REFRESH_PATH)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"refreshToken":"%s"}
                                """.formatted(first.refreshToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isString())
                .andExpect(jsonPath("$.data.refreshToken").value(matchesPattern("[A-Za-z0-9_-]{43}")));
    }

    // 재발급 경로의 공개 접근 표시, 토큰 요청 스키마와 상태별 응답 예시 확인
    @Test
    @DisplayName("Swagger 문서의 공개 재발급 API와 요청 및 응답 예시")
    void Swagger_문서의_공개_재발급_API와_요청_및_응답_예시() throws Exception {
        String operation = "$.paths['" + REFRESH_PATH + "'].post";
        String responses = operation + ".responses";
        String success = responses + "['200'].content['application/json']";
        String badRequest = responses + "['400'].content['application/json']";
        String unauthorized = responses + "['401'].content['application/json']";
        String schema = "$.components.schemas.TokenRefreshRequest";

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(operation + ".summary").value("토큰 재발급"))
                .andExpect(jsonPath(operation + ".security").doesNotExist())
                .andExpect(jsonPath(operation + ".requestBody.required").value(true))
                .andExpect(jsonPath(operation + ".requestBody.content['application/json'].schema['$ref']")
                        .value("#/components/schemas/TokenRefreshRequest"))
                .andExpect(jsonPath(schema + ".required").value(containsInAnyOrder("refreshToken")))
                .andExpect(jsonPath(schema + ".properties.refreshToken.pattern").value("[A-Za-z0-9_-]{43}"))
                .andExpect(jsonPath(schema + ".properties.refreshToken.example")
                        .value(matchesPattern("[A-Za-z0-9_-]{43}")))
                .andExpect(jsonPath(responses).value(aMapWithSize(3)))
                .andExpect(jsonPath(success + ".schema['$ref']")
                        .value("#/components/schemas/CommonResponseTokenResponse"))
                .andExpect(jsonPath(success + ".example.data.accessToken").isString())
                .andExpect(jsonPath(success + ".example.data.refreshToken").isString())
                .andExpect(jsonPath(badRequest + ".examples").value(aMapWithSize(2)))
                .andExpect(jsonPath(badRequest + ".examples.VALIDATION_ERROR.value.error.code")
                        .value("VALIDATION_ERROR"))
                .andExpect(jsonPath(badRequest + ".examples.REQUEST_INVALID_FORMAT.value.error.code")
                        .value("REQUEST_INVALID_FORMAT"))
                .andExpect(jsonPath(unauthorized + ".examples.AUTH_REFRESH_TOKEN_INVALID.value.error.code")
                        .value("AUTH_REFRESH_TOKEN_INVALID"))
                .andExpect(jsonPath(responses + "['401'].headers['WWW-Authenticate'].schema.example").value("Bearer"));
    }

    // === 요청 및 응답 검증 보조 메서드 ===

    // 재발급 API의 공통 성공 응답 검증 후 반환된 토큰 추출
    private TokenResponse 재발급(String refreshToken) throws Exception {
        String response = 재발급_요청(refreshToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.accessToken").isString())
                .andExpect(jsonPath("$.data.refreshToken").isString())
                .andExpect(jsonPath("$.error").hasJsonPath())
                .andExpect(jsonPath("$.error").value(nullValue()))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.treeToValue(objectMapper.readTree(response).path("data"), TokenResponse.class);
    }

    // Refresh 토큰만 본문에 전달하고 Access 인증 헤더 없이 재발급 요청
    private ResultActions 재발급_요청(String refreshToken) throws Exception {
        return mockMvc.perform(post(REFRESH_PATH).contentType(MediaType.APPLICATION_JSON).content("""
                {"refreshToken":"%s"}
                """.formatted(refreshToken)));
    }

    // Refresh 토큰 오류의 401 공통 본문과 invalid_token이 없는 기본 Bearer 헤더 확인
    private void 재발급_거부_응답(ResultActions result) throws Exception {
        result.andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(content().json("""
                        {"success":false,"data":null,"error":{"code":"AUTH_REFRESH_TOKEN_INVALID",
                        "message":"로그인이 만료되었습니다. 다시 로그인해 주세요.","details":null}}
                        """, JsonCompareMode.STRICT));
    }

    // 정상 로그인 API 호출 후 실제 성공 응답에서 토큰 추출
    private TokenResponse 로그인() throws Exception {
        String response = 로그인_요청(email, PASSWORD)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.treeToValue(objectMapper.readTree(response).path("data"), TokenResponse.class);
    }

    // 지정한 이메일과 비밀번호의 로그인 API 호출
    private ResultActions 로그인_요청(String requestEmail, String password) throws Exception {
        return mockMvc.perform(post(LOGIN_PATH)
                .contentType(MediaType.APPLICATION_JSON).content(로그인_본문(requestEmail, password)));
    }

    // 실제 DTO와 동일한 필드명을 사용하는 JSON 로그인 요청 본문
    private String 로그인_본문(String requestEmail, String password) {
        return """
                {"email":"%s","password":"%s"}
                """.formatted(requestEmail, password);
    }

    // Authorization 헤더만 전달하고 본문 없이 로그아웃 요청
    private ResultActions 로그아웃_요청(String authorization) throws Exception {
        return mockMvc.perform(post(LOGOUT_PATH).header(HttpHeaders.AUTHORIZATION, authorization));
    }

    // 실패 원인과 무관한 공통 토큰 오류 및 invalid_token 헤더 확인
    private void 토큰_검증_실패_응답(ResultActions result) throws Exception {
        result.andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\""))
                .andExpect(content().json("""
                        {"success":false,"data":null,"error":{"code":"AUTH_ACCESS_TOKEN_INVALID",
                        "message":"인증이 필요합니다. 다시 로그인해 주세요.","details":null}}
                        """, JsonCompareMode.STRICT));
    }

    // 실제 서명키의 만료 토큰 또는 다른 키로 서명한 위조 토큰 준비
    private String 테스트_JWT(boolean expired, boolean forged) {
        UUID sessionId = refreshTokenRepository.findByUserId(user.getId()).orElseThrow().getSessionId();
        byte[] keyBytes = forged
                ? "forged-test-key-0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8)
                : Base64.getDecoder().decode(jwtProperties.secretBase64());
        Instant issuedAt = expired ? Instant.now().minusSeconds(120) : Instant.now();
        Instant expiresAt = expired ? issuedAt.plusSeconds(60) : issuedAt.plusSeconds(1800);
        return Jwts.builder()
                .subject(user.getId().toString())
                .claim("sid", sessionId.toString())
                .issuer(jwtProperties.issuer())
                .audience().add(jwtProperties.audience()).and()
                .issuedAt(Date.from(issuedAt))
                .expiration(Date.from(expiresAt))
                .signWith(Keys.hmacShaKeyFor(keyBytes), Jwts.SIG.HS256)
                .compact();
    }
}
