package com.dosirock.cooking.controller;

import com.dosirock.auth.dto.LoginRequest;
import com.dosirock.auth.service.AuthService;
import com.dosirock.cooking.service.CookingService;
import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// 실제 인증 필터와 세션을 거치는 완료 응답, 요청 형식 및 Swagger 계약 검증
@SpringBootTest(properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
@AutoConfigureMockMvc
class CookingControllerTest {

    private static final Instant NOW = Instant.parse("2026-11-18T02:00:00Z");
    private static final String PATH = "/api/meal-plans/{mealPlanId}/days/{dayOfWeek}/complete";
    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper mapper;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private AuthService authService;
    @Autowired
    private PasswordEncoder encoder;
    @Autowired
    private JdbcTemplate jdbc;
    @MockitoBean
    private CookingService service;
    @MockitoBean
    private Clock clock;

    private User user;
    private String authorization;

    // 기존 로그인으로 실제 인증 토큰과 세션 준비
    @BeforeEach
    void 사용자와_로그인_준비() {
        when(clock.instant()).thenReturn(NOW);
        user = userRepository.saveAndFlush(new User(
                "cooking-api-" + UUID.randomUUID() + "@example.com",
                encoder.encode("Dosirock12!"),
                "조리테스트",
                NOW
        ));
        authorization = "Bearer " + authService.login(new LoginRequest(user.getEmail(), "Dosirock12!")).accessToken();
    }

    // 테스트 계정과 연결된 로그인 세션 정리
    @AfterEach
    void 사용자_정리() {
        jdbc.update("DELETE FROM users WHERE id = ?", user.getId());
    }

    // 저장된 공통 JSON을 문자열 필드로 감싸거나 다시 인코딩하지 않고 반환
    @Test
    @DisplayName("완료 성공의 200과 공통 응답 원문 반환")
    void 완료_성공의_200과_공통_응답_원문_반환() throws Exception {
        UUID key = UUID.randomUUID();
        String body = """
                {"success":true,"data":{"cookingRecordId":1,"completedAt":"2026-11-18T02:00:00Z",
                "estimatedCost":13000,"estimationStatus":"PARTIAL","missingPriceIngredientIds":[5],
                "estimatedSavings":-1000},"error":null}
                """;
        when(service.complete(eq(user.getId()), any(), eq(1L), eq(DayOfWeek.MONDAY), eq(key)))
                .thenReturn(body);
        mvc.perform(post(PATH, 1, "MONDAY")
                        .header("Authorization", authorization)
                        .header("Idempotency-Key", key))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(content().string(body))
                .andExpect(jsonPath("$.data.estimatedSavings").value(-1000));
    }

    // 헤더 누락은 기존 재고 API와 같은 요청 형식 오류로 처리
    @Test
    @DisplayName("요청 키 누락의 공통 형식 오류")
    void 요청_키_누락의_공통_형식_오류() throws Exception {
        mvc.perform(post(PATH, 1, "MONDAY").header("Authorization", authorization))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("REQUEST_INVALID_FORMAT"));
        verify(service, never()).complete(any(), any(), any(), any(), any());
    }

    // UUID로 변환할 수 없는 요청 키는 완료 처리 전에 거부
    @ParameterizedTest
    @ValueSource(strings = {"", "not-uuid"})
    @DisplayName("잘못된 요청 키의 형식 오류")
    void 잘못된_요청_키의_형식_오류(String key) throws Exception {
        mvc.perform(post(PATH, 1, "MONDAY")
                        .header("Authorization", authorization)
                        .header("Idempotency-Key", key))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("REQUEST_INVALID_FORMAT"));
    }

    // 계획 ID와 요일 문자열의 변환 실패는 기존 공통 오류 재사용
    @ParameterizedTest
    @ValueSource(strings = {"/api/meal-plans/invalid/days/MONDAY/complete", "/api/meal-plans/1/days/UNKNOWN/complete"})
    @DisplayName("잘못된 경로 변수의 형식 오류")
    void 잘못된_경로_변수의_형식_오류(String path) throws Exception {
        mvc.perform(post(path)
                        .header("Authorization", authorization)
                        .header("Idempotency-Key", UUID.randomUUID()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("REQUEST_INVALID_FORMAT"));
    }

    // 서비스가 검증한 주말 요일 오류에 경로 변수 이름 안내 유지
    @Test
    @DisplayName("주말 요일의 검증 오류와 필드 안내")
    void 주말_요일의_검증_오류와_필드_안내() throws Exception {
        when(service.complete(any(), any(), any(), any(), any())).thenThrow(new BusinessException(
                ErrorCode.VALIDATION_ERROR,
                ErrorCode.VALIDATION_ERROR.getMessage(),
                Map.of("dayOfWeek", "월요일부터 금요일까지 선택해 주세요.")
        ));
        mvc.perform(post(PATH, 1, "SATURDAY")
                        .header("Authorization", authorization)
                        .header("Idempotency-Key", UUID.randomUUID()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.dayOfWeek").exists());
    }

    // 소유 계획 부재와 완료 조건 충돌은 기존 공통 오류 구조로 반환
    @ParameterizedTest
    @EnumSource(value = ErrorCode.class, names = {
            "MEALPLAN_NOT_FOUND", "MEALPLAN_WEEK_CHANGED", "COOKING_PLAN_NOT_CONFIRMED",
            "COOKING_ALREADY_COMPLETED", "IDEMPOTENCY_KEY_CONFLICT"
    })
    @DisplayName("완료 대상과 요청 키 오류의 상태 및 공통 응답")
    void 완료_대상과_요청_키_오류의_상태_및_공통_응답(ErrorCode error) throws Exception {
        when(service.complete(any(), any(), any(), any(), any())).thenThrow(new BusinessException(error));
        mvc.perform(post(PATH, 1, "MONDAY")
                        .header("Authorization", authorization)
                        .header("Idempotency-Key", UUID.randomUUID()))
                .andExpect(status().is(error.getStatus().value()))
                .andExpect(jsonPath("$.error.code").value(error.name()));
    }

    // 인증이 없으면 완료 처리 전에 거부하고 재로그인 헤더 제공
    @Test
    @DisplayName("미인증 완료 요청의 401과 인증 헤더")
    void 미인증_완료_요청의_401과_인증_헤더() throws Exception {
        mvc.perform(post(PATH, 1, "MONDAY").header("Idempotency-Key", UUID.randomUUID()))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists("WWW-Authenticate"));
        verify(service, never()).complete(any(), any(), any(), any(), any());
    }

    // 원문 응답 반환 방식과 별개로 실제 data 필드와 필수 헤더 및 오류 예시 문서 확인
    @Test
    @DisplayName("조리 완료 Swagger의 경로와 응답 스키마 및 예시")
    void 조리_완료_Swagger의_경로와_응답_스키마_및_예시() throws Exception {
        var body = mapper.readTree(mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        var operation = body.path("paths").path(PATH).path("post");
        assertThat(operation.path("security").isEmpty()).isFalse();
        assertThat(operation.path("parameters").toString()).contains("Idempotency-Key", "required", "MONDAY", "FRIDAY");
        assertThat(operation.path("responses").path("409").toString())
                .contains(
                        "COOKING_PLAN_NOT_CONFIRMED", "COOKING_ALREADY_COMPLETED",
                        "IDEMPOTENCY_KEY_CONFLICT", "MEALPLAN_WEEK_CHANGED"
                );
        var response = operation.path("responses").path("200").path("content").path("application/json");
        String schemaName = response.path("schema").path("$ref").asText().replace("#/components/schemas/", "");
        var schema = body.path("components").path("schemas").path(schemaName);
        assertThat(schema.path("properties").path("data").toString()).contains("CookingCompletionResponse");
        assertThat(body.path("components").path("schemas").path("CookingCompletionResponse").path("properties").toString())
                .contains(
                        "cookingRecordId", "completedAt", "estimatedCost",
                        "estimationStatus", "missingPriceIngredientIds", "estimatedSavings"
                );
        response.path("examples").forEach(example ->
                assertThat(example.path("value").path("data").has("cookingRecordId")).isTrue());
    }
}
