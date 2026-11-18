package com.dosirock.inventory.controller;

import com.dosirock.auth.dto.LoginRequest;
import com.dosirock.auth.repository.RefreshTokenRepository;
import com.dosirock.auth.service.AuthService;
import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.inventory.domain.InventoryItem;
import com.dosirock.inventory.repository.InventoryItemRepository;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// 실제 인증 필터와 DB를 사용한 냉장고 API의 저장 및 오류 응답과 Swagger 검증
@SpringBootTest(properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
@AutoConfigureMockMvc
@Transactional
class InventoryControllerTest {

    private static final Instant NOW = Instant.parse("2026-11-18T02:00:00Z");
    private static final LocalDate EXPIRATION_DATE = LocalDate.of(2026, 12, 2);

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private AuthService authService;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private InventoryItemRepository inventoryItemRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @MockitoSpyBean
    private RefreshTokenRepository refreshTokenRepository;
    // JWT 필터의 세션 검증과 소비기한 검증에 같은 시각 적용
    @MockitoBean
    private Clock clock;

    private User user;
    private String authorization;

    // 기존 로그인 기능을 거친 실제 JWT와 테스트 사용자 준비
    @BeforeEach
    void 사용자와_인증_토큰_준비() {
        when(clock.instant()).thenReturn(NOW);
        String password = "Dosirock12!";
        user = userRepository.saveAndFlush(new User(
                "inventory-api-" + UUID.randomUUID() + "@example.com",
                passwordEncoder.encode(password),
                "냉장고테스트",
                NOW
        ));
        authorization = "Bearer " + authService.login(new LoginRequest(user.getEmail(), password)).accessToken();
    }

    // 사용 우선순위 응답 필드와 정렬 및 다른 사용자 재고 제외 검증
    @Test
    @DisplayName("사용 우선순위 목록과 남은 일수 및 전체 개수 반환")
    void 사용_우선순위_목록과_남은_일수_및_전체_개수_반환() throws Exception {
        inventoryItemRepository.saveAndFlush(new InventoryItem(
                user,
                재료("달걀"),
                new BigDecimal("4"),
                LocalDate.of(2026, 11, 25)
        ));
        inventoryItemRepository.saveAndFlush(new InventoryItem(
                user,
                재료("양파"),
                new BigDecimal("300"),
                LocalDate.of(2026, 11, 16)
        ));
        inventoryItemRepository.saveAndFlush(new InventoryItem(user, 재료("간장")));
        inventoryItemRepository.saveAndFlush(new InventoryItem(
                user,
                재료("당근"),
                BigDecimal.ZERO,
                LocalDate.of(2026, 11, 18)
        ));
        inventoryItemRepository.saveAndFlush(new InventoryItem(
                user,
                재료("감자"),
                BigDecimal.ONE,
                LocalDate.of(2026, 11, 26)
        ));
        User other = userRepository.saveAndFlush(new User(
                "priority-other-" + UUID.randomUUID() + "@example.com",
                "encoded-password",
                "다른사용자",
                NOW
        ));
        inventoryItemRepository.saveAndFlush(new InventoryItem(
                other,
                재료("팽이버섯"),
                BigDecimal.ONE,
                LocalDate.of(2026, 11, 15)
        ));

        mockMvc.perform(get("/api/inventory/priority").header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalCount").value(2))
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.items[0].ingredientId").value(재료("양파").getId()))
                .andExpect(jsonPath("$.data.items[0].name").value("양파"))
                .andExpect(jsonPath("$.data.items[0].quantity").value(300))
                .andExpect(jsonPath("$.data.items[0].unit").value("g"))
                .andExpect(jsonPath("$.data.items[0].expirationDate").value("2026-11-16"))
                .andExpect(jsonPath("$.data.items[0].remainingDays").value(-2))
                .andExpect(jsonPath("$.data.items[1].name").value("달걀"))
                .andExpect(jsonPath("$.data.items[1].remainingDays").value(7))
                .andExpect(jsonPath("$.error").value(nullValue()));
    }

    // 조회 대상 재고가 없는 경우의 공통 빈 목록 응답 검증
    @Test
    @DisplayName("사용 우선순위 대상이 없는 사용자의 빈 목록 반환")
    void 사용_우선순위_대상이_없는_사용자의_빈_목록_반환() throws Exception {
        mockMvc.perform(get("/api/inventory/priority").header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.totalCount").value(0));
    }

    // 종료된 로그인 세션의 사용 우선순위 접근 거부 검증
    @Test
    @DisplayName("종료된 세션의 사용 우선순위 조회 거부")
    void 종료된_세션의_사용_우선순위_조회_거부() throws Exception {
        jdbcTemplate.update("DELETE FROM refresh_tokens WHERE user_id = ?", user.getId());

        mockMvc.perform(get("/api/inventory/priority").header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_ACCESS_TOKEN_INVALID"))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\""));
    }

    // 필터 인증 직후 종료된 세션의 저장과 삭제 거부 및 기존 재고와 버전 유지 검증
    @ParameterizedTest
    @ValueSource(strings = {"PUT", "DELETE"})
    @DisplayName("필터 인증 후 종료된 세션의 재고 변경 거부와 상태 유지")
    void 필터_인증_후_종료된_세션의_재고_변경_거부와_상태_유지(String method) throws Exception {
        Ingredient ingredient = 재료("양파");
        Long ingredientId = ingredient.getId();
        inventoryItemRepository.saveAndFlush(new InventoryItem(user, ingredient,
                new BigDecimal("100"), EXPIRATION_DATE));
        UUID sessionId = refreshTokenRepository.findByUserId(user.getId()).orElseThrow().getSessionId();
        AtomicBoolean filterCheck = new AtomicBoolean(true);
        doAnswer(invocation -> {
            boolean exists = 현재_세션_원본_조회(invocation);
            if (filterCheck.getAndSet(false)) {
                jdbcTemplate.update("DELETE FROM refresh_tokens WHERE user_id = ?", user.getId());
            }
            return exists;
        }).when(refreshTokenRepository).existsByUserIdAndSessionIdAndExpiresAtAfter(
                eq(user.getId()), eq(sessionId), any(Instant.class));

        mockMvc.perform(request(HttpMethod.valueOf(method), "/api/inventory/{ingredientId}", ingredientId)
                        .header(HttpHeaders.AUTHORIZATION, authorization)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(method.equals("PUT") ? "{\"quantity\":200,\"expirationDate\":\"2026-12-03\"}" : ""))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_ACCESS_TOKEN_INVALID"))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\""));
        assertThat(filterCheck).isFalse();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT quantity FROM inventory_items WHERE user_id = ? AND ingredient_id = ?",
                BigDecimal.class, user.getId(), ingredientId)).isEqualByComparingTo("100");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT expiration_date FROM inventory_items WHERE user_id = ? AND ingredient_id = ?",
                LocalDate.class, user.getId(), ingredientId)).isEqualTo(EXPIRATION_DATE);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT inventory_version FROM users WHERE id = ?", Long.class, user.getId())).isZero();
    }

    // 더미 고정 목록 대신 실제 재고가 없는 사용자의 빈 목록 검증
    @Test
    @DisplayName("빈 냉장고의 목록과 전체 개수 반환")
    void 빈_냉장고의_목록과_전체_개수_반환() throws Exception {
        목록_조회()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.totalCount").value(0));
    }

    // 신규와 수정의 상태 코드 및 입력한 최종 보유 정보의 조회 검증
    @Test
    @DisplayName("수량 재고 신규 201과 수정 200 및 실제 저장값 조회")
    void 수량_재고_신규_201과_수정_200_및_실제_저장값_조회() throws Exception {
        Long ingredientId = 재료("양파").getId();
        저장_요청(ingredientId, "{\"quantity\":200,\"expirationDate\":\"2026-12-02\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data").value(nullValue()));
        저장_요청(ingredientId, "{\"quantity\":300,\"expirationDate\":\"2026-12-03\"}")
                .andExpect(status().isOk());

        목록_조회()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCount").value(1))
                .andExpect(jsonPath("$.data.items[0].ingredientId").value(ingredientId))
                .andExpect(jsonPath("$.data.items[0].quantity").value(300))
                .andExpect(jsonPath("$.data.items[0].expirationDate").value("2026-12-03"))
                .andExpect(jsonPath("$.data.items[0].present").value(nullValue()))
                .andExpect(jsonPath("$.data.items[0].storageDays").value(14));
    }

    // 기본 재료의 보유 상태와 null 필드 및 반복 저장 응답 검증
    @Test
    @DisplayName("기본 재료 보유 저장과 null 필드 반환")
    void 기본_재료_보유_저장과_null_필드_반환() throws Exception {
        Long ingredientId = 재료("간장").getId();
        저장_요청(ingredientId, "{\"present\":true}").andExpect(status().isCreated());
        저장_요청(ingredientId, "{\"present\":true}").andExpect(status().isOk());
        목록_조회()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].present").value(true))
                .andExpect(jsonPath("$.data.items[0].quantity").value(nullValue()))
                .andExpect(jsonPath("$.data.items[0].expirationDate").value(nullValue()))
                .andExpect(jsonPath("$.data.items[0].storageMethod").value(nullValue()))
                .andExpect(jsonPath("$.data.items[0].storageDays").value(nullValue()));
    }

    // 재료별 정밀도와 관리 방식 위반의 HTTP 400 및 필드별 오류 검증
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            양파 | {"quantity":100.1,"expirationDate":"2026-12-02"} | quantity
            양파 | {"quantity":100,"expirationDate":"2026-12-02","present":true} | present
            양파 | {} | quantity
            간장 | {"quantity":100,"present":true} | quantity
            간장 | {"expirationDate":"2026-12-02","present":true} | expirationDate
            간장 | {"present":false} | present
            간장 | {} | present
            """)
    @DisplayName("정밀도와 관리 방식 오류의 400 및 필드별 안내")
    void 정밀도와_관리_방식_오류의_400_및_필드별_안내(String name, String body, String field) throws Exception {
        저장_요청(재료(name).getId(), body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details." + field).isString());
        assertThat(inventoryItemRepository
                .findAllByUserIdOrderByIngredientCategoryAscIngredientDisplayOrderAsc(user.getId())).isEmpty();
    }

    // 수량 재료의 잘못된 present 입력에 삭제 대신 필드 미입력을 안내하는지 검증
    @Test
    @DisplayName("수량 재료의 미보유 입력에 관리 방식 오류 안내")
    void 수량_재료의_미보유_입력에_관리_방식_오류_안내() throws Exception {
        저장_요청(재료("양파").getId(), "{\"quantity\":100,\"expirationDate\":\"2026-12-02\",\"present\":false}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.present").value("수량 관리 재료에는 보유 여부를 입력할 수 없습니다."));
    }

    // 수량 범위 제약의 Bean Validation과 공통 400 응답 검증
    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "100000"})
    @DisplayName("범위 밖 보유량의 400 응답")
    void 범위_밖_보유량의_400_응답(String quantity) throws Exception {
        저장_요청(재료("양파").getId(), "{\"quantity\":%s,\"expirationDate\":\"2026-12-02\"}".formatted(quantity))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.quantity").isString());
    }

    // 서버가 소비기한 기본값을 생성하지 않고 누락과 null을 거부하는지 검증
    @ParameterizedTest
    @ValueSource(strings = {"{\"quantity\":100}", "{\"quantity\":100,\"expirationDate\":null}"})
    @DisplayName("수량 재료의 소비기한 누락과 null 거부")
    void 수량_재료의_소비기한_누락과_null_거부(String body) throws Exception {
        저장_요청(재료("양파").getId(), body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.expirationDate").isString());
    }

    // 날짜 문자열을 LocalDate로 변환할 수 없는 요청의 400 응답 검증
    @ParameterizedTest
    @ValueSource(strings = {"2026-02-30", "날짜오류", "2026/12/02"})
    @DisplayName("소비기한 형식 오류의 400 응답")
    void 소비기한_형식_오류의_400_응답(String date) throws Exception {
        저장_요청(재료("양파").getId(), "{\"quantity\":100,\"expirationDate\":\"%s\"}".formatted(date))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("REQUEST_INVALID_FORMAT"));
    }

    // 신규 날짜의 범위 위반과 필드별 안내 검증
    @ParameterizedTest
    @ValueSource(strings = {"2026-11-17", "2028-12-01"})
    @DisplayName("소비기한 범위 오류의 400 응답")
    void 소비기한_범위_오류의_400_응답(String date) throws Exception {
        저장_요청(재료("양파").getId(), "{\"quantity\":100,\"expirationDate\":\"%s\"}".formatted(date))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.expirationDate").isString());
    }

    // 저장된 과거 날짜를 바꾸지 않는 보유량 수정의 성공 검증
    @Test
    @DisplayName("기존 과거 소비기한을 유지하는 보유량 수정")
    void 기존_과거_소비기한을_유지하는_보유량_수정() throws Exception {
        Ingredient ingredient = 재료("양파");
        inventoryItemRepository.saveAndFlush(
                new InventoryItem(user, ingredient, BigDecimal.TEN, LocalDate.of(2026, 11, 1)));
        저장_요청(ingredient.getId(), "{\"quantity\":100,\"expirationDate\":\"2026-11-01\"}")
                .andExpect(status().isOk());
        목록_조회().andExpect(jsonPath("$.data.items[0].expirationDate").value("2026-11-01"));
    }

    // 본인 재고의 삭제와 반복 삭제 성공 및 실제 목록 제거 검증
    @Test
    @DisplayName("재고 삭제와 반복 삭제의 200 및 실제 목록 반영")
    void 재고_삭제와_반복_삭제의_200_및_실제_목록_반영() throws Exception {
        Long ingredientId = 재료("양파").getId();
        저장_요청(ingredientId, "{\"quantity\":100,\"expirationDate\":\"2026-12-02\"}")
                .andExpect(status().isCreated());
        삭제_요청(ingredientId).andExpect(status().isOk()).andExpect(jsonPath("$.data").value(nullValue()));
        삭제_요청(ingredientId).andExpect(status().isOk());
        목록_조회().andExpect(jsonPath("$.data.totalCount").value(0));
    }

    // 인증된 사용자와 다른 계정의 재고가 조회와 삭제에 섞이지 않는지 검증
    @Test
    @DisplayName("다른 계정 재고의 미노출과 미변경")
    void 다른_계정_재고의_미노출과_미변경() throws Exception {
        User other = userRepository.saveAndFlush(new User(
                "other-inventory-" + UUID.randomUUID() + "@example.com",
                "encoded-password",
                "다른사용자",
                NOW
        ));
        Ingredient ingredient = 재료("양파");
        inventoryItemRepository.saveAndFlush(new InventoryItem(other, ingredient, new BigDecimal("200"), EXPIRATION_DATE));
        목록_조회().andExpect(jsonPath("$.data.totalCount").value(0));
        삭제_요청(ingredient.getId()).andExpect(status().isOk());
        저장_요청(ingredient.getId(), "{\"quantity\":100,\"expirationDate\":\"2026-12-02\"}")
                .andExpect(status().isCreated());

        assertThat(inventoryItemRepository
                .findByUserIdAndIngredientId(other.getId(), ingredient.getId()).orElseThrow().getQuantity())
                .isEqualByComparingTo("200");
    }

    // 재고 부재와 관계없는 공통 재료 ID 형식 및 존재 여부 검증
    @ParameterizedTest
    @CsvSource({"PUT, abc, 400, REQUEST_INVALID_FORMAT", "DELETE, abc, 400, REQUEST_INVALID_FORMAT",
            "PUT, -1, 404, INGREDIENT_NOT_FOUND", "DELETE, -1, 404, INGREDIENT_NOT_FOUND"})
    @DisplayName("저장과 삭제의 재료 ID 형식 및 미등록 오류 응답")
    void 저장과_삭제의_재료_ID_형식_및_미등록_오류_응답(String method, String id, int httpStatus, String code) throws Exception {
        var call = request(HttpMethod.valueOf(method), "/api/inventory/" + id)
                .header(HttpHeaders.AUTHORIZATION, authorization);
        if (method.equals("PUT")) {
            call.contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":100,\"expirationDate\":\"2026-12-02\"}");
        }
        mockMvc.perform(call)
                .andExpect(status().is(httpStatus))
                .andExpect(jsonPath("$.error.code").value(code));
    }

    // 조회와 변경 요청에 동일하게 적용하는 인증 필요 여부 검증
    @ParameterizedTest
    @CsvSource(textBlock = """
            GET, /api/inventory
            GET, /api/inventory/priority
            PUT, /api/inventory/1
            DELETE, /api/inventory/1
            """)
    @DisplayName("미인증 냉장고 요청의 401 응답")
    void 미인증_냉장고_요청의_401_응답(String method, String path) throws Exception {
        mockMvc.perform(request(HttpMethod.valueOf(method), path))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_ACCESS_TOKEN_INVALID"));
    }

    // 실제 응답 필드와 문서의 인증, 오류 및 null 허용 조건 검증
    @Test
    @DisplayName("냉장고 Swagger의 요청과 응답 및 인증 오류 문서 일치")
    void 냉장고_Swagger의_요청과_응답_및_인증_오류_문서_일치() throws Exception {
        String documentBody = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode document = objectMapper.readTree(documentBody);
        JsonNode getOperation = document
                .path("paths")
                .path("/api/inventory")
                .path("get");
        JsonNode putOperation = document
                .path("paths")
                .path("/api/inventory/{ingredientId}")
                .path("put");
        JsonNode deleteOperation = document
                .path("paths")
                .path("/api/inventory/{ingredientId}")
                .path("delete");
        JsonNode priorityOperation = document
                .path("paths")
                .path("/api/inventory/priority")
                .path("get");
        for (JsonNode operation : new JsonNode[]{getOperation, putOperation, deleteOperation, priorityOperation}) {
            assertThat(operation.path("tags").get(0).asString()).isEqualTo("냉장고");
            assertThat(operation.path("security").get(0).has("bearerAuth")).isTrue();
            assertThat(operation.path("responses").has("401")).isTrue();
            JsonNode unauthorized = operation
                    .path("responses")
                    .path("401");
            assertThat(unauthorized.path("headers").has("WWW-Authenticate")).isTrue();
            JsonNode errorExample = unauthorized
                    .path("content")
                    .path("application/json")
                    .path("examples")
                    .path("AUTH_ACCESS_TOKEN_INVALID")
                    .path("value");
            assertThat(errorExample
                    .path("error")
                    .path("code")
                    .asString())
                    .isEqualTo("AUTH_ACCESS_TOKEN_INVALID");
        }
        assertThat(putOperation.path("responses").has("201")).isTrue();
        assertThat(putOperation.path("responses").has("200")).isTrue();
        assertThat(putOperation.path("responses").has("400")).isTrue();
        assertThat(putOperation.path("responses").has("404")).isTrue();
        assertThat(deleteOperation.path("responses").has("404")).isTrue();
        JsonNode schemas = document
                .path("components")
                .path("schemas");
        assertThat(필드명(schemas
                .path("InventoryPriorityItemResponse")
                .path("properties")))
                .containsExactlyInAnyOrder(
                        "ingredientId",
                        "name",
                        "quantity",
                        "unit",
                        "expirationDate",
                        "remainingDays"
                );
        assertThat(schemas
                .path("InventoryPriorityItemResponse")
                .path("properties")
                .path("remainingDays")
                .path("description").asString()).contains("0", "음수");
        JsonNode priorityExample = priorityOperation
                .path("responses")
                .path("200")
                .path("content")
                .path("application/json")
                .path("example");
        assertThat(priorityExample
                .path("data")
                .path("items").get(0)
                .path("remainingDays").asInt()).isEqualTo(-2);
        assertThat(priorityExample
                .path("data")
                .path("items").get(1)
                .path("remainingDays").asInt()).isEqualTo(7);
        assertThat(필드명(schemas
                .path("InventoryItemUpsertRequest")
                .path("properties")))
                .containsExactlyInAnyOrder("quantity", "expirationDate", "present");
        저장_요청(재료("간장").getId(), "{\"present\":true}").andExpect(status().isCreated());
        JsonNode response = objectMapper.readTree(목록_조회().andReturn().getResponse().getContentAsString());
        assertThat(필드명(response
                .path("data")
                .path("items").get(0)))
                .containsExactlyInAnyOrderElementsOf(필드명(schemas
                        .path("InventoryItemResponse")
                        .path("properties")));
        boolean nullAllowed = false;
        for (JsonNode value : schemas
                .path("InventoryItemResponse")
                .path("properties")
                .path("storageMethod")
                .path("enum")) {
            nullAllowed |= value.isNull();
        }
        assertThat(nullAllowed).isTrue();
    }

    // 세션 조회 조건 재작성 없이 Spring Data 프록시의 실제 조회에 위임
    private boolean 현재_세션_원본_조회(InvocationOnMock invocation) throws Throwable {
        return (boolean) mockingDetails(refreshTokenRepository)
                .getMockCreationSettings().getDefaultAnswer().answer(invocation);
    }

    // 인증된 사용자의 목록 조회 요청
    private ResultActions 목록_조회() throws Exception {
        return mockMvc.perform(get("/api/inventory").header(HttpHeaders.AUTHORIZATION, authorization));
    }

    // 인증된 사용자의 최종 보유 정보 저장 요청
    private ResultActions 저장_요청(Long ingredientId, String body) throws Exception {
        return mockMvc.perform(put("/api/inventory/{ingredientId}", ingredientId)
                .header(HttpHeaders.AUTHORIZATION, authorization)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    // 인증된 사용자의 재료 삭제 요청
    private ResultActions 삭제_요청(Long ingredientId) throws Exception {
        return mockMvc.perform(delete("/api/inventory/{ingredientId}", ingredientId)
                .header(HttpHeaders.AUTHORIZATION, authorization));
    }

    // 자동 생성 ID에 의존하지 않는 초기 재료 조회
    private Ingredient 재료(String name) {
        return ingredientRepository.findAllByOrderByCategoryAscDisplayOrderAsc().stream()
                .filter(ingredient -> ingredient.getName().equals(name))
                .findFirst().orElseThrow();
    }

    // 실제 응답과 Swagger 스키마의 필드 목록 대조
    private Set<String> 필드명(JsonNode node) {
        Set<String> names = new HashSet<>();
        node.properties().forEach(entry -> names.add(entry.getKey()));
        return names;
    }
}
