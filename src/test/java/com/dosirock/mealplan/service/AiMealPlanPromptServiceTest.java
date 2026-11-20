package com.dosirock.mealplan.service;

import com.dosirock.external.ai.dto.OpenAiRequest;
import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.mealplan.domain.MealPlanIngredientRules;
import com.dosirock.mealplan.dto.AiMealPlanRequest;
import com.dosirock.mealplan.dto.AiMealPlanRequest.AllowedIngredient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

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

    // 조리 재료와 상비 반찬의 출력 스키마 및 프롬프트에 같은 필요량 상한 반영 검증
    @Test
    @DisplayName("필요량 상한의 프롬프트와 응답 스키마 반영")
    void 필요량_상한의_프롬프트와_응답_스키마_반영() {
        var request = data.prompt.createRequest(data.input(0));

        assertThat(request.instructions()).contains("0 초과 99,999 이하");
        assertThat(request.schema().path("$defs")
                .path("dish")
                .path("properties")
                .path("ingredients")
                .path("items")
                .path("properties")
                .path("quantity")
                .path("maximum").asInt()).isEqualTo(99999);
        assertThat(request.schema().path("properties")
                .path("days")
                .path("items")
                .path("properties")
                .path("readySides")
                .path("items")
                .path("properties")
                .path("quantity")
                .path("maximum").asInt()).isEqualTo(99999);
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
        String originalInput = original.input();
        String originalSchema = original.schema().toString();
        var retry = data.prompt.createRetryRequest(original, "invalid", List.of("days[0]: 구성 오류"));
        ObjectNode retryInput = (ObjectNode) data.mapper.readTree(retry.input());
        JsonNode feedback = retryInput.path("validationFeedback");
        assertThat(feedback.path("previousOutput").asString("")).isEqualTo("invalid");
        assertThat(feedback.path("errors").get(0).asString()).isEqualTo("days[0]: 구성 오류");
        retryInput.remove("validationFeedback");
        assertThat(retryInput).isEqualTo(data.mapper.readTree(originalInput));
        assertThat(retry.instructions()).isEqualTo(original.instructions());
        assertThat(retry.schemaName()).isEqualTo(original.schemaName());
        assertThat(retry.schema().toString()).isEqualTo(originalSchema);
        assertThat(original.input()).isEqualTo(originalInput);
        assertThat(original.schema().toString()).isEqualTo(originalSchema);
        assertThat(data.mapper.readTree(original.input()).has("validationFeedback")).isFalse();
    }

    // 최초 생성 형식 밖의 입력 정보와 별도 지침 및 스키마 이름도 재시도에 보존하는지 검증
    @Test
    @DisplayName("완성된 요청의 부가 입력과 지침 및 스키마 이름 유지")
    void 완성된_요청의_부가_입력과_지침_및_스키마_이름_유지() {
        var base = data.prompt.createRequest(data.input(0));
        ObjectNode input = (ObjectNode) data.mapper.readTree(base.input());
        input.set("previousPlan", data.plan(0));
        input.put("dayOfWeek", "WEDNESDAY");
        OpenAiRequest original = new OpenAiRequest(
                "기존 구성을 유지하는 지침",
                data.mapper.writeValueAsString(input),
                "custom_meal_plan",
                base.schema()
        );

        OpenAiRequest retry = data.prompt.createRetryRequest(original, "invalid", List.of("구성 오류"));

        ObjectNode retryInput = (ObjectNode) data.mapper.readTree(retry.input());
        retryInput.remove("validationFeedback");
        assertThat(retryInput).isEqualTo(input);
        assertThat(retry.instructions()).isEqualTo(original.instructions());
        assertThat(retry.schemaName()).isEqualTo(original.schemaName());
        assertThat(retry.schema()).isEqualTo(original.schema());
        assertThat(data.mapper.readTree(original.input()).has("validationFeedback")).isFalse();
    }

    // 재시도에 필요한 원본 요청과 직전 출력 및 오류 목록 누락 거부 검증
    @Test
    @DisplayName("재시도 요청의 필수값 누락과 빈 오류 목록 거부")
    void 재시도_요청의_필수값_누락과_빈_오류_목록_거부() {
        var original = data.prompt.createRequest(data.input(0));

        assertThatThrownBy(() -> data.prompt.createRetryRequest(null, "invalid", List.of("구성 오류")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> data.prompt.createRetryRequest(original, null, List.of("구성 오류")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> data.prompt.createRetryRequest(original, "invalid", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> data.prompt.createRetryRequest(original, "invalid", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
