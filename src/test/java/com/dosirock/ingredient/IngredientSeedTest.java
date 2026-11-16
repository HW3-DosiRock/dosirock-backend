package com.dosirock.ingredient;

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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Flyway로 등록한 재료 58종의 기준 정보와 실제 목록 API 응답 검증
@SpringBootTest(properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
@AutoConfigureMockMvc
@Transactional // 등록된 재료는 유지하고 테스트에서 생성한 계정과 로그인 세션만 롤백
class IngredientSeedTest {

    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private AuthService authService;
    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;

    // SQL 복사 대신 확정된 재료 목록을 기준으로 이름과 각 필드의 기대값 대조
    @ParameterizedTest(name = "{0}의 기준 정보")
    @CsvSource(nullValues = "NULL", textBlock = """
            양파, VEGETABLE, G, 0, QUANTITY, ROOM_TEMPERATURE, 14, 1
            당근, VEGETABLE, G, 0, QUANTITY, REFRIGERATED, 14, 6
            애호박, VEGETABLE, PIECE, 1, QUANTITY, REFRIGERATED, 5, 16
            배추, VEGETABLE, PIECE, 1, QUANTITY, REFRIGERATED, 5, 10
            대파, VEGETABLE, G, 0, QUANTITY, REFRIGERATED, 7, 2
            고구마, VEGETABLE, G, 0, QUANTITY, ROOM_TEMPERATURE, 14, 7
            감자, VEGETABLE, G, 0, QUANTITY, ROOM_TEMPERATURE, 14, 8
            양배추, VEGETABLE, PIECE, 1, QUANTITY, REFRIGERATED, 14, 11
            시금치, VEGETABLE, G, 0, QUANTITY, REFRIGERATED, 3, 15
            상추, VEGETABLE, G, 0, QUANTITY, REFRIGERATED, 3, 13
            오이, VEGETABLE, PIECE, 1, QUANTITY, REFRIGERATED, 7, 17
            토마토, VEGETABLE, G, 0, QUANTITY, REFRIGERATED, 5, 21
            무, VEGETABLE, PIECE, 1, QUANTITY, REFRIGERATED, 14, 9
            오이맛고추, VEGETABLE, G, 0, QUANTITY, REFRIGERATED, 7, 18
            꽈리고추, VEGETABLE, G, 0, QUANTITY, REFRIGERATED, 7, 19
            청양고추, VEGETABLE, G, 0, QUANTITY, REFRIGERATED, 7, 20
            쪽파, VEGETABLE, G, 0, QUANTITY, REFRIGERATED, 5, 3
            가지, VEGETABLE, PIECE, 1, QUANTITY, REFRIGERATED, 5, 22
            미나리, VEGETABLE, G, 0, QUANTITY, REFRIGERATED, 4, 23
            깻잎, VEGETABLE, G, 0, QUANTITY, REFRIGERATED, 3, 14
            부추, VEGETABLE, G, 0, QUANTITY, REFRIGERATED, 4, 24
            마늘, VEGETABLE, G, 0, QUANTITY, REFRIGERATED, 7, 4
            양상추, VEGETABLE, G, 0, QUANTITY, REFRIGERATED, 7, 12
            콩나물, VEGETABLE, G, 0, QUANTITY, REFRIGERATED, 3, 5
            팽이버섯, MUSHROOM, G, 0, QUANTITY, REFRIGERATED, 5, 1
            느타리버섯, MUSHROOM, G, 0, QUANTITY, REFRIGERATED, 5, 2
            새송이버섯, MUSHROOM, G, 0, QUANTITY, REFRIGERATED, 7, 3
            양송이버섯, MUSHROOM, G, 0, QUANTITY, REFRIGERATED, 5, 4
            표고버섯, MUSHROOM, G, 0, QUANTITY, REFRIGERATED, 7, 5
            소고기(수입), MEAT, G, 0, QUANTITY, REFRIGERATED, 3, 5
            돼지 앞다리살, MEAT, G, 0, QUANTITY, REFRIGERATED, 2, 1
            돼지 목살, MEAT, G, 0, QUANTITY, REFRIGERATED, 2, 2
            삼겹살, MEAT, G, 0, QUANTITY, REFRIGERATED, 2, 3
            삼겹살(수입), MEAT, G, 0, QUANTITY, REFRIGERATED, 2, 4
            닭고기, MEAT, G, 0, QUANTITY, REFRIGERATED, 2, 6
            마른멸치, BASIC, G, 0, PRESENCE, NULL, NULL, 16
            북어, SEAFOOD, G, 0, QUANTITY, FROZEN, 180, 3
            마른미역, SEAFOOD, G, 0, QUANTITY, ROOM_TEMPERATURE, 60, 1
            달걀, OTHER, PIECE, 0, QUANTITY, REFRIGERATED, 21, 1
            두부, OTHER, G, 0, QUANTITY, REFRIGERATED, 4, 2
            우유, OTHER, ML, 0, QUANTITY, REFRIGERATED, 3, 3
            김치, OTHER, G, 0, QUANTITY, REFRIGERATED, 30, 4
            맛김, SEAFOOD, G, 0, QUANTITY, FROZEN, 30, 2
            다진 마늘, BASIC, G, 0, PRESENCE, NULL, NULL, 1
            소금, BASIC, G, 0, PRESENCE, NULL, NULL, 2
            고추장, BASIC, G, 0, PRESENCE, NULL, NULL, 10
            고춧가루, BASIC, G, 0, PRESENCE, NULL, NULL, 9
            깨, BASIC, G, 0, PRESENCE, NULL, NULL, 14
            새우젓, BASIC, G, 0, PRESENCE, NULL, NULL, 12
            건다시마, BASIC, G, 0, PRESENCE, NULL, NULL, 15
            설탕, BASIC, G, 0, PRESENCE, NULL, NULL, 4
            된장, BASIC, G, 0, PRESENCE, NULL, NULL, 11
            조미료, BASIC, G, 0, PRESENCE, NULL, NULL, 3
            굴소스, BASIC, G, 0, PRESENCE, NULL, NULL, 6
            참치액젓, BASIC, G, 0, PRESENCE, NULL, NULL, 7
            멸치액젓, BASIC, G, 0, PRESENCE, NULL, NULL, 8
            간장, BASIC, ML, 0, PRESENCE, NULL, NULL, 5
            미림(맛술), BASIC, ML, 0, PRESENCE, NULL, NULL, 13
            """)
    @DisplayName("등록된 재료 58종의 이름과 기준 정보 일치")
    void 등록된_재료_58종의_이름과_기준_정보_일치(
            String name,
            IngredientCategory category,
            IngredientUnit unit,
            short decimalPlaces,
            IngredientManagementType managementType,
            IngredientStorageMethod storageMethod,
            Integer storageDays,
            short displayOrder
    ) {
        Ingredient ingredient = ingredientRepository.findAllByOrderByCategoryAscDisplayOrderAsc().stream()
                .filter(item -> item.getName().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("등록되지 않은 재료: " + name));

        assertThat(ingredient.getCategory()).isEqualTo(category);
        assertThat(ingredient.getUnit()).isEqualTo(unit);
        assertThat(ingredient.getDecimalPlaces()).isEqualTo(decimalPlaces);
        assertThat(ingredient.getManagementType()).isEqualTo(managementType);
        assertThat(ingredient.getStorageMethod()).isEqualTo(storageMethod);
        assertThat(ingredient.getStorageDays()).isEqualTo(storageDays);
        assertThat(ingredient.getDisplayOrder()).isEqualTo(displayOrder);
    }

    // 등록된 재료의 확정 표시 순서와 전체 목록, 기본 재료의 null 응답 확인
    @Test
    @DisplayName("등록된 재료 58종의 목록 API 응답과 표시 순서 및 null 유지")
    void 등록된_재료_58종의_목록_API_응답과_표시_순서_및_null_유지() throws Exception {
        List<Ingredient> ingredients = ingredientRepository.findAllByOrderByCategoryAscDisplayOrderAsc();
        assertThat(ingredients).hasSize(58);
        assertThat(ingredients).extracting(Ingredient::getName).doesNotHaveDuplicates();
        assertThat(ingredients).extracting(Ingredient::getId).doesNotHaveDuplicates();
        assertThat(ingredients).extracting(ingredient -> ingredient.getCategory().name()).isSorted();
        for (IngredientCategory category : IngredientCategory.values()) {
            assertThat(ingredients).filteredOn(ingredient -> ingredient.getCategory() == category)
                    .extracting(Ingredient::getDisplayOrder).doesNotHaveDuplicates().isSorted();
        }
        assertThat(ingredients).filteredOn(ingredient -> ingredient.getManagementType() == IngredientManagementType.QUANTITY)
                .hasSize(42);
        assertThat(ingredients).filteredOn(ingredient -> ingredient.getManagementType() == IngredientManagementType.PRESENCE)
                .hasSize(16);

        String password = "Dosirock12!";
        User user = userRepository.saveAndFlush(new User(
                "ingredient-seed-" + UUID.randomUUID() + "@example.com",
                passwordEncoder.encode(password), "돌멩이1", Instant.parse("2026-11-15T00:00:00Z")
        ));
        String accessToken = authService.login(new LoginRequest(user.getEmail(), password)).accessToken();

        String response = mockMvc.perform(get("/api/ingredients")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode body = objectMapper.readTree(response);
        JsonNode data = body.path("data");
        JsonNode items = data.path("items");

        assertThat(body.path("success").asBoolean()).isTrue();
        assertThat(body.path("error").isNull()).isTrue();
        assertThat(data.path("totalCount").asInt()).isEqualTo(58);
        assertThat(items.size()).isEqualTo(58);

        for (int index = 0; index < ingredients.size(); index++) {
            Ingredient ingredient = ingredients.get(index);
            JsonNode item = items.get(index);
            assertThat(item.path("id").asLong()).isEqualTo(ingredient.getId());
            assertThat(item.path("name").asString()).isEqualTo(ingredient.getName());
            assertThat(item.path("category").asString()).isEqualTo(ingredient.getCategory().name());
            assertThat(item.path("unit").asString()).isEqualTo(ingredient.getUnit().getSymbol());
            assertThat(item.path("decimalPlaces").asInt()).isEqualTo(ingredient.getDecimalPlaces());
            assertThat(item.path("managementType").asString()).isEqualTo(ingredient.getManagementType().name());

            if (ingredient.getManagementType() == IngredientManagementType.PRESENCE) {
                // isNull로 필드 누락과 명시적인 null 구분
                assertThat(item.path("storageMethod").isNull()).isTrue();
                assertThat(item.path("storageDays").isNull()).isTrue();
            } else {
                assertThat(item.path("storageMethod").asString()).isEqualTo(ingredient.getStorageMethod().name());
                assertThat(item.path("storageDays").asInt()).isEqualTo(ingredient.getStorageDays());
            }
        }
    }
}
