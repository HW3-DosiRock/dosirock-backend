package com.dosirock.recipe.service;

import com.dosirock.external.ai.dto.OpenAiRequest;
import com.dosirock.recipe.dto.AiRecipeRequest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

// 저장된 메뉴의 재료와 상품 범위 및 계량 안내를 전달하는 상세 조리법 AI 요청 구성
@Service
public class AiRecipePromptService {

    // 메뉴 입력과 응답 형식의 JSON 변환
    private final ObjectMapper mapper;
    // 외부 호출 전 메뉴 입력의 필수값과 재료 기준 확인
    private final AiRecipeValidationService validation;
    // 양념의 숟가락 계량과 기준 수량을 함께 표시하는 안내
    private final RecipeMeasurementService measurement;
    // 메뉴가 바뀌어도 같은 조리 원칙을 적용할 지침
    private final String instructions;
    // 요청마다 복사해 허용 재료 ID를 반영할 기본 응답 형식
    private final JsonNode schema;
    // 주간 계획과 같은 재료별 상품 범위
    private final JsonNode productScopes;

    // 생성자: 실행 파일에 포함된 프롬프트와 JSON 파일을 UTF-8로 읽기
    public AiRecipePromptService(
            ObjectMapper mapper,
            AiRecipeValidationService validation,
            RecipeMeasurementService measurement
    ) {
        this.mapper = mapper;
        this.validation = validation;
        this.measurement = measurement;
        this.instructions = resource("recipe-prompt.txt");
        this.schema = mapper.readTree(resource("recipe-response.schema.json"));
        this.productScopes = mapper.readTree(resource("ingredient-product-scopes.json"));
    }

    // 메뉴에 저장된 재료만 사용하도록 입력과 허용 ID를 반영한 요청 생성
    public OpenAiRequest createRequest(AiRecipeRequest request) {
        var ingredients = validation.validateInput(request);

        // 재고와 가격을 제외하고 메뉴 이름과 기준 수량 및 필요한 상품 범위만 전달
        ObjectNode input = mapper.createObjectNode();
        input.put("name", request.name());
        var amounts = input.putArray("ingredients");
        for (var ingredient : ingredients.values()) {
            ObjectNode amount = amounts.addObject();
            amount.put("ingredientId", ingredient.ingredientId());
            amount.put("name", ingredient.name());
            amount.put("quantity", ingredient.quantity());
            amount.put("unit", ingredient.unit());
            // 재료별 환산 기준과 기존 수량으로 계산한 계량 안내만 추가
            String hint = measurement.measurementHint(
                    ingredient.name(),
                    ingredient.quantity(),
                    ingredient.unit()
            );
            if (hint != null) {
                amount.put("measurementHint", hint);
            }
            if (productScopes.has(ingredient.name())) {
                amount.set("productScope", productScopes.path(ingredient.name()));
            }
        }

        // 다른 메뉴의 요청에 허용 ID가 남지 않도록 기본 응답 형식을 복사한 뒤 수정
        ObjectNode outputSchema = (ObjectNode) schema.deepCopy();
        ((ObjectNode) outputSchema.path("properties")
                .path("steps")
                .path("items")
                .path("properties")
                .path("ingredientIds")
                .path("items"))
                .set("enum", mapper.valueToTree(ingredients.keySet()));
        return new OpenAiRequest(
                instructions,
                mapper.writeValueAsString(input),
                "recipe",
                outputSchema
        );
    }

    // 프롬프트와 JSON 파일 누락 시 애플리케이션 시작 실패로 처리
    private String resource(String name) {
        try (var stream = new ClassPathResource("ai/" + name).getInputStream()) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new IllegalStateException("상세 조리법 설정 파일을 읽을 수 없습니다: " + name, exception);
        }
    }
}
