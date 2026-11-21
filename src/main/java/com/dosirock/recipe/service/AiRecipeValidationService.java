package com.dosirock.recipe.service;

import com.dosirock.external.ai.dto.AiValidationResult;
import com.dosirock.recipe.dto.AiRecipeRequest;
import com.dosirock.recipe.dto.AiRecipeRequest.IngredientInput;
import com.dosirock.recipe.dto.AiRecipeResponse;
import com.dosirock.recipe.dto.AiRecipeResponse.Status;
import jakarta.validation.Validator;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

// 상세 조리법의 입력과 응답 형식 및 단계별 사용 재료 ID 검증
@Service
public class AiRecipeValidationService {

    // 내부 입력과 응답 DTO의 필수값 및 중첩 항목 검증
    private final Validator validator;
    // 자동 형 변환 전에 응답 JSON의 실제 자료형 확인
    private final ObjectMapper mapper;
    // 공통 설정을 변경하지 않는 상세 조리법 전용 JSON 변환
    private final ObjectReader reader;

    // 생성자: 추가 필드와 필수값 누락, 소수 ID의 자동 변환 및 여러 JSON 값 연결 거부
    public AiRecipeValidationService(Validator validator, ObjectMapper mapper) {
        this.validator = validator;
        this.mapper = mapper;
        this.reader = mapper.readerFor(AiRecipeResponse.class)
                .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .with(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .without(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
    }

    // 필수 입력과 중복 재료 및 단위를 확인하고 메뉴 재료를 ID별로 반환
    public Map<Long, IngredientInput> validateInput(AiRecipeRequest input) {
        if (input == null) {
            throw new IllegalArgumentException("상세 조리법 입력은 필수입니다.");
        }
        // 중첩 목록 순회 전에 DTO의 필수값과 양수 수량 조건 확인
        List<String> errors = violations(input);
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", errors));
        }
        Map<Long, IngredientInput> ingredients = new LinkedHashMap<>();
        for (IngredientInput ingredient : input.ingredients()) {
            if (ingredients.putIfAbsent(ingredient.ingredientId(), ingredient) != null) {
                throw new IllegalArgumentException("메뉴의 재료 ID는 중복될 수 없습니다.");
            }
            if (!Set.of("g", "ml", "개").contains(ingredient.unit())) {
                throw new IllegalArgumentException("메뉴 재료의 기준 단위를 확인해 주세요.");
            }
        }
        return ingredients;
    }

    // 작성 결과와 조리 단계의 필수값 및 입력 재료 사용 여부를 검사한 결과 반환
    public AiValidationResult<AiRecipeResponse> validate(AiRecipeRequest input, String outputJson) {
        Map<Long, IngredientInput> ingredients = validateInput(input);
        List<String> errors = new ArrayList<>();
        AiRecipeResponse response;
        try {
            // 문자열 숫자나 소수 ID가 DTO 변환 중 자동 보정되지 않도록 먼저 자료형 확인
            JsonNode tree = mapper.reader()
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(outputJson);
            inspectTypes(tree, errors);
            if (!errors.isEmpty()) {
                return new AiValidationResult<>(null, errors);
            }
            response = reader.readValue(tree);
        } catch (JacksonException | IllegalArgumentException exception) {
            return new AiValidationResult<>(
                    null,
                    List.of("response: JSON 형식과 필수 필드 및 추가 필드를 확인해 주세요.")
            );
        }
        // 단계별 재료 ID를 순회하기 전 설명과 목록의 필수값 및 양수 ID 확인
        errors.addAll(violations(response));
        if (!errors.isEmpty()) {
            return new AiValidationResult<>(null, errors);
        }

        // 정상적인 작성 불가는 응답 오류와 구분하여 피드백 재시도 없이 반환
        if (response.status() == Status.UNABLE) {
            if (response.reason() == null || response.reason().isBlank() || !response.steps().isEmpty()) {
                errors.add("response: 작성 불가 시 사유와 빈 단계 목록이 필요합니다.");
            }
            return new AiValidationResult<>(errors.isEmpty() ? response : null, errors);
        }
        if (response.reason() != null || response.steps().isEmpty()) {
            errors.add("response: 작성 성공 시 사유는 null이고 조리 단계가 필요합니다.");
        }

        // 같은 단계의 중복은 거부하고 여러 단계에서 같은 재료를 쓰는 것은 허용
        Set<Long> used = new HashSet<>();
        for (int index = 0; index < response.steps().size(); index++) {
            var step = response.steps().get(index);
            Set<Long> stepIds = new HashSet<>();
            for (Long id : step.ingredientIds()) {
                if (!ingredients.containsKey(id)) {
                    errors.add("response.steps[" + index + "].ingredientIds: 입력에 없는 재료입니다.");
                }
                if (!stepIds.add(id)) {
                    errors.add("response.steps[" + index + "].ingredientIds: 같은 단계의 재료 ID는 중복될 수 없습니다.");
                }
                used.add(id);
            }
        }
        if (!used.containsAll(ingredients.keySet())) {
            errors.add("response.steps: 입력된 모든 재료를 조리 단계에 사용해 주세요.");
        }
        return new AiValidationResult<>(errors.isEmpty() ? response : null, errors);
    }

    // DTO 변환 전에 객체와 문자열, 배열 및 정수 ID의 실제 JSON 자료형 확인
    private void inspectTypes(JsonNode tree, List<String> errors) {
        if (tree == null || !tree.isObject()) {
            errors.add("response: 객체가 필요합니다.");
            return;
        }
        if (!tree.path("status").isString()) {
            errors.add("response.status: 문자열이 필요합니다.");
        }
        JsonNode reason = tree.path("reason");
        if (!reason.isNull() && !reason.isString()) {
            errors.add("response.reason: 문자열 또는 null이 필요합니다.");
        }
        JsonNode steps = tree.path("steps");
        if (!steps.isArray()) {
            errors.add("response.steps: 배열이 필요합니다.");
            return;
        }
        for (int index = 0; index < steps.size(); index++) {
            JsonNode step = steps.path(index);
            String path = "response.steps[" + index + "]";
            if (!step.isObject()) {
                errors.add(path + ": 객체가 필요합니다.");
                continue;
            }
            if (!step.path("instruction").isString()) {
                errors.add(path + ".instruction: 문자열이 필요합니다.");
            }
            JsonNode ids = step.path("ingredientIds");
            if (!ids.isArray()) {
                errors.add(path + ".ingredientIds: 배열이 필요합니다.");
                continue;
            }
            for (JsonNode id : ids) {
                if (!id.isIntegralNumber() || !id.canConvertToLong()) {
                    errors.add(path + ".ingredientIds: 정수 ID가 필요합니다.");
                }
            }
        }
    }

    // DTO의 필수값과 중첩 항목 제약 위반을 경로순 메시지로 반환
    private <T> List<String> violations(T value) {
        return validator.validate(value).stream()
                .map(violation -> violation.getPropertyPath() + ": " + violation.getMessage())
                .sorted()
                .toList();
    }
}
