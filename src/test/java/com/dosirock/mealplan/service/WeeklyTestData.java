package com.dosirock.mealplan.service;

import com.dosirock.mealplan.dto.AiMealPlanDayRequest;
import com.dosirock.mealplan.dto.AiMealPlanRequest;
import com.dosirock.mealplan.dto.AiMealPlanResponse;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;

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

    // 다른 테스트에 영향을 주지 않는 입력 JSON 사본 생성
    ObjectNode inputTree(int index) {
        ObjectNode input = (ObjectNode) fixture.path("cases")
                .path(index)
                .path("input").deepCopy();
        input.set("allowedIngredients", fixture.path("allowedIngredients").deepCopy());
        return input;
    }

    // 입력 JSON 사본을 AI 요청 객체로 변환
    AiMealPlanRequest input(int index) {
        return mapper.treeToValue(inputTree(index), AiMealPlanRequest.class);
    }

    // 원본 기록을 변경하지 않는 응답 사본
    ObjectNode plan(int index) {
        return (ObjectNode) fixture.path("cases")
                .path(index)
                .path("response").deepCopy();
    }

    // 기존 주간 구성을 내부 응답 타입으로 변환
    AiMealPlanResponse response(int index) {
        return mapper.treeToValue(plan(index), AiMealPlanResponse.class);
    }

    // 저장된 조건과 기존 전체 구성을 가진 요일별 계획 다시 제안 입력
    AiMealPlanDayRequest dayRequest(int index, DayOfWeek dayOfWeek) {
        return new AiMealPlanDayRequest(input(index), response(index), dayOfWeek);
    }

    // 기존 구성의 재료를 유지하고 다른 메뉴 이름을 가진 교체용 하루 응답 사본
    ObjectNode replacementDay(int index, DayOfWeek dayOfWeek) {
        ObjectNode day = (ObjectNode) plan(index).path("days")
                .path(dayOfWeek.getValue() - 1).deepCopy();
        for (JsonNode dish : day.path("dishes")) {
            ((ObjectNode) dish).put("name", "새 " + dish.path("name").asString());
        }
        if (!day.path("soup").isNull()) {
            ObjectNode soup = (ObjectNode) day.path("soup");
            soup.put("name", "새 " + soup.path("name").asString());
        }
        return day;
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
