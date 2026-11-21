package com.dosirock.recipe;

import com.dosirock.recipe.dto.AiRecipeRequest;
import com.dosirock.recipe.service.AiRecipePromptService;
import com.dosirock.recipe.service.AiRecipeValidationService;
import com.dosirock.recipe.service.RecipeMeasurementService;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

// 상세 조리법 테스트에서 공유하는 메뉴 입력과 응답 및 검증 자원
public final class RecipeTestData implements AutoCloseable {

    public final JsonMapper mapper = JsonMapper.builder().build();
    private final ValidatorFactory factory = Validation.buildDefaultValidatorFactory();
    public final AiRecipeValidationService validation = new AiRecipeValidationService(factory.getValidator(), mapper);
    public final AiRecipePromptService prompt = new AiRecipePromptService(
            mapper,
            validation,
            new RecipeMeasurementService(mapper)
    );
    private final JsonNode cases;

    // 생성자: 인증 정보가 없는 고정 메뉴 입력과 조리 단계 읽기
    public RecipeTestData() {
        try (var stream = getClass().getResourceAsStream("/ai/recipe-cases.json")) {
            if (stream == null) {
                throw new IllegalStateException("상세 조리법 테스트 자료가 없습니다.");
            }
            cases = mapper.readTree(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    // 사례 이름에 해당하는 메뉴 입력 반환
    public AiRecipeRequest input(String id) {
        return mapper.treeToValue(inputTree(id), AiRecipeRequest.class);
    }

    // 테스트마다 독립적으로 변경할 수 있는 메뉴 입력 사본 반환
    public ObjectNode inputTree(String id) {
        return (ObjectNode) find(id).path("input").deepCopy();
    }

    // 테스트마다 독립적으로 변경할 수 있는 조리 단계 응답 사본 반환
    public ObjectNode output(String id) {
        return (ObjectNode) find(id).path("output").deepCopy();
    }

    // 고정 자료의 사례 이름 조회, 없는 이름은 테스트 준비 오류로 처리
    private JsonNode find(String id) {
        for (JsonNode item : cases) {
            if (id.equals(item.path("id").asString())) {
                return item;
            }
        }
        throw new IllegalArgumentException("상세 조리법 테스트 사례가 없습니다: " + id);
    }

    // ValidatorFactory 종료로 테스트 검증 자원 정리
    @Override
    public void close() {
        factory.close();
    }
}
