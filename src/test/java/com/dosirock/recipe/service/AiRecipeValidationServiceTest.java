package com.dosirock.recipe.service;

import com.dosirock.recipe.RecipeTestData;
import com.dosirock.recipe.dto.AiRecipeRequest;
import com.dosirock.recipe.dto.AiRecipeResponse.Status;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// 상세 조리법의 정상과 작성 불가 응답, JSON 형식 및 재료 ID 검증
class AiRecipeValidationServiceTest {

    private final RecipeTestData data = new RecipeTestData();

    // 입력 검증에 사용한 ValidatorFactory 자원 정리
    @AfterEach
    void 자원_정리() {
        data.close();
    }

    // 기존 실제 응답과 국 모의 응답을 현재 자료형 및 재료 ID 기준으로 검증
    @ParameterizedTest
    @ValueSource(strings = {"meat", "vegetable", "egg-empty", "soup"})
    @DisplayName("저장된 조리법과 국 모의 응답의 구조 검증")
    void 저장된_조리법과_국_모의_응답의_구조_검증(String id) {
        var result = data.validation.validate(data.input(id), data.output(id).toString());

        assertThat(result.errors()).isEmpty();
        assertThat(result.isValid()).isTrue();
        assertThat(result.response().status()).isEqualTo(Status.OK);
    }

    // 작성 불가 사유와 빈 단계 목록을 검증된 응답으로 구분하는지 확인
    @Test
    @DisplayName("정상적인 작성 불가 결과 허용")
    void 정상적인_작성_불가_결과_허용() {
        var result = data.validation.validate(data.input("meat"), """
                {"status":"UNABLE","reason":"입력 재료로 해당 메뉴를 작성할 수 없습니다.","steps":[]}
                """);

        assertThat(result.isValid()).isTrue();
        assertThat(result.response().status()).isEqualTo(Status.UNABLE);
        assertThat(result.response().steps()).isEmpty();
    }

    // 결과 구분에 맞지 않는 사유와 단계 목록 거부 검증
    @ParameterizedTest
    @ValueSource(strings = {
            "{\"status\":\"OK\",\"reason\":null,\"steps\":[]}",
            "{\"status\":\"UNABLE\",\"reason\":null,\"steps\":[]}",
            "{\"status\":\"UNABLE\",\"reason\":\" \",\"steps\":[]}",
            "{\"status\":\"UNABLE\",\"reason\":\"사유\",\"steps\":[{\"instruction\":\"기다린다.\",\"ingredientIds\":[]}]}"
    })
    @DisplayName("작성 결과별 사유와 단계 조건 불일치 거부")
    void 작성_결과별_사유와_단계_조건_불일치_거부(String json) {
        var result = data.validation.validate(data.input("meat"), json);

        assertThat(result.isValid()).isFalse();
        assertThat(result.response()).isNull();
        assertThat(result.errors()).isNotEmpty();
    }

    // 정상 조리 단계가 있어도 성공 응답의 사유는 null이어야 하는지 검증
    @Test
    @DisplayName("작성 성공 응답의 불필요한 사유 거부")
    void 작성_성공_응답의_불필요한_사유_거부() {
        ObjectNode output = data.output("meat");
        output.put("reason", "작성 완료");

        assertThat(data.validation.validate(data.input("meat"), output.toString()).isValid()).isFalse();
    }

    // JSON 이외의 값과 여러 응답을 붙인 입력을 정상 응답으로 보정하지 않는지 검증
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "not json", "null", "[]", "\"문자열\"", "{}", "{} {}"})
    @DisplayName("잘못된 JSON과 객체 이외 응답 거부")
    void 잘못된_JSON과_객체_이외_응답_거부(String json) {
        assertThat(data.validation.validate(data.input("meat"), json).isValid()).isFalse();
    }

    // 문자열 숫자와 소수 ID 및 범위를 넘는 ID의 자동 변환 거부 검증
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "/status | 1",
            "/status | null",
            "/status | \"UNKNOWN\"",
            "/reason | 1",
            "/steps | null",
            "/steps | {}",
            "/steps/0 | null",
            "/steps/0/instruction | 123",
            "/steps/0/instruction | \" \"",
            "/steps/0/ingredientIds | null",
            "/steps/0/ingredientIds | 1",
            "/steps/0/ingredientIds/0 | null",
            "/steps/0/ingredientIds/0 | 0",
            "/steps/0/ingredientIds/0 | -1",
            "/steps/0/ingredientIds/0 | 1.0",
            "/steps/0/ingredientIds/0 | \"1\"",
            "/steps/0/ingredientIds/0 | 9223372036854775808"
    })
    @DisplayName("응답 필드 자료형과 필수값 오류 거부")
    void 응답_필드_자료형과_필수값_오류_거부(String pointer, String json) {
        ObjectNode output = data.output("meat");
        변경(output, pointer, json);

        assertThat(data.validation.validate(data.input("meat"), output.toString()).isValid()).isFalse();
    }

    // 추가 필드와 수량을 응답에 넣어도 조용히 무시하지 않는지 검증
    @ParameterizedTest
    @ValueSource(strings = {"", "/steps/0"})
    @DisplayName("응답의 추가 필드 거부")
    void 응답의_추가_필드_거부(String pointer) {
        ObjectNode output = data.output("meat");
        ((ObjectNode) output.at(pointer)).put("quantity", 100);

        assertThat(data.validation.validate(data.input("meat"), output.toString()).isValid()).isFalse();
    }

    // reason의 명시적 null도 필수 필드이므로 누락 시 거부하는지 검증
    @ParameterizedTest
    @ValueSource(strings = {"/status", "/reason", "/steps", "/steps/0/instruction", "/steps/0/ingredientIds"})
    @DisplayName("응답 필수 필드 누락 거부")
    void 응답_필수_필드_누락_거부(String pointer) {
        ObjectNode output = data.output("meat");
        int split = pointer.lastIndexOf('/');
        ((ObjectNode) output.at(pointer.substring(0, split))).remove(pointer.substring(split + 1));

        assertThat(data.validation.validate(data.input("meat"), output.toString()).isValid()).isFalse();
    }

    // 한 단계의 중복 ID와 입력 밖의 양수 ID를 각각 거부하는지 검증
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("같은 단계의 중복 ID와 입력 밖 재료 거부")
    void 같은_단계의_중복_ID와_입력_밖_재료_거부(boolean duplicate) {
        ObjectNode output = data.output("meat");
        ArrayNode ids = (ArrayNode) output.path("steps")
                .path(0)
                .path("ingredientIds");
        ids.add(duplicate ? ids.path(0).asLong() : Long.MAX_VALUE);

        var result = data.validation.validate(data.input("meat"), output.toString());

        assertThat(result.errors().toString()).contains(duplicate ? "중복" : "입력에 없는");
        assertThat(result.response()).isNull();
    }

    // 마지막 담기 단계까지 특정 재료 ID를 제거한 응답의 사용 누락 거부 검증
    @Test
    @DisplayName("전체 단계의 입력 재료 사용 누락 거부")
    void 전체_단계의_입력_재료_사용_누락_거부() {
        ObjectNode output = data.output("meat");
        Long omitted = data.input("meat").ingredients().get(0).ingredientId();
        for (JsonNode step : output.path("steps")) {
            ArrayNode ids = (ArrayNode) step.path("ingredientIds");
            for (int index = ids.size() - 1; index >= 0; index--) {
                if (ids.path(index).asLong() == omitted) {
                    ids.remove(index);
                }
            }
        }

        assertThat(data.validation.validate(data.input("meat"), output.toString()).errors().toString())
                .contains("모든 재료");
    }

    // 단계 사이의 재료 반복과 재료를 다루지 않는 대기 단계 허용 검증
    @Test
    @DisplayName("여러 단계의 같은 재료 사용과 빈 대기 단계 허용")
    void 여러_단계의_같은_재료_사용과_빈_대기_단계_허용() {
        ObjectNode output = data.output("meat");
        ObjectNode waiting = ((ArrayNode) output.path("steps")).addObject();
        waiting.put("instruction", "잠시 기다린다.");
        waiting.putArray("ingredientIds");

        assertThat(data.validation.validate(data.input("meat"), output.toString()).isValid()).isTrue();
    }

    // 입력의 중첩 필수값과 양수 수량, 기준 단위 오류를 외부 호출 전에 거부하는지 검증
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "/name | \" \"",
            "/ingredients | null",
            "/ingredients | []",
            "/ingredients/0 | null",
            "/ingredients/0/ingredientId | 0",
            "/ingredients/0/name | \" \"",
            "/ingredients/0/quantity | null",
            "/ingredients/0/quantity | 0",
            "/ingredients/0/quantity | 100000",
            "/ingredients/0/unit | \"kg\""
    })
    @DisplayName("메뉴 입력의 필수값과 수량 및 단위 오류 거부")
    void 메뉴_입력의_필수값과_수량_및_단위_오류_거부(String pointer, String json) {
        ObjectNode tree = data.inputTree("meat");
        변경(tree, pointer, json);
        AiRecipeRequest input = data.mapper.treeToValue(tree, AiRecipeRequest.class);

        assertThatThrownBy(() -> data.validation.validateInput(input)).isInstanceOf(IllegalArgumentException.class);
    }

    // 입력 자체의 누락과 같은 재료 ID를 여러 번 전달한 경우 거부 검증
    @Test
    @DisplayName("메뉴 입력 누락과 재료 ID 중복 거부")
    void 메뉴_입력_누락과_재료_ID_중복_거부() {
        ObjectNode tree = data.inputTree("meat");
        ArrayNode amounts = (ArrayNode) tree.path("ingredients");
        amounts.add(amounts.path(0).deepCopy());
        AiRecipeRequest input = data.mapper.treeToValue(tree, AiRecipeRequest.class);

        assertThatThrownBy(() -> data.validation.validateInput(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> data.validation.validateInput(input))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("중복");
    }

    // 검증 대상 객체 또는 배열의 한 필드를 테스트 값으로 교체
    private void 변경(ObjectNode tree, String pointer, String json) {
        int split = pointer.lastIndexOf('/');
        JsonNode parent = tree.at(pointer.substring(0, split));
        String field = pointer.substring(split + 1);
        JsonNode value = data.mapper.readTree(json);
        if (parent.isArray()) {
            ((ArrayNode) parent).set(Integer.parseInt(field), value);
        } else {
            ((ObjectNode) parent).set(field, value);
        }
    }
}
