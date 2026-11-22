package com.dosirock.ingredient.controller;

import com.dosirock.auth.dto.LoginRequest;
import com.dosirock.auth.service.AuthService;
import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.domain.IngredientCategory;
import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.ingredient.domain.IngredientStorageMethod;
import com.dosirock.ingredient.domain.IngredientUnit;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// 실제 JWT 필터와 DB를 사용한 재료 목록 응답, 접근 제어와 Swagger 문서 검증
@SpringBootTest(properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
@AutoConfigureMockMvc
@Transactional // 테스트 재료와 계정 및 로그인 세션은 테스트 종료 시 함께 롤백
class IngredientControllerTest {

    private static final String PATH = "/api/ingredients";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private AuthService authService;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private String accessToken;

    // 시드 데이터와 고정 ID에 의존하지 않는 재료 목록 및 실제 로그인 계정 준비
    @BeforeEach
    void 재료_목록과_로그인_계정_준비() {
        // 가격이 연결된 재료의 삭제를 위한 이력, 매핑, 재료 순서 정리
        jdbcTemplate.update("DELETE FROM price_histories");
        jdbcTemplate.update("DELETE FROM price_mappings");
        ingredientRepository.deleteAllInBatch();
        String password = "Dosirock12!";
        User user = userRepository.saveAndFlush(new User(
                "ingredient-api-" + UUID.randomUUID() + "@example.com",
                passwordEncoder.encode(password), "돌멩이1", Instant.parse("2026-11-15T00:00:00Z")
        ));
        accessToken = authService.login(new LoginRequest(user.getEmail(), password)).accessToken();
    }

    // 카테고리 정렬과 같은 분류 안의 ID 순서와 다른 표시 순서, 기존 응답 필드 유지 확인
    @Test
    @DisplayName("재료 목록의 표시 순서 정렬과 필드 및 전체 개수 응답")
    void 재료_목록의_표시_순서_정렬과_필드_및_전체_개수_응답() throws Exception {
        List<Ingredient> ingredients = 재료_목록_저장();

        mockMvc.perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"success":true,"data":{"items":[
                        {"id":%d,"name":"간장","category":"BASIC","unit":"ml",
                        "decimalPlaces":0,"managementType":"PRESENCE",
                        "storageMethod":null,"storageDays":null},
                        {"id":%d,"name":"마른멸치","category":"BASIC","unit":"g",
                        "decimalPlaces":0,"managementType":"PRESENCE",
                        "storageMethod":null,"storageDays":null},
                        {"id":%d,"name":"맛김","category":"SEAFOOD","unit":"g",
                        "decimalPlaces":0,"managementType":"QUANTITY",
                        "storageMethod":"FROZEN","storageDays":30},
                        {"id":%d,"name":"양파","category":"VEGETABLE","unit":"g",
                        "decimalPlaces":0,"managementType":"QUANTITY",
                        "storageMethod":"ROOM_TEMPERATURE","storageDays":14},
                        {"id":%d,"name":"배추","category":"VEGETABLE","unit":"개",
                        "decimalPlaces":1,"managementType":"QUANTITY",
                        "storageMethod":"REFRIGERATED","storageDays":5}],"totalCount":5},"error":null}
                        """.formatted(
                                ingredients.get(4).getId(), ingredients.get(3).getId(),
                                ingredients.get(2).getId(), ingredients.get(0).getId(), ingredients.get(1).getId()),
                        JsonCompareMode.STRICT));
    }

    // 저장된 재료가 없는 경우에도 공통 목록 응답의 빈 배열과 전체 개수 0 유지 확인
    @Test
    @DisplayName("빈 재료 목록의 빈 배열과 전체 개수 0 응답")
    void 빈_재료_목록의_빈_배열과_전체_개수_0_응답() throws Exception {
        mockMvc.perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"success":true,"data":{"items":[],"totalCount":0},"error":null}
                        """, JsonCompareMode.STRICT));
    }

    // 재료 목록 경로의 인증 필수 여부와 기존 인증 오류 응답 및 기본 Bearer 헤더 확인
    @Test
    @DisplayName("인증 없는 재료 목록 요청의 401 응답")
    void 인증_없는_재료_목록_요청의_401_응답() throws Exception {
        mockMvc.perform(get(PATH))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(content().json("""
                        {"success":false,"data":null,"error":{"code":"AUTH_ACCESS_TOKEN_INVALID",
                        "message":"인증이 필요합니다. 다시 로그인해 주세요.","details":null}}
                        """, JsonCompareMode.STRICT));
    }

    // 문서 경로와 태그, 인증, 응답 스키마 및 실제 API와 예시의 필드 일치 확인
    @Test
    @DisplayName("Swagger의 재료 목록 경로와 인증 및 응답 스키마와 예시")
    void Swagger의_재료_목록_경로와_인증_및_응답_스키마와_예시() throws Exception {
        재료_목록_저장();
        String response = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode document = objectMapper.readTree(response);
        JsonNode operation = document
                .path("paths")
                .path(PATH)
                .path("get");

        assertThat(operation.path("summary").asString()).isEqualTo("재료 목록 조회");
        assertThat(operation.path("description").asString()).contains("카테고리 코드", "분류 내 표시 순서");
        assertThat(operation.path("tags").get(0).asString()).isEqualTo("재료");
        assertThat(operation.path("security").get(0).has("bearerAuth")).isTrue();
        assertThat(operation.has("requestBody")).isFalse();
        List<String> tags = new ArrayList<>();
        document.path("tags").forEach(tag -> tags.add(tag.path("name").asString()));
        assertThat(tags.indexOf("재료")).isEqualTo(tags.indexOf("마이페이지") + 1);
        assertThat(tags.indexOf("냉장고")).isEqualTo(tags.indexOf("재료") + 1);
        assertThat(tags.indexOf("주간 계획")).isEqualTo(tags.indexOf("냉장고") + 1);
        assertThat(tags.indexOf("레시피")).isEqualTo(tags.indexOf("주간 계획") + 1);
        assertThat(tags.indexOf("조리")).isEqualTo(tags.indexOf("레시피") + 1);
        assertThat(tags.indexOf("헬스 체크")).isEqualTo(tags.indexOf("조리") + 1);

        JsonNode successContent = operation
                .path("responses")
                .path("200")
                .path("content")
                .path("application/json");
        JsonNode commonSchema = 참조_스키마(document, successContent.path("schema"));
        JsonNode listSchema = 참조_스키마(
                document,
                commonSchema
                        .path("properties")
                        .path("data")
        );
        assertThat(listSchema
                .path("properties")
                .path("items")
                .path("type")
                .asString()).isEqualTo("array");
        assertThat(listSchema.path("properties").has("totalCount")).isTrue();
        JsonNode itemSchema = 참조_스키마(
                document,
                listSchema
                        .path("properties")
                        .path("items")
                        .path("items")
        );
        JsonNode properties = itemSchema.path("properties");
        assertThat(properties.size()).isEqualTo(8);
        assertThat(properties
                .path("category")
                .path("enum")
                .size()).isEqualTo(6);
        assertThat(properties
                .path("unit")
                .path("enum")
                .toString()).isEqualTo("[\"g\",\"ml\",\"개\"]");
        assertThat(properties
                .path("decimalPlaces")
                .path("minimum")
                .asInt()).isZero();
        assertThat(properties
                .path("decimalPlaces")
                .path("maximum")
                .asInt()).isEqualTo(1);
        assertThat(properties
                .path("managementType")
                .path("enum")
                .toString()).isEqualTo("[\"QUANTITY\",\"PRESENCE\"]");
        JsonNode storageMethod = properties.path("storageMethod");
        assertThat(storageMethod.path("type").toString()).contains("\"string\"", "\"null\"");
        assertThat(storageMethod.path("enum").toString())
                .contains("\"ROOM_TEMPERATURE\"", "\"REFRIGERATED\"", "\"FROZEN\"");
        boolean nullMethodAllowed = false;
        for (JsonNode value : storageMethod.path("enum")) {
            nullMethodAllowed |= value.isNull();
        }
        assertThat(nullMethodAllowed).isTrue();
        assertThat(properties
                .path("storageDays")
                .path("type")
                .toString()).contains("\"integer\"", "\"null\"");
        assertThat(properties
                .path("storageDays")
                .path("minimum")
                .asInt()).isEqualTo(1);

        JsonNode examples = successContent.path("examples");
        JsonNode normalExample = examples
                .path("재료 목록")
                .path("value");
        JsonNode emptyExample = examples
                .path("빈 목록")
                .path("value");
        assertThat(normalExample
                .path("data")
                .path("totalCount")
                .asInt()).isEqualTo(5);
        String actualResponse = mockMvc.perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode actualItems = objectMapper.readTree(actualResponse)
                .path("data")
                .path("items");
        assertThat(actualItems.size()).isEqualTo(5);
        // 자동 생성 ID를 제외한 예시와 실제 응답의 항목 값 비교
        for (int index = 0; index < actualItems.size(); index++) {
            JsonNode exampleItem = normalExample
                    .path("data")
                    .path("items")
                    .get(index);
            assertThat(exampleItem.path("id").asLong()).isPositive();
            for (String field : List.of("name", "category", "unit", "decimalPlaces", "managementType", "storageMethod", "storageDays")) {
                assertThat(exampleItem.path(field)).isEqualTo(actualItems.get(index).path(field));
            }
        }
        assertThat(emptyExample).isEqualTo(objectMapper.readTree("""
                {"success":true,"data":{"items":[],"totalCount":0},"error":null}
                """));
        JsonNode unauthorized = operation
                .path("responses")
                .path("401");
        assertThat(unauthorized.path("headers").has("WWW-Authenticate")).isTrue();
        assertThat(unauthorized
                .path("content")
                .path("application/json")
                .path("examples")
                .path("AUTH_ACCESS_TOKEN_INVALID")
                .path("value")
                .path("error")
                .path("code")
                .asString())
                .isEqualTo("AUTH_ACCESS_TOKEN_INVALID");
    }

    // 실온, 냉장, 냉동과 기본 재료의 null 응답 및 단위 3종 확인용 데이터 저장
    private List<Ingredient> 재료_목록_저장() {
        List<Ingredient> ingredients = ingredientRepository.saveAllAndFlush(List.of(
                new Ingredient("양파", IngredientCategory.VEGETABLE, IngredientUnit.G, (short) 0,
                        IngredientManagementType.QUANTITY, IngredientStorageMethod.ROOM_TEMPERATURE, 14, (short) 1),
                new Ingredient("배추", IngredientCategory.VEGETABLE, IngredientUnit.PIECE, (short) 1,
                        IngredientManagementType.QUANTITY, IngredientStorageMethod.REFRIGERATED, 5, (short) 10),
                new Ingredient("맛김", IngredientCategory.SEAFOOD, IngredientUnit.G, (short) 0,
                        IngredientManagementType.QUANTITY, IngredientStorageMethod.FROZEN, 30, (short) 2),
                new Ingredient("마른멸치", IngredientCategory.BASIC, IngredientUnit.G, (short) 0,
                        IngredientManagementType.PRESENCE, null, null, (short) 16),
                new Ingredient("간장", IngredientCategory.BASIC, IngredientUnit.ML, (short) 0,
                        IngredientManagementType.PRESENCE, null, null, (short) 5)
        ));
        entityManager.clear();
        return ingredients;
    }

    // 공통 응답과 목록 및 항목 스키마의 로컬 참조 해석
    private JsonNode 참조_스키마(JsonNode document, JsonNode schema) {
        if (!schema.has("$ref")) {
            return schema;
        }
        String reference = schema.path("$ref").asString();
        return document
                .path("components")
                .path("schemas")
                .path(reference.substring(reference.lastIndexOf('/') + 1));
    }
}
