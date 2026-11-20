package com.dosirock.mealplan.service;

import com.dosirock.external.ai.dto.OpenAiRequest;
import com.dosirock.mealplan.domain.MealPlanIngredientRules;
import com.dosirock.mealplan.dto.AiMealPlanDayRequest;
import com.dosirock.mealplan.dto.AiMealPlanRequest;
import com.dosirock.mealplan.dto.AiMealPlanRequest.AllowedIngredient;
import com.dosirock.mealplan.dto.AiMealPlanResponse;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.util.List;
import java.util.Map;

// 주간 전체와 요일별 AI 제안의 지침과 입력 및 허용 ID 기반 응답 스키마 구성
@Service
public class AiMealPlanPromptService {

    private final ObjectMapper mapper;
    // 입력 검증과 재료 기준 구성을 공유
    private final AiMealPlanValidationService validation;
    // 기동 시 한 번 읽어 호출마다 재사용하는 저장소 지침과 스키마 및 상품 범위
    private final String weeklyInstructions;
    // 공통 규칙에 대상 하루의 생성 지시를 더한 요일별 지침
    private final String dailyInstructions;
    private final JsonNode schema;
    private final JsonNode productScopes;

    // 생성자: 저장소의 지침과 스키마 및 상품 범위 읽기
    public AiMealPlanPromptService(ObjectMapper mapper, AiMealPlanValidationService validation) {
        this.mapper = mapper;
        this.validation = validation;
        String common = resource("mealplan-common-prompt.txt");
        this.weeklyInstructions = common + "\n" + resource("weekly-prompt.txt");
        this.dailyInstructions = common + "\n" + resource("daily-prompt.txt");
        this.schema = mapper.readTree(resource("weekly-response.schema.json"));
        this.productScopes = mapper.readTree(resource("ingredient-product-scopes.json"));
    }

    // 검증한 스냅샷으로 최초 단일 호출 입력 구성
    public OpenAiRequest createRequest(AiMealPlanRequest request) {
        return createBaseRequest(request, validation.validateInput(request));
    }

    // 세 생성 경로에 공통인 재료와 보유 상태 및 조건 입력과 동적 주간 스키마 구성
    private OpenAiRequest createBaseRequest(AiMealPlanRequest request, Map<Long, AllowedIngredient> ingredients) {
        var readyIds = MealPlanIngredientRules.resolveReadySideIds(request.allowedIngredients());
        // 상품 범위 파일의 재료 이름이 허용 목록과 어긋나면 해당 안내가 프롬프트에서 누락되므로 호출 시 확인
        productScopes.properties().forEach(entry -> {
            if (ingredients.values().stream().noneMatch(ingredient ->
                    entry.getKey().equals(ingredient.name()))) {
                throw new IllegalArgumentException("상품 범위 기준 재료 누락: " + entry.getKey());
            }
        });
        ObjectNode input = mapper.createObjectNode();
        // 보유 여부와 무관한 전체 허용 재료 구성
        // 허용 소수 자릿수의 필드명을 서버의 decimalPlaces에서 AI 입력의 quantityScale로 변경
        ArrayNode allowed = input.putArray("allowedIngredients");
        for (var ingredient : ingredients.values()) {
            ObjectNode item = allowed.addObject();
            item.put("ingredientId", ingredient.ingredientId());
            item.put("name", ingredient.name());
            item.put("unit", ingredient.unit());
            item.put("quantityScale", ingredient.decimalPlaces());
            item.put("managementType", ingredient.managementType().name());
            // 부위나 가공 형태의 제한이 있는 재료에만 상품 범위 추가
            if (productScopes.has(ingredient.name())) {
                item.set("productScope", productScopes.path(ingredient.name()));
            }
        }
        // 허용 목록과 분리한 보유 상태 구성, 수량 재료는 보유량과 단위, 기본 재료는 보유 여부 전달
        ArrayNode inventory = input.putArray("inventory");
        for (var owned : request.inventory()) {
            ObjectNode item = inventory.addObject().put("ingredientId", owned.ingredientId());
            if (owned.quantity() != null) {
                item.put("quantity", owned.quantity());
                item.put("unit", ingredients.get(owned.ingredientId()).unit());
            } else {
                item.put("present", owned.present());
            }
        }
        // 추천 조건 별도 구성
        // 먹고 싶은 재료 ID 목록의 필드명을 서버의 preferredIngredientIds에서 AI 입력의 wantedIngredientIds로 변경
        ObjectNode preferences = input.putObject("preferences");
        preferences.set("priorityIngredientIds", mapper.valueToTree(request.priorityIngredientIds()));
        preferences.set("wantedIngredientIds", mapper.valueToTree(request.preferredIngredientIds()));
        preferences.put("includeSoup", request.includeSoup());
        // 대상 주와 인분 및 월~금의 고정 순서 전달
        ObjectNode plan = input.putObject("plan");
        plan.put("weekStartDate", request.weekStartDate().toString());
        plan.put("servings", request.servings());
        plan.set("weekdays", mapper.valueToTree(List.of(
                DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY
        )));
        // 프롬프트와 응답 스키마에 공통으로 사용할 상비 반찬 ID 전달
        input.set("readySideIngredientIds", mapper.valueToTree(readyIds.stream().sorted().toList()));

        // 원본 템플릿을 변경하지 않고 호출별 사본에 실제 ID 반영
        ObjectNode outputSchema = (ObjectNode) schema.deepCopy();
        ((ObjectNode) outputSchema.path("$defs")
                .path("dish")
                .path("properties")
                .path("ingredients")
                .path("items")
                .path("properties")
                .path("ingredientId"))
                .set("enum", mapper.valueToTree(ingredients.keySet()));
        ((ObjectNode) outputSchema.path("properties")
                .path("days")
                .path("items")
                .path("properties")
                .path("readySides")
                .path("items")
                .path("properties")
                .path("ingredientId"))
                .set("enum", mapper.valueToTree(readyIds.stream().sorted().toList()));
        return new OpenAiRequest(
                weeklyInstructions,
                mapper.writeValueAsString(input),
                "weekly_meal_plan",
                outputSchema
        );
    }

    // 기존 전체 구성과 새 추천 조건을 반영한 주간 전체 다시 제안 요청 구성
    public OpenAiRequest createRegenerationRequest(AiMealPlanRequest request, AiMealPlanResponse previousPlan) {
        OpenAiRequest original = createRequest(request);
        validation.validatePreviousPlan(request, previousPlan);
        ObjectNode input = (ObjectNode) mapper.readTree(original.input());
        input.set("previousPlan", mapper.valueToTree(previousPlan));
        return new OpenAiRequest(
                original.instructions(),
                mapper.writeValueAsString(input),
                original.schemaName(),
                original.schema()
        );
    }

    // 유지할 요일과 교체할 하루를 구분한 요일별 요청 및 단일 객체 응답 스키마 구성
    public OpenAiRequest createDayRequest(AiMealPlanDayRequest request) {
        var ingredients = validation.validateDayInput(request);
        OpenAiRequest original = createBaseRequest(request.input(), ingredients);
        ObjectNode input = (ObjectNode) mapper.readTree(original.input());

        // 주간 전체를 중복 전송하지 않고 유지할 4일과 교체 전 하루로 나누어 전달
        input.put("dayOfWeek", request.dayOfWeek().name());
        input.set("retainedDays", mapper.valueToTree(request.previousPlan().days().stream()
                .filter(day -> day.weekday() != request.dayOfWeek())
                .toList()));
        input.set("previousDay", mapper.valueToTree(request.previousPlan().days().get(request.dayOfWeek().getValue() - 1)));
        input.set("excludedMenuNames", mapper.valueToTree(validation.previousMenuNames(request.previousPlan())));
        ((ObjectNode) input.path("plan")).set("weekdays", mapper.valueToTree(List.of(request.dayOfWeek())));

        // 하루 정의의 내부 참조가 새 루트에서도 해석되도록 공통 정의를 함께 복사
        ObjectNode outputSchema = (ObjectNode) original.schema().path("properties")
                .path("days")
                .path("items").deepCopy();
        outputSchema.set("$defs", original.schema().path("$defs").deepCopy());
        ((ObjectNode) outputSchema.path("properties")
                .path("weekday")).set("enum", mapper.valueToTree(List.of(request.dayOfWeek().name())));
        return new OpenAiRequest(
                dailyInstructions,
                mapper.writeValueAsString(input),
                "daily_meal_plan",
                outputSchema
        );
    }

    // 완성된 최초 요청에 직전 출력과 검증 오류를 추가한 재요청 구성
    public OpenAiRequest createRetryRequest(
            OpenAiRequest original,
            String previousOutput,
            List<String> errors
    ) {
        if (original == null || previousOutput == null || errors == null || errors.isEmpty()) {
            throw new IllegalArgumentException("최초 요청과 직전 출력 및 검증 오류는 필수입니다.");
        }
        // 최초 입력의 사본에 피드백 추가, 지침과 응답 스키마 유지
        ObjectNode input = (ObjectNode) mapper.readTree(original.input());
        ObjectNode feedback = input.putObject("validationFeedback");
        feedback.put("previousOutput", previousOutput);
        feedback.set("errors", mapper.valueToTree(errors));
        return new OpenAiRequest(
                original.instructions(),
                mapper.writeValueAsString(input),
                original.schemaName(),
                original.schema()
        );
    }

    // 실행 파일에 포함된 AI 프롬프트와 JSON 파일을 UTF-8로 읽기, 파일이 없으면 애플리케이션 시작 실패
    private String resource(String name) {
        try (var stream = new ClassPathResource("ai/" + name).getInputStream()) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new IllegalStateException("AI 설정 리소스를 읽을 수 없습니다: " + name, exception);
        }
    }
}
