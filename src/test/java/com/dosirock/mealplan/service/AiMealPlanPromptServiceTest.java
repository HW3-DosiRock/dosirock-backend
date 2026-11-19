package com.dosirock.mealplan.service;

import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.mealplan.domain.MealPlanIngredientRules;
import com.dosirock.mealplan.dto.AiMealPlanRequest;
import com.dosirock.mealplan.dto.AiMealPlanRequest.AllowedIngredient;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// 기존 지침 이관과 입력 분리, 공통 상비 반찬 및 동적 스키마 검증
class AiMealPlanPromptServiceTest {
    private final WeeklyTestData data = new WeeklyTestData();

    // 검증기 자원 정리
    @AfterEach
    void 자원_정리() {
        data.close();
    }

    // 전체 재료와 보유 상태 및 추천 조건의 구분과 필드 변환 확인
    @Test
    @DisplayName("허용 목록과 보유 상태 및 추천 조건의 분리")
    void 허용_목록과_보유_상태_및_추천_조건의_분리() {
        var request = data.prompt.createRequest(data.input(0));
        JsonNode input = data.mapper.readTree(request.input());
        assertThat(input.path("allowedIngredients").size()).isEqualTo(58);
        JsonNode ingredient = input.path("allowedIngredients")
                .path(0);
        assertThat(ingredient.has("quantityScale")).isTrue();
        assertThat(ingredient.has("decimalPlaces")).isFalse();
        assertThat(input.path("preferences").has("wantedIngredientIds")).isTrue();
        assertThat(input.path("preferences").has("preferredIngredientIds")).isFalse();
        assertThat(input.path("inventory").size()).isEqualTo(data.input(0).inventory().size());
        assertThat(input.path("plan")
                .path("servings").asInt()).isEqualTo(1);
        assertThat(input.has("model")).isFalse();
        assertThat(request.input()).doesNotContain("OPENAI_API_KEY", "DATA_API_KEY", "Authorization", "email", "password", "coupang");
    }

    // 기등록 상품 범위와 승인된 공통 조리 항목 및 비빔밥 예시 보존 확인
    @Test
    @DisplayName("기존 보완 지침과 비빔밥 및 상품 범위 반영")
    void 기존_보완_지침과_비빔밥_및_상품_범위_반영() {
        var request = data.prompt.createRequest(data.input(0));
        assertThat(request.instructions()).contains("비빔밥", "물과 식용유", "식초", "월~화", "주 1~2일", "간결한", "readySideIngredientIds");
        assertThat(request.input()).contains("육수용 대멸", "척아이롤", "황태채", "조미김", "육계");
    }

    // 실제 재료 ID를 이용한 공통 규칙과 단일 정책 출처 확인
    @Test
    @DisplayName("비연속 재료 ID의 상비 반찬 식별")
    void 비연속_재료_ID의_상비_반찬_식별() {
        List<AllowedIngredient> ingredients = List.of(
                new AllowedIngredient(901L, "김치", "g", 0, IngredientManagementType.QUANTITY),
                new AllowedIngredient(705L, "맛김", "g", 0, IngredientManagementType.QUANTITY),
                new AllowedIngredient(3L, "양파", "g", 0, IngredientManagementType.QUANTITY)
        );
        assertThat(MealPlanIngredientRules.resolveReadySideIds(ingredients))
                .isEqualTo(Set.of(901L, 705L));
        assertThatThrownBy(() -> MealPlanIngredientRules.resolveReadySideIds(List.of(
                ingredients.get(0), ingredients.get(0), ingredients.get(1)
        )))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 정책 재료의 이름 변경을 조용히 무시하지 않는 실패 확인
    @ParameterizedTest
    @ValueSource(strings = {"김치", "맛김"})
    @DisplayName("상비 반찬 기준 이름 누락의 명시적 거부")
    void 상비_반찬_기준_이름_누락의_명시적_거부(String name) {
        ObjectNode input = data.inputTree(0);
        for (JsonNode ingredient : input.path("allowedIngredients")) {
            if (name.equals(ingredient.path("name").asString(""))) {
                ((ObjectNode) ingredient).put("name", "변경된 이름");
            }
        }
        AiMealPlanRequest request = data.mapper.treeToValue(input, AiMealPlanRequest.class);
        assertThatThrownBy(() -> data.prompt.createRequest(request)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> data.validation.validateInput(request)).isInstanceOf(IllegalArgumentException.class);
    }

    // ID가 바뀐 스냅샷의 스키마 반영과 원본 템플릿 불변 확인
    @Test
    @DisplayName("동적 허용 ID와 상비 반찬 ID 및 스키마 독립성")
    void 동적_허용_ID와_상비_반찬_ID_및_스키마_독립성() {
        var original = data.prompt.createRequest(data.input(0));
        ObjectNode input = data.inputTree(0);
        for (JsonNode ingredient : input.path("allowedIngredients")) {
            ObjectNode value = (ObjectNode) ingredient;
            value.put("ingredientId", value.path("ingredientId").asLong() + 1000);
        }
        input.putArray("inventory");
        input.putArray("priorityIngredientIds");
        input.putArray("preferredIngredientIds");
        var shifted = data.prompt.createRequest(data.mapper.treeToValue(input, AiMealPlanRequest.class));
        String originalSchema = original.schema().toString();
        assertThat(shifted.schema().toString()).isNotEqualTo(originalSchema);
        assertThat(data.prompt.createRequest(data.input(0)).schema().toString()).isEqualTo(originalSchema);
        JsonNode ready = data.mapper.readTree(shifted.input())
                .path("readySideIngredientIds");
        assertThat(ready.toString()).contains(Long.toString(data.id("김치") + 1000), Long.toString(data.id("맛김") + 1000));
        assertThat(shifted.schema().path("$defs")
                .path("dish")
                .path("properties")
                .path("ingredients")
                .path("items")
                .path("properties")
                .path("ingredientId")
                .path("enum").size()).isEqualTo(58);
        assertThat(shifted.schema().path("properties")
                .path("days")
                .path("items")
                .path("properties")
                .path("readySides")
                .path("items")
                .path("properties")
                .path("ingredientId")
                .path("enum").toString()).isEqualTo(ready.toString());
    }

    // 피드백을 지침과 구분된 데이터로 전달하고 최초 요청 보존 확인
    @Test
    @DisplayName("직전 응답과 오류 피드백 구성 및 최초 요청 유지")
    void 직전_응답과_오류_피드백_구성_및_최초_요청_유지() {
        var original = data.prompt.createRequest(data.input(0));
        var retry = data.prompt.createRetryRequest(data.input(0), "invalid", List.of("days[0]: 구성 오류"));
        JsonNode feedback = data.mapper.readTree(retry.input())
                .path("validationFeedback");
        assertThat(feedback.path("previousOutput").asString("")).isEqualTo("invalid");
        assertThat(feedback.path("errors").size()).isEqualTo(1);
        assertThat(data.mapper.readTree(original.input()).has("validationFeedback")).isFalse();
        assertThat(retry.schema()).isEqualTo(original.schema());
    }
}

// 두 순수 Service 테스트에서 공유하는 고정 자료와 검증 자원
final class WeeklyTestData implements AutoCloseable {
    final JsonMapper mapper = JsonMapper.builder().build();
    private final ValidatorFactory factory = Validation.buildDefaultValidatorFactory();
    final AiMealPlanValidationService validation = new AiMealPlanValidationService(factory.getValidator(), mapper);
    final AiMealPlanPromptService prompt = new AiMealPlanPromptService(mapper, validation);
    private final JsonNode fixture;

    // 생성자: 비밀정보 없는 고정 입력과 응답 읽기
    WeeklyTestData() {
        try (var stream = getClass().getResourceAsStream("/ai/weekly-cases.json")) {
            if (stream == null) {
                throw new IllegalStateException("주간 제안 테스트 자료가 없습니다.");
            }
            fixture = mapper.readTree(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    // 호출별 독립적인 입력 원문 생성
    ObjectNode inputTree(int index) {
        ObjectNode input = (ObjectNode) fixture.path("cases")
                .path(index)
                .path("input").deepCopy();
        input.set("allowedIngredients", fixture.path("allowedIngredients").deepCopy());
        return input;
    }

    // 입력 원문을 내부 스냅샷으로 변환
    AiMealPlanRequest input(int index) {
        return mapper.treeToValue(inputTree(index), AiMealPlanRequest.class);
    }

    // 원본 기록을 변경하지 않는 응답 사본
    ObjectNode plan(int index) {
        return (ObjectNode) fixture.path("cases")
                .path(index)
                .path("response").deepCopy();
    }

    // 시드 순서와 분리한 테스트 재료 식별
    long id(String name) {
        return input(0).allowedIngredients().stream()
                .filter(item -> name.equals(item.name()))
                .findFirst().orElseThrow().ingredientId();
    }

    // Bean Validation 자원 정리
    @Override
    public void close() {
        factory.close();
    }
}
