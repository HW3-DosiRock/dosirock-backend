package com.dosirock.recipe.controller;

import com.dosirock.auth.dto.LoginRequest;
import com.dosirock.auth.service.AuthService;
import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.price.domain.CostEstimationStatus;
import com.dosirock.recipe.dto.RecipeResponse;
import com.dosirock.recipe.service.RecipeService;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// 실제 인증 필터와 PostgreSQL 세션을 사용하는 상세 레시피 응답과 오류 및 Swagger 검증
@SpringBootTest(properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
@AutoConfigureMockMvc
class RecipeControllerTest {

    private static final Instant NOW = Instant.parse("2026-11-21T02:00:00Z");
    private static final String PATH = "/api/meal-plans/menus/{menuId}/recipe";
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
    private RecipeService service;
    @MockitoBean
    private Clock clock;

    private User user;
    private String authorization;

    // 기존 로그인 기능으로 실제 세션과 Access 토큰 준비
    @BeforeEach
    void 사용자와_로그인_토큰_준비() {
        when(clock.instant()).thenReturn(NOW);
        user = userRepository.saveAndFlush(new User(
                "recipe-api-" + UUID.randomUUID() + "@example.com",
                encoder.encode("Dosirock12!"),
                "레시피테스트",
                NOW
        ));
        authorization = "Bearer " + authService.login(new LoginRequest(user.getEmail(), "Dosirock12!")).accessToken();
    }

    // 사용자 삭제로 해당 테스트의 세션 정리
    @AfterEach
    void 사용자와_세션_정리() {
        jdbc.update("DELETE FROM users WHERE id = ?", user.getId());
    }

    // 신규 생성과 저장본은 같은 응답 구조를 사용하고 HTTP 상태만 구분
    @Test
    @DisplayName("최초 생성 201과 저장본 200 및 상세 응답 필드")
    void 최초_생성_201과_저장본_200_및_상세_응답_필드() throws Exception {
        var response = 응답();
        when(service.getOrCreate(eq(user.getId()), any(), eq(1L)))
                .thenReturn(
                        new RecipeService.RecipeResult(response, true),
                        new RecipeService.RecipeResult(response, false)
                );

        String first = mvc.perform(post(PATH, 1).header("Authorization", authorization))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.menuId").value(1))
                .andExpect(jsonPath("$.data.ingredients[0].managementType").value("PRESENCE"))
                .andExpect(jsonPath("$.data.ingredients[0].quantity").value(1))
                .andExpect(jsonPath("$.data.ingredients[0].measurementHint").value("약 0.2작은술(1g)"))
                .andExpect(jsonPath("$.data.steps[0].stepNumber").value(1))
                .andExpect(jsonPath("$.data.estimatedCost").value(100))
                .andExpect(jsonPath("$.data.estimationStatus").value("COMPLETE"))
                .andExpect(jsonPath("$.data.missingPriceIngredientIds").isEmpty())
                .andReturn().getResponse().getContentAsString();
        String saved = mvc.perform(post(PATH, 1).header("Authorization", authorization))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(mapper.readTree(saved)).isEqualTo(mapper.readTree(first));
    }

    // Service에서 판정한 소유권과 생성 오류를 공통 응답 형식으로 반환
    @ParameterizedTest
    @EnumSource(value = ErrorCode.class, names = {
            "MEALPLAN_MENU_NOT_FOUND", "RECIPE_GENERATION_IN_PROGRESS", "RECIPE_GENERATION_FAILED",
            "RECIPE_GENERATION_UNAVAILABLE", "RECIPE_GENERATION_TIMEOUT", "INTERNAL_SERVER_ERROR"
    })
    @DisplayName("상세 레시피 공개 오류의 상태와 응답 형식")
    void 상세_레시피_공개_오류의_상태와_응답_형식(ErrorCode code) throws Exception {
        when(service.getOrCreate(eq(user.getId()), any(), eq(1L))).thenThrow(new BusinessException(code));

        mvc.perform(post(PATH, 1).header("Authorization", authorization))
                .andExpect(status().is(code.getStatus().value()))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value(code.name()))
                .andExpect(jsonPath("$.error.message").value(code.getMessage()));
    }

    // 숫자로 변환할 수 없는 메뉴 ID는 기존 요청 형식 오류 적용
    @Test
    @DisplayName("잘못된 메뉴 식별자 형식의 400 응답")
    void 잘못된_메뉴_식별자_형식의_400_응답() throws Exception {
        mvc.perform(post(PATH, "invalid").header("Authorization", authorization))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("REQUEST_INVALID_FORMAT"));
        verify(service, never()).getOrCreate(any(), any(), any());
    }

    // 토큰이 없거나 로그인 세션이 종료된 요청은 생성 Service에 전달하지 않음
    @Test
    @DisplayName("미인증과 종료된 세션의 401 응답 및 인증 헤더")
    void 미인증과_종료된_세션의_401_응답_및_인증_헤더() throws Exception {
        mvc.perform(post(PATH, 1))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists("WWW-Authenticate"));
        jdbc.update("DELETE FROM refresh_tokens WHERE user_id = ?", user.getId());
        mvc.perform(post(PATH, 1).header("Authorization", authorization))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists("WWW-Authenticate"));
        verify(service, never()).getOrCreate(any(), any(), any());
    }

    // 실제 생성된 Swagger에서 인증과 요청 본문 부재, 상태별 예시 및 상세 응답 형식 검증
    @Test
    @DisplayName("레시피 Swagger의 경로와 인증 및 응답 예시")
    void 레시피_Swagger의_경로와_인증_및_응답_예시() throws Exception {
        String body = mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode docs = mapper.readTree(body);
        JsonNode operation = docs.path("paths")
                .path("/api/meal-plans/menus/{menuId}/recipe")
                .path("post");
        assertThat(operation.has("requestBody")).isFalse();
        assertThat(operation.path("security").isEmpty()).isFalse();
        for (String code : List.of("200", "201", "400", "401", "404", "409", "500", "502", "503", "504")) {
            JsonNode response = operation.path("responses").path(code);
            assertThat(response.isMissingNode()).as("HTTP %s Swagger 응답", code).isFalse();
            JsonNode content = response.path("content").path("application/json");
            assertThat(content.path("examples").isEmpty()).isFalse();
            for (var entry : content.path("examples").properties()) {
                JsonNode value = entry.getValue().path("value");
                JsonNode example = value.isTextual() ? mapper.readTree(value.asString()) : value;
                if (code.equals("200") || code.equals("201")) {
                    assertThat(content.path("schema").path("$ref").asString()).contains("RecipeResponse");
                    assertThat(example.path("data").has("ingredients")).isTrue();
                    assertThat(example.path("data").has("steps")).isTrue();
                } else {
                    ErrorCode error = ErrorCode.valueOf(example.path("error").path("code").asString());
                    assertThat(error.getStatus().value()).isEqualTo(Integer.parseInt(code));
                    assertThat(example.path("error").path("message").asString()).isEqualTo(error.getMessage());
                }
            }
        }
        JsonNode schemas = docs.path("components").path("schemas");
        JsonNode ingredient = schemas.path("RecipeIngredient").path("properties");
        for (String field : List.of(
                "quantity",
                "unit",
                "managementType",
                "availableQuantity",
                "shortageQuantity",
                "measurementHint")
        ) {
            assertThat(ingredient.has(field)).isTrue();
        }
        assertThat(schemas
                .path("RecipeStepResponse")
                .path("properties")
                .has("ingredientIds")).isTrue();
    }

    // HTTP 필드 검증에 사용할 기준 수량과 계량 안내 응답
    private RecipeResponse 응답() {
        return new RecipeResponse(
                1L,
                "달걀국",
                List.of(
                        new RecipeResponse.Ingredient(
                                45L,
                                "소금",
                                IngredientManagementType.PRESENCE,
                                BigDecimal.ONE,
                                "g",
                                BigDecimal.ONE,
                                BigDecimal.ZERO,
                                "약 0.2작은술(1g)"
                        ),
                        new RecipeResponse.Ingredient(
                                39L,
                                "달걀",
                                IngredientManagementType.QUANTITY,
                                BigDecimal.ONE,
                                "개",
                                BigDecimal.ONE,
                                BigDecimal.ZERO,
                                null
                        )
                ),
                List.of(
                        new RecipeResponse.Step(1, "달걀과 양념을 넣어 익힌다.", List.of(39L, 45L))
                ),
                new BigDecimal("100"),
                CostEstimationStatus.COMPLETE,
                List.of()
        );
    }
}
