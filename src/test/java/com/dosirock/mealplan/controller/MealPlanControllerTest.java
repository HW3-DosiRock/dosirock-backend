package com.dosirock.mealplan.controller;

import com.dosirock.auth.dto.LoginRequest;
import com.dosirock.auth.service.AuthService;
import com.dosirock.external.ai.exception.AiGenerationException.Reason;
import com.dosirock.external.ai.exception.AiGenerationException;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.inventory.domain.InventoryItem;
import com.dosirock.inventory.repository.InventoryItemRepository;
import com.dosirock.mealplan.MealPlanTestData;
import com.dosirock.mealplan.service.AiMealPlanGenerationService;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// 실제 인증 필터와 DB를 사용하는 주간 계획 HTTP 응답과 오류 및 Swagger 검증
@SpringBootTest(properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
@AutoConfigureMockMvc
class MealPlanControllerTest {

    private static final Instant NOW = Instant.parse("2026-11-20T02:00:00Z");
    private static final LocalDate TODAY = LocalDate.ofInstant(NOW, ZoneId.of("Asia/Seoul"));
    private static final String REQUEST = """
            {"priorityIngredientIds":[],"preferredIngredientIds":[],"includeSoup":true}
            """;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper mapper;
    @Autowired
    private AuthService authService;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private InventoryItemRepository inventoryRepository;
    @Autowired
    private PasswordEncoder encoder;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @MockitoBean
    private Clock clock;
    @MockitoBean
    private AiMealPlanGenerationService generation;

    private final List<Long> users = new ArrayList<>();
    private User user;
    private String authorization;

    // 실제 로그인으로 받은 토큰과 기본 재료만 보유한 계정 준비
    @BeforeEach
    void 사용자와_토큰_및_기본_재료_준비() {
        when(clock.instant()).thenReturn(NOW);
        user = 사용자();
        authorization = 토큰(user);
        var salt = ingredientRepository.findAll().stream()
                .filter(item -> item.getName().equals("소금")).findFirst().orElseThrow();
        inventoryRepository.saveAndFlush(new InventoryItem(user, salt));
        when(generation.generate(any())).thenAnswer(
                invocation -> MealPlanTestData.result(invocation.getArgument(0)));
        when(generation.regenerate(any(), any())).thenAnswer(
                invocation -> MealPlanTestData.regenerated(invocation.getArgument(0)));
        when(generation.generateDay(any())).thenAnswer(
                invocation -> MealPlanTestData.regeneratedDay(invocation.getArgument(0)));
    }

    // 이 클래스에서 생성한 사용자와 연결된 계획 및 이용 이력만 정리
    @AfterEach
    void 테스트_사용자_정리() {
        for (Long id : users) {
            jdbc.update("DELETE FROM users WHERE id = ?", id);
        }
    }

    // 실제 생성 201부터 저장본 조회, 확정과 반복 확정 200까지의 응답 계약 검증
    @Test
    @DisplayName("계획 없음과 생성 및 조회, 확정의 HTTP 응답")
    void 계획_없음과_생성_및_조회_확정의_HTTP_응답() throws Exception {
        mvc.perform(get("/api/meal-plans/current").header("Authorization", authorization))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("NONE"))
                .andExpect(jsonPath("$.data.plan").value(nullValue()))
                .andExpect(jsonPath("$.data.remainingDailyCount").value(15));
        String body = mvc.perform(post("/api/meal-plans").header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content(REQUEST))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.plan.days.length()").value(5))
                .andExpect(jsonPath("$.data.plan.days[0].totalCookMinutes").value(17))
                .andExpect(jsonPath("$.data.plan.days[0].soup.menuId").isNumber())
                .andExpect(jsonPath("$.data.plan.days[0].readySides.length()").value(1))
                .andExpect(jsonPath("$.data.remainingDailyCount").value(14))
                .andExpect(jsonPath("$.data.remainingWeeklyResuggestionCount").value(2))
                .andExpect(jsonPath("$.data.plan.days[0].remainingResuggestionCount").value(2))
                .andReturn().getResponse().getContentAsString();
        JsonNode created = mapper.readTree(body).path("data");
        long id = created.path("plan")
                .path("mealPlanId").asLong();
        String found = mvc.perform(get("/api/meal-plans/current").header("Authorization", authorization))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(mapper.readTree(found).path("data")).isEqualTo(created);
        assertThat(body).doesNotContain("\"steps\"", "\"shortages\"", "\"owned\"");
        for (int index = 0; index < 2; index++) {
            mvc.perform(post("/api/meal-plans/{id}/confirm", id).header("Authorization", authorization))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data").value(nullValue()));
        }
        mvc.perform(get("/api/meal-plans/current").header("Authorization", authorization))
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.remainingDailyCount").value(14));
        mvc.perform(post("/api/meal-plans").header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content(REQUEST))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("MEALPLAN_ALREADY_EXISTS"));
        mvc.perform(post("/api/meal-plans/{id}/confirm", id).header("Authorization", 토큰(사용자())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("MEALPLAN_NOT_FOUND"));
    }

    // AI 최종 실패의 공개 상태와 코드 및 제공자 정보 비노출 검증
    @ParameterizedTest
    @CsvSource({
            "TIMEOUT, 504, MEALPLAN_GENERATION_TIMEOUT",
            "VALIDATION_FAILED, 502, MEALPLAN_GENERATION_FAILED",
            "LOCAL_CAPACITY, 503, MEALPLAN_GENERATION_UNAVAILABLE",
            "CONFIGURATION, 500, INTERNAL_SERVER_ERROR"
    })
    @DisplayName("AI 실패의 HTTP 상태와 공개 오류 코드")
    void AI_실패의_HTTP_상태와_공개_오류_코드(Reason reason, int expectedStatus, String code) throws Exception {
        doThrow(new AiGenerationException(reason)).when(generation).generate(any());

        String body = mvc.perform(post("/api/meal-plans").header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content(REQUEST))
                .andExpect(status().is(expectedStatus))
                .andExpect(jsonPath("$.error.code").value(code))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("OpenAI", "OPENAI_API_KEY", "OPENAI_MODEL");
        mvc.perform(get("/api/meal-plans/current").header("Authorization", authorization))
                .andExpect(jsonPath("$.data.status").value("NONE"))
                .andExpect(jsonPath("$.data.remainingDailyCount").value(15));
    }

    // 필터 통과 후 AI 호출 중 종료된 세션의 저장 거부와 인증 헤더 검증
    @Test
    @DisplayName("AI 호출 중 종료된 세션의 401과 미저장")
    void AI_호출_중_종료된_세션의_401과_미저장() throws Exception {
        doAnswer(invocation -> {
            jdbc.update("DELETE FROM refresh_tokens WHERE user_id = ?", user.getId());
            return MealPlanTestData.result(invocation.getArgument(0));
        }).when(generation).generate(any());

        mvc.perform(post("/api/meal-plans").header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content(REQUEST))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer error=\"invalid_token\""))
                .andExpect(jsonPath("$.error.code").value("AUTH_ACCESS_TOKEN_INVALID"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM meal_plans WHERE user_id = ?", Integer.class, user.getId())).isZero();
    }

    // DTO 필수값과 요소 검증의 400 응답, 유료 호출 미실행 검증
    @ParameterizedTest
    @ValueSource(strings = {"{\"includeSoup\":false}",
            "{\"priorityIngredientIds\":[null],\"preferredIngredientIds\":[],\"includeSoup\":false}",
            "{\"priorityIngredientIds\":[0],\"preferredIngredientIds\":[],\"includeSoup\":false}"})
    @DisplayName("추천 조건 누락과 잘못된 요소의 400 거부")
    void 추천_조건_누락과_잘못된_요소의_400_거부(String body) throws Exception {
        mvc.perform(post("/api/meal-plans").header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
        verifyNoInteractions(generation);
    }

    // 중복 조건과 미등록 재료의 공개 오류 및 필드별 안내 검증
    @ParameterizedTest
    @ValueSource(strings = {"duplicate", "unknown"})
    @DisplayName("중복 조건의 400과 미등록 재료의 404 및 필드별 안내")
    void 중복_조건의_400과_미등록_재료의_404_및_필드별_안내(String fault) throws Exception {
        boolean duplicate = fault.equals("duplicate");
        String ids = duplicate ? "[1,1]" : "[9223372036854775807]";
        String body = "{\"priorityIngredientIds\":" + ids + ",\"preferredIngredientIds\":[],\"includeSoup\":false}";

        mvc.perform(post("/api/meal-plans").header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().is(duplicate ? 400 : 404))
                .andExpect(jsonPath("$.error.code").value(duplicate ? "VALIDATION_ERROR" : "INGREDIENT_NOT_FOUND"))
                .andExpect(jsonPath("$.error.details.priorityIngredientIds").isString());
        verifyNoInteractions(generation);
    }

    // 실제 API에서 일일 한도 오류와 초기화 시각의 JSON 형식 검증
    @Test
    @DisplayName("일일 한도의 429와 초기화 시각")
    void 일일_한도의_429와_초기화_시각() throws Exception {
        jdbc.update("INSERT INTO meal_plan_usage_counts (user_id, usage_date, scope, success_count) VALUES (?, DATE '2026-11-20', 'TOTAL', 15)", user.getId());

        mvc.perform(post("/api/meal-plans").header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content(REQUEST))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("MEALPLAN_DAILY_LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.error.message").value("오늘의 총 제안 횟수를 모두 사용했습니다. 내일 다시 이용해 주세요."))
                .andExpect(jsonPath("$.error.details.resetsAt").value("2026-11-20T15:00:00Z"));
        verifyNoInteractions(generation);
    }

    // 모든 실제 주간 계획 경로의 인증 없는 요청 거부
    @Test
    @DisplayName("조회와 생성 및 확정의 미인증 요청 거부")
    void 조회와_생성_및_확정의_미인증_요청_거부() throws Exception {
        mvc.perform(get("/api/meal-plans/current")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/meal-plans").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/meal-plans/1/confirm")).andExpect(status().isUnauthorized());
    }

    // 생성 성공 코드와 상태값, 오류와 응답 필드 및 인증 표시의 실제 OpenAPI 결과 검증
    @Test
    @DisplayName("주간 계획 Swagger의 성공과 오류 및 응답 스키마")
    void 주간_계획_Swagger의_성공과_오류_및_응답_스키마() throws Exception {
        String body = mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode docs = mapper.readTree(body);
        JsonNode create = docs.path("paths")
                .path("/api/meal-plans")
                .path("post");
        assertThat(create.path("security").isEmpty()).isFalse();
        for (String code : List.of("201", "400", "401", "404", "409", "429", "500", "502", "503", "504")) {
            assertThat(create.path("responses").has(code)).isTrue();
        }
        assertThat(docs.path("paths").has("/api/meal-plans/{mealPlanId}/confirm")).isTrue();
        JsonNode regenerate = docs.path("paths")
                .path("/api/meal-plans/{mealPlanId}/regenerate")
                .path("post");
        assertThat(regenerate.path("security").isEmpty()).isFalse();
        for (String code : List.of("200", "400", "401", "404", "409", "429", "500", "502", "503", "504")) {
            assertThat(regenerate.path("responses").has(code)).isTrue();
        }
        assertThat(body).contains("remainingWeeklyResuggestionCount", "remainingResuggestionCount",
                "MEALPLAN_CONCURRENTLY_MODIFIED", "MEALPLAN_ALREADY_CONFIRMED", "MEALPLAN_RESUGGESTION_LIMIT_EXCEEDED");
        assertThat(body).doesNotContain("\"GENERATING\"", "\"READY\"");
        // 주간 계획 응답에는 상세 조리 단계와 부족 재료 목록을 포함하지 않음
        for (String schemaName : List.of("CurrentMealPlanResponse", "MealPlanResponse", "DayPlan", "Menu", "MenuIngredient")) {
            JsonNode schema = docs.path("components")
                    .path("schemas")
                    .path(schemaName);
            assertThat(schema.isMissingNode()).as(schemaName).isFalse();
            assertThat(schema.toString()).doesNotContain("\"shortages\"", "\"steps\"");
        }
        assertThat(body).contains("remainingDailyCount", "resetsAt", "mealPlanId", "menuId", "readySides", "completed");
        assertThat(docs.path("components").path("schemas").path("DayPlan").path("properties").has("completed")).isTrue();
        // 조회와 생성, 두 다시 제안의 예시도 실제 요일별 완료 필드를 포함
        for (String path : List.of("/api/meal-plans/current", "/api/meal-plans",
                "/api/meal-plans/{mealPlanId}/regenerate", "/api/meal-plans/{mealPlanId}/days/{dayOfWeek}/regenerate")) {
            var operation = docs.path("paths").path(path).path(path.endsWith("current") ? "get" : "post");
            var examples = operation.path("responses").path(path.equals("/api/meal-plans") ? "201" : "200")
                    .path("content").path("application/json").path("examples");
            examples.forEach(example -> {
                var days = example.path("value").path("data").path("plan").path("days");
                days.forEach(dayPlan -> assertThat(dayPlan.has("completed")).isTrue());
            });
        }
        JsonNode day = docs.path("paths")
                .path("/api/meal-plans/{mealPlanId}/days/{dayOfWeek}/regenerate")
                .path("post");
        assertThat(day.has("requestBody")).isFalse();
        assertThat(day.path("security").isEmpty()).isFalse();
        for (String code : List.of("200", "400", "401", "404", "409", "429", "500", "502", "503", "504")) {
            assertThat(day.path("responses").has(code)).isTrue();
        }
        boolean foundWeekday = false;
        for (JsonNode parameter : day.path("parameters")) {
            if (parameter.path("name").asString().equals("dayOfWeek")) {
                foundWeekday = true;
                assertThat(parameter.path("schema").path("enum").toString())
                        .isEqualTo("[\"MONDAY\",\"TUESDAY\",\"WEDNESDAY\",\"THURSDAY\",\"FRIDAY\"]");
            }
        }
        assertThat(foundWeekday).isTrue();
    }

    // 로그인 가능한 테스트 사용자 생성과 정리 대상 추적
    @Test
    @DisplayName("주간 계획 다시 제안의 성공과 2회 제한 및 다른 사용자 거부")
    void 주간_계획_다시_제안의_성공과_2회_제한_및_다른_사용자_거부() throws Exception {
        long id = 계획_생성();
        mvc.perform(post("/api/meal-plans/{id}/regenerate", id).header("Authorization", 토큰(사용자()))
                        .contentType(MediaType.APPLICATION_JSON).content(REQUEST))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("MEALPLAN_NOT_FOUND"));
        for (int index = 0; index < 2; index++) {
            mvc.perform(post("/api/meal-plans/{id}/regenerate", id).header("Authorization", authorization)
                            .contentType(MediaType.APPLICATION_JSON).content(REQUEST))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.plan.mealPlanId").value(id))
                    .andExpect(jsonPath("$.data.remainingDailyCount").value(13 - index))
                    .andExpect(jsonPath("$.data.remainingWeeklyResuggestionCount").value(1 - index))
                    .andExpect(jsonPath("$.data.plan.days[0].remainingResuggestionCount").value(2));
        }
        mvc.perform(post("/api/meal-plans/{id}/regenerate", id).header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content(REQUEST))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("MEALPLAN_RESUGGESTION_LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.error.message").value("오늘은 주간 계획을 더 바꿀 수 없습니다. 내일 다시 이용해 주세요."))
                .andExpect(jsonPath("$.error.details.resetsAt").value("2026-11-20T15:00:00Z"));
    }

    // AI 실패 응답은 기존 계획과 남은 횟수를 변경하지 않음
    @ParameterizedTest
    @CsvSource({"TIMEOUT,504", "SERVER_ERROR,503", "VALIDATION_FAILED,502"})
    @DisplayName("다시 제안 AI 실패의 HTTP 응답과 원본 유지")
    void 다시_제안_AI_실패의_HTTP_응답과_원본_유지(Reason reason, int expected) throws Exception {
        long id = 계획_생성();
        String before = mvc.perform(get("/api/meal-plans/current").header("Authorization", authorization))
                .andReturn().getResponse().getContentAsString();
        doThrow(new AiGenerationException(reason)).when(generation).regenerate(any(), any());

        mvc.perform(post("/api/meal-plans/{id}/regenerate", id).header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content(REQUEST))
                .andExpect(status().is(expected));

        String after = mvc.perform(get("/api/meal-plans/current").header("Authorization", authorization))
                .andReturn().getResponse().getContentAsString();
        assertThat(mapper.readTree(after)).isEqualTo(mapper.readTree(before));
    }

    // 잘못된 입력과 인증 부재 및 확정 계획의 변경 거부 확인
    @Test
    @DisplayName("다시 제안의 인증과 입력 및 확정 상태 오류 응답")
    void 다시_제안의_인증과_입력_및_확정_상태_오류_응답() throws Exception {
        mvc.perform(post("/api/meal-plans/1/regenerate").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/meal-plans/wrong/regenerate").header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content(REQUEST))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("REQUEST_INVALID_FORMAT"));
        long id = 계획_생성();
        mvc.perform(post("/api/meal-plans/{id}/regenerate", id).header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"priorityIngredientIds\":null,\"preferredIngredientIds\":[],\"includeSoup\":false}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
        mvc.perform(post("/api/meal-plans/{id}/confirm", id).header("Authorization", authorization))
                .andExpect(status().isOk());
        mvc.perform(post("/api/meal-plans/{id}/regenerate", id).header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content(REQUEST))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("MEALPLAN_ALREADY_CONFIRMED"));
    }

    // 월~금 경로에서 선택한 요일만 변경하고 전체 계획과 남은 횟수 반환
    @ParameterizedTest
    @EnumSource(value = DayOfWeek.class, names = {"MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY"})
    @DisplayName("요일별 계획 다시 제안의 성공과 다른 요일 유지")
    void 요일별_계획_다시_제안의_성공과_다른_요일_유지(DayOfWeek dayOfWeek) throws Exception {
        long id = 계획_생성();
        String beforeBody = mvc.perform(get("/api/meal-plans/current").header("Authorization", authorization))
                .andReturn().getResponse().getContentAsString();
        JsonNode before = mapper.readTree(beforeBody).path("data").path("plan").path("days");

        String body = mvc.perform(post("/api/meal-plans/{id}/days/{day}/regenerate", id, dayOfWeek)
                        .header("Authorization", authorization))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.plan.days.length()").value(5))
                .andExpect(jsonPath("$.data.plan.mealPlanId").value(id))
                .andExpect(jsonPath("$.data.remainingDailyCount").value(13))
                .andExpect(jsonPath("$.data.remainingWeeklyResuggestionCount").value(2))
                .andReturn().getResponse().getContentAsString();
        JsonNode after = mapper.readTree(body).path("data").path("plan").path("days");
        for (int index = 0; index < 5; index++) {
            if (index == dayOfWeek.getValue() - 1) {
                assertThat(after.path(index).path("remainingResuggestionCount").asInt()).isEqualTo(1);
            } else {
                assertThat(after.path(index)).isEqualTo(before.path(index));
            }
        }
    }

    // 미인증과 잘못된 요일 문자열, 유효한 enum인 주말을 구분한 오류 확인
    @Test
    @DisplayName("요일별 요청의 인증과 요일 형식 및 주말 오류")
    void 요일별_요청의_인증과_요일_형식_및_주말_오류() throws Exception {
        mvc.perform(post("/api/meal-plans/1/days/MONDAY/regenerate")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/meal-plans/1/days/WRONG/regenerate").header("Authorization", authorization))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("REQUEST_INVALID_FORMAT"));
        for (String day : List.of("SATURDAY", "SUNDAY")) {
            mvc.perform(post("/api/meal-plans/1/days/{day}/regenerate", day).header("Authorization", authorization))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                    .andExpect(jsonPath("$.error.details.dayOfWeek").value("월요일부터 금요일까지 선택해 주세요."));
        }
        verifyNoInteractions(generation);
    }

    // 요일별 안내는 요청한 요일을 사용하고 다른 요일의 남은 횟수는 독립 유지
    @Test
    @DisplayName("요일별 횟수 소진의 429와 요일별 독립 집계")
    void 요일별_횟수_소진의_429와_요일별_독립_집계() throws Exception {
        long id = 계획_생성();
        for (int index = 0; index < 2; index++) {
            mvc.perform(post("/api/meal-plans/{id}/days/FRIDAY/regenerate", id).header("Authorization", authorization))
                    .andExpect(status().isOk());
        }
        mvc.perform(post("/api/meal-plans/{id}/days/FRIDAY/regenerate", id).header("Authorization", authorization))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("MEALPLAN_RESUGGESTION_LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.error.message").value("오늘은 금요일 메뉴를 더 바꿀 수 없습니다. 내일 다시 이용해 주세요."))
                .andExpect(jsonPath("$.error.details.resetsAt").value("2026-11-20T15:00:00Z"));
        mvc.perform(post("/api/meal-plans/{id}/days/MONDAY/regenerate", id).header("Authorization", authorization))
                .andExpect(status().isOk());
    }

    // 다른 사용자의 계획과 확정 계획은 기존 오류로 거부
    @Test
    @DisplayName("요일별 요청의 소유권과 확정 상태 오류")
    void 요일별_요청의_소유권과_확정_상태_오류() throws Exception {
        long id = 계획_생성();
        mvc.perform(post("/api/meal-plans/{id}/days/MONDAY/regenerate", id).header("Authorization", 토큰(사용자())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("MEALPLAN_NOT_FOUND"));
        mvc.perform(post("/api/meal-plans/{id}/confirm", id).header("Authorization", authorization))
                .andExpect(status().isOk());
        mvc.perform(post("/api/meal-plans/{id}/days/MONDAY/regenerate", id).header("Authorization", authorization))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("MEALPLAN_ALREADY_CONFIRMED"));
    }

    // 요일별 AI 실패도 기존 주간 계획과 이용 횟수를 변경하지 않음
    @ParameterizedTest
    @CsvSource({"TIMEOUT,504", "SERVER_ERROR,503", "VALIDATION_FAILED,502"})
    @DisplayName("요일별 AI 실패의 HTTP 응답과 기존 계획 유지")
    void 요일별_AI_실패의_HTTP_응답과_기존_계획_유지(Reason reason, int expected) throws Exception {
        long id = 계획_생성();
        String before = mvc.perform(get("/api/meal-plans/current").header("Authorization", authorization))
                .andReturn().getResponse().getContentAsString();
        doThrow(new AiGenerationException(reason)).when(generation).generateDay(any());

        mvc.perform(post("/api/meal-plans/{id}/days/MONDAY/regenerate", id).header("Authorization", authorization))
                .andExpect(status().is(expected));

        String after = mvc.perform(get("/api/meal-plans/current").header("Authorization", authorization))
                .andReturn().getResponse().getContentAsString();
        assertThat(mapper.readTree(after)).isEqualTo(mapper.readTree(before));
    }

    // 수량과 기본 재료의 부족량을 실제 저장 계획에서 조회하고 응답 필드 확인
    @Test
    @DisplayName("부족 재료의 관리 방식과 가격 및 구매 링크 HTTP 응답")
    void 부족_재료의_관리_방식과_가격_및_구매_링크_HTTP_응답() throws Exception {
        long id = 계획_생성();
        Long saltId = ingredientRepository.findAll().stream()
                .filter(ingredient -> ingredient.getName().equals("소금"))
                .findFirst().orElseThrow().getId();
        jdbc.update("""
                INSERT INTO meal_plan_menu_ingredients (meal_plan_menu_id, ingredient_id, quantity)
                SELECT menu.id, ?, 3 FROM meal_plan_menus menu
                JOIN meal_plan_days day ON day.id = menu.meal_plan_day_id
                WHERE day.meal_plan_id = ? AND day.weekday = 'MONDAY' AND menu.display_order = 0
                """, saltId, id);
        jdbc.update("DELETE FROM inventory_items WHERE user_id = ?", user.getId());

        mvc.perform(get("/api/meal-plans/{id}/shortages", id).header("Authorization", authorization))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.error").value(nullValue()))
                .andExpect(jsonPath("$.data.items.length()").value(4))
                .andExpect(jsonPath("$.data.items[?(@.name == '소금')].amount").value(hasItem(3)))
                .andExpect(jsonPath("$.data.items[?(@.name == '소금')].managementType").value(hasItem("PRESENCE")))
                .andExpect(jsonPath("$.data.items[?(@.name == '소금')].purchaseUrl")
                        .value(hasItem("https://link.coupang.com/a/iPFjst16ey")))
                .andExpect(jsonPath("$.data.items[?(@.name == '양파')].amount").value(hasItem(150)))
                .andExpect(jsonPath("$.data.items[?(@.name == '양파')].managementType").value(hasItem("QUANTITY")))
                .andExpect(jsonPath("$.data.items[?(@.name == '양파')].purchaseUrl")
                        .value(hasItem("https://link.coupang.com/a/iSBuV5gSrY")))
                .andExpect(jsonPath("$.data.costEstimationStatus").value("PARTIAL"))
                .andExpect(jsonPath("$.data.totalCost").isNumber())
                .andExpect(jsonPath("$.data.missingPriceIngredientIds.length()").value(2));
        mvc.perform(post("/api/meal-plans/{id}/confirm", id).header("Authorization", authorization))
                .andExpect(status().isOk());
        mvc.perform(get("/api/meal-plans/{id}/shortages", id).header("Authorization", authorization))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(4));
    }

    // 모든 필요 재료를 보유하면 빈 목록과 전체 산정된 0원을 반환하는지 확인
    @Test
    @DisplayName("부족 재료 없는 HTTP 응답의 빈 목록과 정상 0원")
    void 부족_재료_없는_HTTP_응답의_빈_목록과_정상_0원() throws Exception {
        long id = 계획_생성();
        for (String name : List.of("양파", "달걀", "김치")) {
            var ingredient = ingredientRepository.findAll().stream()
                    .filter(item -> item.getName().equals(name)).findFirst().orElseThrow();
            inventoryRepository.saveAndFlush(new InventoryItem(
                    user,
                    ingredient,
                    new BigDecimal("1000"),
                    TODAY.plusDays(7)
            ));
        }

        mvc.perform(get("/api/meal-plans/{id}/shortages", id).header("Authorization", authorization))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.totalCost").value(0))
                .andExpect(jsonPath("$.data.costEstimationStatus").value("COMPLETE"))
                .andExpect(jsonPath("$.data.missingPriceIngredientIds").isEmpty());
    }

    // 가격 초기값 변경은 이 테스트에서만 롤백하고 null 필드의 실제 JSON 포함 확인
    @Test
    @DisplayName("가격 전체 누락의 미산정 HTTP 응답과 null 필드")
    void 가격_전체_누락의_미산정_HTTP_응답과_null_필드() throws Exception {
        long id = 계획_생성();
        // 생성 API는 트랜잭션 밖에서 실행하고 가격 변경과 GET 검증만 롤백 대상에 포함
        new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
            transaction.setRollbackOnly();
            jdbc.update("""
                    DELETE FROM price_histories WHERE mapping_id IN (
                        SELECT mapping.id FROM price_mappings mapping JOIN ingredients ingredient
                        ON ingredient.id = mapping.ingredient_id WHERE ingredient.name IN ('양파', '달걀', '김치')
                    )
                    """);
            try {
                mvc.perform(get("/api/meal-plans/{id}/shortages", id).header("Authorization", authorization))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.items.length()").value(3))
                        .andExpect(jsonPath("$.data.costEstimationStatus").value("UNAVAILABLE"))
                        .andExpect(jsonPath("$.data.totalCost").value(0))
                        .andExpect(jsonPath("$.data.items[0].priceInfo.price").value(nullValue()))
                        .andExpect(jsonPath("$.data.items[0].priceInfo.baseQuantity").value(nullValue()))
                        .andExpect(jsonPath("$.data.items[0].priceInfo.unit").value(nullValue()))
                        .andExpect(jsonPath("$.data.items[0].priceInfo.surveyDate").value(nullValue()))
                        .andExpect(jsonPath("$.data.items[0].priceInfo.status").value("UNAVAILABLE"))
                        .andExpect(jsonPath("$.data.missingPriceIngredientIds.length()").value(3));
            } catch (Exception exception) {
                throw new AssertionError("부족 재료 HTTP 응답 검증 실패", exception);
            }
        });
    }

    // 소유권과 식별자 형식, 인증 부재와 종료된 세션의 기존 오류 응답 확인
    @Test
    @DisplayName("부족 재료 조회의 소유권과 식별자 및 인증 오류")
    void 부족_재료_조회의_소유권과_식별자_및_인증_오류() throws Exception {
        long id = 계획_생성();
        mvc.perform(get("/api/meal-plans/{id}/shortages", id))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_ACCESS_TOKEN_INVALID"));
        mvc.perform(get("/api/meal-plans/wrong/shortages").header("Authorization", authorization))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("REQUEST_INVALID_FORMAT"));
        mvc.perform(get("/api/meal-plans/{id}/shortages", Long.MAX_VALUE).header("Authorization", authorization))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("MEALPLAN_NOT_FOUND"));
        mvc.perform(get("/api/meal-plans/{id}/shortages", id).header("Authorization", 토큰(사용자())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("MEALPLAN_NOT_FOUND"));
        jdbc.update("DELETE FROM refresh_tokens WHERE user_id = ?", user.getId());
        mvc.perform(get("/api/meal-plans/{id}/shortages", id).header("Authorization", authorization))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_ACCESS_TOKEN_INVALID"));
    }

    // 부족 재료의 응답 필드와 구매 링크 예시, 요청 Item과 구분된 응답 스키마 확인
    @Test
    @DisplayName("부족 재료 Swagger의 경로와 응답 및 예시")
    void 부족_재료_Swagger의_경로와_응답_및_예시() throws Exception {
        String body = mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode docs = mapper.readTree(body);
        JsonNode operation = docs.path("paths")
                .path("/api/meal-plans/{mealPlanId}/shortages")
                .path("get");
        assertThat(operation.path("security").isEmpty()).isFalse();
        assertThat(operation.has("requestBody")).isFalse();
        for (String code : List.of("200", "400", "401", "404")) {
            assertThat(operation.path("responses").has(code)).isTrue();
        }
        JsonNode content = operation.path("responses")
                .path("200")
                .path("content")
                .path("application/json");
        assertThat(content.path("schema")
                .path("$ref").asString()).contains("MealPlanShortageResponse");
        assertThat(content.path("examples").size()).isEqualTo(4);
        for (var entry : content.path("examples").properties()) {
            JsonNode value = entry.getValue().path("value");
            JsonNode example = value.isTextual() ? mapper.readTree(value.asString()) : value;
            assertThat(example.path("success").asBoolean()).isTrue();
            JsonNode data = example.path("data");
            assertThat(data.has("costEstimationStatus")).isTrue();
            assertThat(data.has("missingPriceIngredientIds")).isTrue();
            for (JsonNode ingredient : data.path("items")) {
                if (ingredient.path("name").asString().equals("양파")) {
                    assertThat(ingredient.path("purchaseUrl").asString())
                            .isEqualTo("https://link.coupang.com/a/iSBuV5gSrY");
                }
            }
        }
        JsonNode schemas = docs.path("components")
                .path("schemas");
        JsonNode item = schemas.path("MealPlanShortageItem")
                .path("properties");
        for (String field : List.of("amount", "managementType", "menuNames", "priceInfo", "purchaseUrl")) {
            assertThat(item.has(field)).isTrue();
        }
        JsonNode requestItem = schemas.path("Item")
                .path("properties");
        assertThat(requestItem.has("quantity")).isTrue();
        assertThat(requestItem.has("priceInfo")).isFalse();
    }

    // 실제 HTTP 생성 응답에서 계획 ID 확보
    private long 계획_생성() throws Exception {
        String body = mvc.perform(post("/api/meal-plans").header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content(REQUEST))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).path("data").path("plan").path("mealPlanId").asLong();
    }

    // 로그인 가능한 테스트 사용자 생성과 정리 대상 추적
    private User 사용자() {
        User created = userRepository.saveAndFlush(new User(
                "mealplan-api-" + UUID.randomUUID() + "@example.com",
                encoder.encode("Dosirock12!"),
                "계획테스트",
                NOW
        ));
        users.add(created.getId());
        return created;
    }

    // 기존 로그인 기능을 통한 실제 Access 토큰 발급
    private String 토큰(User target) {
        return "Bearer " + authService.login(new LoginRequest(target.getEmail(), "Dosirock12!")).accessToken();
    }
}
