package com.dosirock.user.controller;

import com.dosirock.auth.dto.LoginRequest;
import com.dosirock.auth.dto.TokenResponse;
import com.dosirock.auth.repository.RefreshTokenRepository;
import com.dosirock.auth.service.AuthService;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// 실제 JWT 필터와 DB를 사용한 마이페이지 API의 인증, 입력 검증과 계정별 정보 변경 검증
@SpringBootTest(properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
@AutoConfigureMockMvc
class UserControllerTest {

    private static final String ME_PATH = "/api/users/me";
    private static final String PASSWORD_PATH = ME_PATH + "/password";
    private static final String COST_PATH = ME_PATH + "/dining-out-cost";
    private static final String SUMMARY_PATH = ME_PATH + "/summary";
    private static final String PASSWORD = "Dosirock12!";
    private static final String NEW_PASSWORD = "Changed123!";
    private static final Instant NOW = Instant.parse("2026-11-13T00:00:00Z");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private AuthService authService;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtProperties jwtProperties;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @MockitoBean
    private Clock clock;
    @MockitoSpyBean
    private RefreshTokenRepository refreshTokenRepository;

    private User user;
    private User otherUser;
    private TokenResponse tokens;
    private TokenResponse otherTokens;
    private UUID sessionId;
    // 테스트 시작 전 탈퇴 통계의 최대 id, 사용자와 연결되지 않은 통계에서 이보다 큰 id만 이번 테스트의 결과로 확인하고 정리
    private long withdrawalLogBaseline;

    // 다른 계정의 정보와 세션 유지까지 확인할 두 로그인 계정 준비
    @BeforeEach
    void 계정과_로그인_세션_준비() {
        when(clock.instant()).thenReturn(NOW);
        String passwordHash = passwordEncoder.encode(PASSWORD);
        user = userRepository.saveAndFlush(new User(
                "mypage-api-" + UUID.randomUUID() + "@example.com",
                passwordHash,
                "돌멩이1", NOW)
        );
        otherUser = userRepository.saveAndFlush(new User(
                "other-mypage-" + UUID.randomUUID() + "@example.com",
                passwordHash,
                "다른돌멩이",
                NOW)
        );
        tokens = authService.login(new LoginRequest(user.getEmail(), PASSWORD));
        otherTokens = authService.login(new LoginRequest(otherUser.getEmail(), PASSWORD));
        sessionId = refreshTokenRepository.findByUserId(user.getId()).orElseThrow().getSessionId();
        withdrawalLogBaseline = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(id), 0) FROM user_withdrawal_logs", Long.class);
    }

    // FK 연쇄 삭제로 테스트 계정과 로그인 세션, 이번 테스트가 만든 탈퇴 통계 정리
    @AfterEach
    void 테스트_계정과_세션_정리() {
        jdbcTemplate.update("DELETE FROM users WHERE id IN (?, ?)", user.getId(), otherUser.getId());
        jdbcTemplate.update("DELETE FROM user_withdrawal_logs WHERE id > ?", withdrawalLogBaseline);
    }

    // 인증한 계정의 공개 가능한 정보만 반환, 비밀번호 해시와 다른 사용자 정보 미노출 확인
    @Test
    @DisplayName("인증한 사용자의 내 정보와 기본 외식 기준 금액 조회")
    void 인증한_사용자의_내_정보와_기본_외식_기준_금액_조회() throws Exception {
        내_정보_조회(tokens.accessToken())
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"success":true,"data":{"email":"%s","nickname":"돌멩이1",
                        "diningOutCost":12000},"error":null}
                        """.formatted(user.getEmail()), JsonCompareMode.STRICT));
        다른_계정_유지_확인();
    }

    // 앞뒤 공백 제거 후 다른 사용자와 같은 닉네임 허용, 계정과 세션 유지 확인
    @Test
    @DisplayName("닉네임 공백 제거와 중복 허용 및 기존 로그인 유지")
    void 닉네임_공백_제거와_중복_허용_및_기존_로그인_유지() throws Exception {
        수정_요청(ME_PATH, "{\"nickname\":\" 다른돌멩이 \"}")
                .andExpect(status().isOk())
                .andExpect(content().json(
                        "{\"success\":true,\"data\":null,\"error\":null}",
                        JsonCompareMode.STRICT)
                );

        내_정보_조회(tokens.accessToken())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email").value(user.getEmail()))
                .andExpect(jsonPath("$.data.nickname").value("다른돌멩이"))
                .andExpect(jsonPath("$.data.diningOutCost").value(12000));
        assertThat(userRepository.findById(user.getId()).orElseThrow().getPasswordHash()).isEqualTo(user.getPasswordHash());
        assertThat(authService.refresh(tokens.refreshToken()).accessToken()).isNotBlank();
        다른_계정_유지_확인();
    }

    // 최소 금액과 최대 금액 저장, 같은 Access 토큰의 조회와 다른 계정 금액 유지 확인
    @ParameterizedTest
    @ValueSource(ints = {1000, 100000})
    @DisplayName("외식 기준 금액의 최소와 최대 금액 수정 및 조회")
    void 외식_기준_금액의_최소와_최대_금액_수정_및_조회(int cost) throws Exception {
        수정_요청(COST_PATH, "{\"diningOutCost\":" + cost + "}")
                .andExpect(status().isOk())
                .andExpect(content().json(
                        "{\"success\":true,\"data\":null,\"error\":null}",
                        JsonCompareMode.STRICT)
                );
        내_정보_조회(tokens.accessToken())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.diningOutCost").value(cost))
                .andExpect(jsonPath("$.data.nickname").value("돌멩이1"));
        다른_계정_유지_확인();
    }

    // 필수값, 길이와 허용 문자 위반에 대한 nickname 필드 오류 확인
    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"nickname\":null}", "{\"nickname\":\"돌\"}",
            "{\"nickname\":\"abcdefghijk\"}", "{\"nickname\":\"돌 멩이\"}", "{\"nickname\":\"돌멩이!\"}"})
    @DisplayName("잘못된 닉네임 입력의 400 응답과 기존 값 유지")
    void 잘못된_닉네임_입력의_400_응답과_기존_값_유지(String body) throws Exception {
        수정_요청(ME_PATH, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.nickname").isString());
        assertThat(userRepository.findById(user.getId())
                .orElseThrow().getNickname()).isEqualTo("돌멩이1");
    }

    // JSON 소수가 정수로 변환되어 통과하지 않는지와 필수값 및 범위 오류 확인
    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"diningOutCost\":null}", "{\"diningOutCost\":999}",
            "{\"diningOutCost\":100001}", "{\"diningOutCost\":12000.5}", "{\"diningOutCost\":12000.0}"})
    @DisplayName("외식 기준 금액 누락과 범위 초과 및 소수 입력 거부")
    void 외식_기준_금액_누락과_범위_초과_및_소수_입력_거부(String body) throws Exception {
        수정_요청(COST_PATH, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.diningOutCost").isString());
        assertThat(userRepository.findById(user.getId())
                .orElseThrow().getDiningOutCost()).isEqualTo(12000);
    }

    // 비밀번호 변경의 필수값과 길이 및 영문과 숫자 포함 조건을 HTTP 경계에서 확인
    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"currentPassword\":\"Dosirock12!\"}",
            "{\"currentPassword\":\"Dosirock12!\",\"newPassword\":\"short1\"}",
            "{\"currentPassword\":\"Dosirock12!\",\"newPassword\":\"abcdefgh\"}",
            "{\"currentPassword\":\"Dosirock12!\",\"newPassword\":\"12345678\"}"})
    @DisplayName("비밀번호 변경 요청의 필수값과 새 비밀번호 형식 오류 거부")
    void 비밀번호_변경_요청의_필수값과_새_비밀번호_형식_오류_거부(String body) throws Exception {
        수정_요청(PASSWORD_PATH, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.newPassword").isString());
        내_정보_조회(tokens.accessToken()).andExpect(status().isOk());
    }

    // JSON 파싱 오류는 입력 조건 위반과 다른 REQUEST_INVALID_FORMAT으로 처리하는지 확인
    @Test
    @DisplayName("잘못된 JSON과 금액 타입의 요청 형식 오류 응답")
    void 잘못된_JSON과_금액_타입의_요청_형식_오류_응답() throws Exception {
        for (String path : List.of(ME_PATH, PASSWORD_PATH, COST_PATH)) {
            수정_요청(path, "{")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("REQUEST_INVALID_FORMAT"));
        }
        수정_요청(COST_PATH, "{\"diningOutCost\":\"invalid\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("REQUEST_INVALID_FORMAT"));
    }

    // 현재 비밀번호 불일치 시 정확한 오류 코드와 계정 및 세션 유지 확인
    @Test
    @DisplayName("현재 비밀번호 불일치의 400 응답과 기존 상태 유지")
    void 현재_비밀번호_불일치의_400_응답과_기존_상태_유지() throws Exception {
        수정_요청(PASSWORD_PATH, 비밀번호_본문("Wrongpass12!", NEW_PASSWORD))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("AUTH_CURRENT_PASSWORD_MISMATCH"))
                .andExpect(jsonPath("$.error.message").value("현재 비밀번호가 일치하지 않습니다."))
                .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE));
        assertThat(userRepository.findById(user.getId())
                .orElseThrow().getPasswordHash()).isEqualTo(user.getPasswordHash());
        내_정보_조회(tokens.accessToken()).andExpect(status().isOk());
    }

    // 현재 비밀번호 재사용은 기존 오류 코드로 거부하고 같은 세션 유지 확인
    @Test
    @DisplayName("현재 비밀번호 재사용의 400 응답과 세션 유지")
    void 현재_비밀번호_재사용의_400_응답과_세션_유지() throws Exception {
        수정_요청(PASSWORD_PATH, 비밀번호_본문(PASSWORD, PASSWORD))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("AUTH_PASSWORD_SAME_AS_CURRENT"));
        내_정보_조회(tokens.accessToken()).andExpect(status().isOk());
    }

    // 비밀번호 변경 후 이전 비밀번호와 토큰 거부, 새 비밀번호 로그인 및 다른 계정 유지 확인
    @Test
    @DisplayName("비밀번호 변경 후 기존 토큰 거부와 새 비밀번호 로그인")
    void 비밀번호_변경_후_기존_토큰_거부와_새_비밀번호_로그인() throws Exception {
        수정_요청(PASSWORD_PATH, 비밀번호_본문(PASSWORD, NEW_PASSWORD))
                .andExpect(status().isOk())
                .andExpect(content().json(
                        "{\"success\":true,\"data\":null,\"error\":null}",
                        JsonCompareMode.STRICT)
                );
        내_정보_조회(tokens.accessToken())
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\""));
        mockMvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + tokens.refreshToken() + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_REFRESH_TOKEN_INVALID"))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
        로그인_요청(PASSWORD)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_LOGIN_FAILED"));
        String response = 로그인_요청(NEW_PASSWORD).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String newAccessToken = objectMapper.readTree(response)
                .path("data")
                .path("accessToken").asString();
        내_정보_조회(newAccessToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email").value(user.getEmail()))
                .andExpect(jsonPath("$.data.nickname").value("돌멩이1"))
                .andExpect(jsonPath("$.data.diningOutCost").value(12000));
        다른_계정_유지_확인();
    }

    // 탈퇴 성공 응답과 기존 Access 및 Refresh 토큰 거부, 같은 계정의 로그인 실패와 다른 계정 유지 확인
    @Test
    @DisplayName("탈퇴 후 기존 토큰 거부와 같은 계정 로그인 실패")
    void 탈퇴_후_기존_토큰_거부와_같은_계정_로그인_실패() throws Exception {
        탈퇴_요청(tokens.accessToken())
                .andExpect(status().isOk())
                .andExpect(content().json(
                        "{\"success\":true,\"data\":null,\"error\":null}",
                        JsonCompareMode.STRICT)
                );
        내_정보_조회(tokens.accessToken())
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\""));
        mockMvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + tokens.refreshToken() + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_REFRESH_TOKEN_INVALID"))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
        로그인_요청(PASSWORD)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_LOGIN_FAILED"));
        assertThat(userRepository.existsById(user.getId())).isFalse();
        assertThat(생성한_탈퇴_통계_수()).isEqualTo(1);
        다른_계정_유지_확인();
    }

    // 응답을 받지 못한 앱이 같은 토큰으로 다시 탈퇴를 요청하면 401을 반환하고 통계가 늘지 않는지 확인
    @Test
    @DisplayName("탈퇴 재요청의 401 응답과 탈퇴 통계 한 건")
    void 탈퇴_재요청의_401_응답과_탈퇴_통계_한_건() throws Exception {
        탈퇴_요청(tokens.accessToken()).andExpect(status().isOk());
        탈퇴_요청(tokens.accessToken())
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_ACCESS_TOKEN_INVALID"))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\""));
        assertThat(생성한_탈퇴_통계_수()).isEqualTo(1);
    }

    // 모든 마이페이지 API는 토큰 없이 접근할 때 기본 Bearer 인증 안내 반환 확인
    @Test
    @DisplayName("마이페이지 전체 API의 인증 없는 접근 거부")
    void 마이페이지_전체_API의_인증_없는_접근_거부() throws Exception {
        for (MockHttpServletRequestBuilder request : 마이페이지_요청_목록()) {
            mockMvc.perform(request)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("AUTH_ACCESS_TOKEN_INVALID"))
                    .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
        }
    }

    // 잘못된 JWT와 만료, 종료 및 새 로그인으로 교체된 세션의 접근 거부 확인
    @ParameterizedTest
    @ValueSource(strings = {"invalid", "expired", "ended", "replaced", "deleted"})
    @DisplayName("유효하지 않은 Access 토큰과 세션의 마이페이지 접근 거부")
    void 유효하지_않은_Access_토큰과_세션의_마이페이지_접근_거부(String state) throws Exception {
        String accessToken = tokens.accessToken();
        switch (state) {
            case "invalid" -> accessToken = "invalid-token";
            case "expired" -> accessToken = 만료된_Access_토큰();
            case "ended" -> authService.logout(user.getId(), sessionId);
            case "replaced" -> authService.login(new LoginRequest(user.getEmail(), PASSWORD));
            case "deleted" -> jdbcTemplate.update("DELETE FROM users WHERE id = ?", user.getId());
            default -> throw new IllegalArgumentException("지원하지 않는 테스트 상태");
        }
        for (MockHttpServletRequestBuilder request : 마이페이지_요청_목록()) {
            mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("AUTH_ACCESS_TOKEN_INVALID"))
                    .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\""));
        }
    }

    // 필터의 세션 조회 직후 세션을 삭제하여 서비스 재확인의 실제 401 경로와 인증 헤더 확인
    @Test
    @DisplayName("필터 인증 후 종료된 세션의 서비스 거부와 invalid_token 헤더")
    void 필터_인증_후_종료된_세션의_서비스_거부와_invalid_token_헤더() throws Exception {
        AtomicBoolean filterCheck = new AtomicBoolean(true);
        doAnswer(invocation -> {
            boolean exists = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) > 0 FROM refresh_tokens
                    WHERE user_id = ? AND session_id = ? AND expires_at > ?
                    """, Boolean.class, user.getId(), sessionId, java.sql.Timestamp.from(NOW));
            if (filterCheck.getAndSet(false)) {
                jdbcTemplate.update("DELETE FROM refresh_tokens WHERE user_id = ?", user.getId());
            }
            return exists;
        }).when(refreshTokenRepository).existsByUserIdAndSessionIdAndExpiresAtAfter(
                eq(user.getId()), eq(sessionId), any(Instant.class));

        수정_요청(PASSWORD_PATH, 비밀번호_본문(PASSWORD, NEW_PASSWORD))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_ACCESS_TOKEN_INVALID"))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\""));
        assertThat(filterCheck).isFalse();
        assertThat(userRepository.findById(user.getId())
                .orElseThrow().getPasswordHash()).isEqualTo(user.getPasswordHash());
    }

    // 완료 기록이 없으면 현재 대상 월과 횟수 및 금액 0 반환
    @Test
    @DisplayName("이번 달 완료 기록 없음의 정상 0원 요약")
    void 이번_달_완료_기록_없음의_정상_0원_요약() throws Exception {
        mockMvc.perform(get(SUMMARY_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(aMapWithSize(5)))
                .andExpect(jsonPath("$.data.month").value("2026-11"))
                .andExpect(jsonPath("$.data.completedCount").value(0))
                .andExpect(jsonPath("$.data.estimatedSavings").value(0))
                .andExpect(jsonPath("$.data.partialEstimationCount").value(0))
                .andExpect(jsonPath("$.data.unavailableEstimationCount").value(0));
    }

    // 다른 계정의 기록을 제외하고 설정 변경 뒤에도 완료 당시 금액과 음수 절약액 유지
    @Test
    @DisplayName("계정별 이번 달 요약과 외식 기준 금액 변경 후 저장 금액 유지")
    void 계정별_이번_달_요약과_외식_기준_금액_변경_후_저장_금액_유지() throws Exception {
        Long planId = 요약_계획(user);
        요약_기록(user, planId, DayOfWeek.MONDAY, "6000", "COMPLETE");
        요약_기록(user, planId, DayOfWeek.TUESDAY, "14000", "PARTIAL");
        요약_기록(user, planId, DayOfWeek.WEDNESDAY, "0", "UNAVAILABLE");
        요약_기록(otherUser, 요약_계획(otherUser), DayOfWeek.MONDAY, "1000", "COMPLETE");

        String before = mockMvc.perform(get(SUMMARY_PATH)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.completedCount").value(3))
                .andExpect(jsonPath("$.data.estimatedSavings").value(4000))
                .andExpect(jsonPath("$.data.partialEstimationCount").value(1))
                .andExpect(jsonPath("$.data.unavailableEstimationCount").value(1))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        수정_요청(COST_PATH, "{\"diningOutCost\":30000}").andExpect(status().isOk());
        mockMvc.perform(get(SUMMARY_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken()))
                .andExpect(status().isOk())
                .andExpect(content().json(before, JsonCompareMode.STRICT));
        mockMvc.perform(get(SUMMARY_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + otherTokens.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.completedCount").value(1))
                .andExpect(jsonPath("$.data.estimatedSavings").value(11000));
    }

    // 전부 미산정인 기록도 완료 횟수에 포함하며 정상적인 0원과 미산정 기록 수로 구분
    @Test
    @DisplayName("이번 달 전체 미산정의 0원과 완료 횟수 유지")
    void 이번_달_전체_미산정의_0원과_완료_횟수_유지() throws Exception {
        요약_기록(user, 요약_계획(user), DayOfWeek.MONDAY, "0", "UNAVAILABLE");
        mockMvc.perform(get(SUMMARY_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.completedCount").value(1))
                .andExpect(jsonPath("$.data.estimatedSavings").value(0))
                .andExpect(jsonPath("$.data.unavailableEstimationCount").value(1));
    }

    // 이번 달 요약의 인증과 응답 문서 검증
    @Test
    @DisplayName("이번 달 요약 Swagger의 인증과 응답 스키마 및 예시")
    void 이번_달_요약_Swagger의_인증과_응답_스키마_및_예시() throws Exception {
        String response = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        var document = objectMapper.readTree(response);
        var operation = document.path("paths").path(SUMMARY_PATH).path("get");
        assertThat(operation.path("security").get(0).has("bearerAuth")).isTrue();
        assertThat(operation.has("requestBody")).isFalse();
        assertThat(operation.path("responses").has("401")).isTrue();
        var success = operation.path("responses").path("200").path("content").path("application/json");
        assertThat(success.path("schema").path("$ref").asString()).contains("CookingSummaryResponse");
        var properties = document.path("components").path("schemas").path("CookingSummaryResponse").path("properties");
        assertThat(properties.size()).isEqualTo(5);
        assertThat(properties.has("month")).isTrue();
        assertThat(properties.has("completedCount")).isTrue();
        assertThat(properties.has("estimatedSavings")).isTrue();
        assertThat(properties.has("partialEstimationCount")).isTrue();
        assertThat(properties.has("unavailableEstimationCount")).isTrue();
        var emptyData = success.path("examples").path("완료 기록 없음").path("value").path("data");
        assertThat(emptyData.path("completedCount").asInt()).isZero();
    }

    // API별 인증 표시와 실제 요청 필드, 응답 및 오류 예시 확인
    @Test
    @DisplayName("Swagger의 마이페이지 경로와 인증 및 응답 예시")
    void Swagger의_마이페이지_경로와_인증_및_응답_예시() throws Exception {
        String response = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode document = objectMapper.readTree(response);
        for (String[] endpoint : new String[][]{{ME_PATH, "get"}, {ME_PATH, "patch"},
                {PASSWORD_PATH, "patch"}, {COST_PATH, "patch"}, {ME_PATH, "delete"}}) {
            JsonNode operation = document
                    .path("paths")
                    .path(endpoint[0])
                    .path(endpoint[1]);
            assertThat(operation.isMissingNode()).isFalse();
            assertThat(operation.path("security").get(0).has("bearerAuth")).isTrue();
            assertThat(operation.path("parameters").isEmpty()).isTrue();
            JsonNode responses = operation.path("responses");
            assertThat(responses.path("200").isMissingNode()).isFalse();
            assertThat(responses
                    .path("401")
                    .path("headers").has("WWW-Authenticate")).isTrue();
            assertThat(responses
                    .path("401")
                    .path("content")
                    .path("application/json")
                    .path("examples")
                    .path("AUTH_ACCESS_TOKEN_INVALID")
                    .path("value")
                    .path("error")
                    .path("code")
                    .asString()).isEqualTo("AUTH_ACCESS_TOKEN_INVALID");
            if (endpoint[1].equals("patch")) {
                assertThat(operation
                        .path("requestBody")
                        .path("required")
                        .asBoolean()).isTrue();
                JsonNode examples = responses
                        .path("400")
                        .path("content")
                        .path("application/json")
                        .path("examples");
                assertThat(examples.has("VALIDATION_ERROR")).isTrue();
                assertThat(examples.has("REQUEST_INVALID_FORMAT")).isTrue();
            } else if (endpoint[1].equals("delete")) {
                assertThat(operation.has("requestBody")).isFalse();
            }
        }
        JsonNode passwordExamples = document
                .path("paths")
                .path(PASSWORD_PATH)
                .path("patch")
                .path("responses")
                .path("400")
                .path("content")
                .path("application/json")
                .path("examples");
        assertThat(passwordExamples.has("AUTH_CURRENT_PASSWORD_MISMATCH")).isTrue();
        assertThat(passwordExamples.has("AUTH_PASSWORD_SAME_AS_CURRENT")).isTrue();
        assertThat(document
                .path("paths")
                .path(ME_PATH)
                .path("get")
                .path("responses")
                .path("200")
                .path("content")
                .path("application/json")
                .path("example")
                .path("data")
                .path("diningOutCost")
                .asInt()).isEqualTo(12000);
        assertThat(document.path("security").isMissingNode()).isTrue();
        assertThat(document
                .path("paths")
                .path("/api/health")
                .path("get").has("security")).isFalse();
        assertThat(document
                .path("paths")
                .path("/api/auth/login")
                .path("post").has("security")).isFalse();
    }

    // 내부 BigDecimal이 외부 문서에서는 정수로 표시되고 필수값과 범위 및 비밀번호 형식 유지 확인
    @Test
    @DisplayName("Swagger 요청 스키마의 필수값과 금액 정수 및 범위 표시")
    void Swagger_요청_스키마의_필수값과_금액_정수_및_범위_표시() throws Exception {
        String response = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode schemas = objectMapper.readTree(response)
                .path("components")
                .path("schemas");
        JsonNode costSchema = schemas.path("UserDiningOutCostUpdateRequest");
        assertThat(costSchema.path("required").toString()).contains("diningOutCost");
        JsonNode cost = costSchema
                .path("properties")
                .path("diningOutCost");
        assertThat(cost.path("type").asString()).isEqualTo("integer");
        assertThat(cost.path("minimum").asInt()).isEqualTo(1000);
        assertThat(cost.path("maximum").asInt()).isEqualTo(100000);
        JsonNode nickname = schemas
                .path("UserNicknameUpdateRequest")
                .path("properties")
                .path("nickname");
        assertThat(nickname.path("minLength").asInt()).isEqualTo(2);
        assertThat(nickname.path("maxLength").asInt()).isEqualTo(10);
        JsonNode password = schemas
                .path("UserPasswordChangeRequest")
                .path("properties")
                .path("newPassword");
        assertThat(password.path("format").asString()).isEqualTo("password");
        assertThat(password.path("minLength").asInt()).isEqualTo(8);
        assertThat(password.path("maxLength").asInt()).isEqualTo(20);
        assertThat(schemas
                .path("UserResponse")
                .path("properties")
                .size()).isEqualTo(3);
    }

    // 세션 검증용 Clock과 별개인 JJWT의 실제 시각을 기준으로 만료된 정상 서명 토큰 생성
    private String 만료된_Access_토큰() {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(user.getId().toString())
                .claim("sid", sessionId.toString())
                .issuer(jwtProperties.issuer())
                .audience().add(jwtProperties.audience()).and()
                .issuedAt(Date.from(now.minusSeconds(120)))
                .expiration(Date.from(now.minusSeconds(60)))
                .signWith(Keys.hmacShaKeyFor(Base64.getDecoder().decode(jwtProperties.secretBase64())), Jwts.SIG.HS256)
                .compact();
    }

    // 인증 정보에 해당하는 내 정보 조회 요청
    private ResultActions 내_정보_조회(String accessToken) throws Exception {
        return mockMvc.perform(get(ME_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken));
    }

    // 전달한 Access 토큰으로 요청 본문 없는 탈퇴 요청
    private ResultActions 탈퇴_요청(String accessToken) throws Exception {
        return mockMvc.perform(delete(ME_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken));
    }

    // 테스트 시작 후 생성한 탈퇴 통계 수 조회
    private long 생성한_탈퇴_통계_수() {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM user_withdrawal_logs WHERE id > ?", Long.class, withdrawalLogBaseline);
    }

    // 현재 계정의 Access 토큰과 JSON 본문으로 수정 요청
    private ResultActions 수정_요청(String path, String body) throws Exception {
        return mockMvc.perform(patch(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    // 비밀번호 변경이나 탈퇴 후 로그인 가능 여부 확인 요청
    private ResultActions 로그인_요청(String password) throws Exception {
        return mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + user.getEmail() + "\",\"password\":\"" + password + "\"}"));
    }

    // 필드별 오류와 성공 요청에 사용할 비밀번호 변경 JSON 생성
    private String 비밀번호_본문(String currentPassword, String newPassword) {
        return "{\"currentPassword\":\"" + currentPassword + "\",\"newPassword\":\"" + newPassword + "\"}";
    }

    // 마이페이지 API의 인증 오류 검증용 요청 목록
    private List<MockHttpServletRequestBuilder> 마이페이지_요청_목록() {
        return List.of(get(ME_PATH), get(SUMMARY_PATH),
                patch(ME_PATH).contentType(MediaType.APPLICATION_JSON).content("{\"nickname\":\"새돌멩이\"}"),
                patch(PASSWORD_PATH).contentType(MediaType.APPLICATION_JSON).content(비밀번호_본문(PASSWORD, NEW_PASSWORD)),
                patch(COST_PATH).contentType(MediaType.APPLICATION_JSON).content("{\"diningOutCost\":15000}"),
                delete(ME_PATH));
    }

    // 요약 조회 검증에 사용할 사용자 소유의 확정 계획 저장
    private Long 요약_계획(User target) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO meal_plans (user_id, week_start_date, status, include_soup, inventory_version)
                VALUES (?, '2026-11-09', 'CONFIRMED', false, 0) RETURNING id
                """, Long.class, target.getId());
    }

    // 요약 조회 검증용 완료 기록 저장
    private void 요약_기록(
            User target,
            Long planId,
            DayOfWeek weekday,
            String cost,
            String status
    ) {
        Long dayId = jdbcTemplate.queryForObject("""
                INSERT INTO meal_plan_days (meal_plan_id, weekday, type)
                VALUES (?, ?, 'ONE') RETURNING id
                """, Long.class, planId, weekday.name());
        BigDecimal amount = new BigDecimal(cost);
        BigDecimal savings = status.equals("UNAVAILABLE") ? null : new BigDecimal("12000").subtract(amount);
        jdbcTemplate.update("""
                INSERT INTO cooking_records
                (user_id, meal_plan_day_id, plan_date, completed_at, servings,
                 estimated_cost, estimation_status, dining_out_cost, estimated_savings)
                VALUES (?, ?, ?, ?, 1, ?, ?, 12000, ?)
                """,
                target.getId(),
                dayId,
                LocalDate.of(2026, 11, 9).plusDays(weekday.getValue() - 1),
                Timestamp.from(NOW),
                amount,
                status,
                savings
        );
    }

    // 다른 사용자의 정보와 비밀번호 및 로그인 세션 미변경 확인
    private void 다른_계정_유지_확인() throws Exception {
        내_정보_조회(otherTokens.accessToken())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(aMapWithSize(3)))
                .andExpect(jsonPath("$.data.email").value(otherUser.getEmail()))
                .andExpect(jsonPath("$.data.nickname").value("다른돌멩이"))
                .andExpect(jsonPath("$.data.diningOutCost").value(12000))
                .andExpect(jsonPath("$.error").value(nullValue()));
        assertThat(userRepository.findById(otherUser.getId())
                .orElseThrow().getPasswordHash()).isEqualTo(otherUser.getPasswordHash());
    }
}
