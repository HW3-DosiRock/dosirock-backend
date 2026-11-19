package com.dosirock.mealplan.service;

import com.dosirock.mealplan.dto.AiMealPlanRequest;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

// 주간 AI 테스트에서 공유하는 고정 입력과 응답 및 검증 자원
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
