package com.dosirock.mealplan.service;

import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.mealplan.domain.MealPlanDayType;
import com.dosirock.mealplan.domain.MealPlanIngredientRules;
import com.dosirock.mealplan.dto.AiMealPlanDayRequest;
import com.dosirock.mealplan.dto.AiMealPlanRequest;
import com.dosirock.mealplan.dto.AiMealPlanRequest.AllowedIngredient;
import com.dosirock.mealplan.dto.AiMealPlanResponse;
import com.dosirock.mealplan.dto.AiMealPlanResponse.Amount;
import com.dosirock.mealplan.dto.AiMealPlanResponse.Day;
import com.dosirock.mealplan.dto.AiMealPlanResponse.Dish;
import jakarta.validation.Validator;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

// 주간 전체와 요일별 AI 제안 입력 및 응답의 형식과 서비스 규칙 검증
@Service
public class AiMealPlanValidationService {

    private final Validator validator;
    private final ObjectMapper mapper;
    // 공통 설정을 건드리지 않고 추가 필드와 필드 누락 및 실수 보정을 거부
    private final ObjectReader reader;
    // 주간 응답과 동일하게 추가 필드와 필드 누락 및 실수의 정수 변환을 거부하는 하루 응답 Reader
    private final ObjectReader dayReader;

    // 생성자: 공통 JSON 설정을 변경하지 않는 응답 전용 Reader 구성
    public AiMealPlanValidationService(Validator validator, ObjectMapper mapper) {
        this.validator = validator;
        this.mapper = mapper;
        this.reader = mapper.readerFor(AiMealPlanResponse.class)
                .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .with(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                .without(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
        this.dayReader = reader.forType(Day.class);
    }

    // 입력 오류는 예외로 거부하고 재료 기준을 ID별로 반환
    public Map<Long, AllowedIngredient> validateInput(AiMealPlanRequest input) {
        // 중첩 재료를 순회하기 전 입력 자체와 DTO의 필수값 및 요소 제약 확인
        if (input == null) {
            throw new IllegalArgumentException("주간 제안 입력은 필수입니다.");
        }
        List<String> errors = violations(input);
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", errors));
        }
        // 주간 계획의 식별 기준인 월요일 시작일 확인
        if (input.weekStartDate().getDayOfWeek() != DayOfWeek.MONDAY) {
            throw new IllegalArgumentException("대상 주 시작일은 월요일이어야 합니다.");
        }
        // 입력 순서를 유지한 ID별 기준 구성과 ID 및 이름의 중복 거부
        Map<Long, AllowedIngredient> ingredients = new LinkedHashMap<>();
        Set<String> names = new HashSet<>();
        for (AllowedIngredient ingredient : input.allowedIngredients()) {
            if (ingredients.putIfAbsent(ingredient.ingredientId(), ingredient) != null
                    || !names.add(ingredient.name())) {
                throw new IllegalArgumentException("허용 재료의 ID와 이름은 중복될 수 없습니다.");
            }
            // 공통 계산 단위와 기본 재료의 정수 사용량 기준 확인
            if (!Set.of("g", "ml", "개").contains(ingredient.unit())
                    || (ingredient.managementType() == IngredientManagementType.PRESENCE
                    && ingredient.decimalPlaces() != 0)) {
                throw new IllegalArgumentException("재료 단위와 정밀도 기준을 확인해 주세요.");
            }
        }
        // 상비 반찬 기준 재료가 허용 목록에 있는지만 확인, ID는 응답 검증에서 다시 구함
        MealPlanIngredientRules.resolveReadySideIds(input.allowedIngredients());
        // 허용 목록 안의 재료만 보유 상태로 수신, 같은 재료의 중복 상태 거부
        Set<Long> inventoryIds = new HashSet<>();
        for (var item : input.inventory()) {
            AllowedIngredient ingredient = ingredients.get(item.ingredientId());
            if (ingredient == null || !inventoryIds.add(item.ingredientId())) {
                throw new IllegalArgumentException("보유 재료의 미등록 또는 중복 ID입니다.");
            }
            // 기본 재료는 보유 여부만 허용, 수량 재료는 0을 포함한 보유량과 재료별 정밀도 확인
            if (ingredient.managementType() == IngredientManagementType.PRESENCE) {
                if (item.present() == null || item.quantity() != null) {
                    throw new IllegalArgumentException("기본 재료는 보유 여부만 전달해야 합니다.");
                }
            } else if (item.present() != null || item.quantity() == null || item.quantity().signum() < 0
                    || item.quantity().compareTo(new BigDecimal("99999")) > 0
                    || item.quantity().stripTrailingZeros().scale() > ingredient.decimalPlaces()) {
                throw new IllegalArgumentException("보유 수량의 범위와 정밀도를 확인해 주세요.");
            }
        }
        // 우선 사용과 희망 재료 각각의 미등록 ID 및 중복 선택 거부
        for (List<Long> selected : List.of(input.priorityIngredientIds(), input.preferredIngredientIds())) {
            if (new HashSet<>(selected).size() != selected.size() || !ingredients.keySet().containsAll(selected)) {
                throw new IllegalArgumentException("추천 조건의 미등록 또는 중복 재료 ID입니다.");
            }
        }
        return ingredients;
    }

    // 출력 JSON을 변환하고 서비스 규칙까지 검사, 위반이 있으면 오류 목록만 반환
    public ValidationResult validate(AiMealPlanRequest input, String outputJson) {
        Map<Long, AllowedIngredient> ingredients = validateInput(input);
        List<String> errors = new ArrayList<>();
        AiMealPlanResponse response;
        try {
            JsonNode tree = responseTree(outputJson, errors);
            if (!errors.isEmpty()) {
                return new ValidationResult(null, errors);
            }
            response = reader.readValue(tree);
        } catch (JacksonException | IllegalArgumentException exception) {
            return new ValidationResult(null, List.of("response: JSON 형식과 필수 필드 및 추가 필드를 확인해 주세요."));
        }
        return validateResponse(input, response, ingredients);
    }

    // 교체 전 구성의 필수값과 대상 주 및 월~금 순서 확인, 새 추천 조건은 결과에서 검증
    void validatePreviousPlan(AiMealPlanRequest input, AiMealPlanResponse previousPlan) {
        if (input == null || previousPlan == null) {
            throw new IllegalArgumentException("제안 입력과 기존 주간 구성은 필수입니다.");
        }
        // 중첩 필수값과 5일 구성을 확인한 뒤 날짜와 요일에 접근
        List<String> errors = violations(previousPlan);
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", errors));
        }
        // 새 추천 조건의 충족 여부와 구분한 기존 구성의 기준 주 및 인분 확인
        if (!previousPlan.weekStartDate().equals(input.weekStartDate())
                || !previousPlan.servings().equals(input.servings())) {
            throw new IllegalArgumentException("기존 구성의 대상 주와 인분은 제안 입력과 같아야 합니다.");
        }
        for (int index = 0; index < previousPlan.days().size(); index++) {
            if (previousPlan.days().get(index).weekday() != DayOfWeek.of(index + 1)) {
                throw new IllegalArgumentException("기존 구성은 월요일부터 금요일 순서여야 합니다.");
            }
        }
    }

    // 요일별 입력과 유지할 구성 확인 후 재료 기준 반환, 입력 오류는 AI 호출 전에 거부
    public Map<Long, AllowedIngredient> validateDayInput(AiMealPlanDayRequest request) {
        if (request == null || request.dayOfWeek() == null || request.dayOfWeek().getValue() > 5) {
            throw new IllegalArgumentException("다시 제안할 요일은 월요일부터 금요일까지 필요합니다.");
        }
        Map<Long, AllowedIngredient> ingredients = validateInput(request.input());
        validatePreviousPlan(request.input(), request.previousPlan());
        return ingredients;
    }

    // 하루 출력과 유지할 4일을 합쳐 전체 주간 규칙을 검증한 결과 반환
    public ValidationResult validateDay(AiMealPlanDayRequest request, String outputJson) {
        Map<Long, AllowedIngredient> ingredients = validateDayInput(request);
        List<String> errors = new ArrayList<>();
        Day day;
        try {
            // 주간 응답과 동일한 자료형 검사로 자동 보정과 추가 필드 거부
            JsonNode tree = responseTree(outputJson, errors);
            if (!errors.isEmpty()) {
                return new ValidationResult(null, errors);
            }
            day = dayReader.readValue(tree);
        } catch (JacksonException | IllegalArgumentException exception) {
            return new ValidationResult(null, List.of("response: 하루 구성의 JSON 형식과 필수 필드를 확인해 주세요."));
        }
        if (day == null) {
            return new ValidationResult(null, List.of("response: 하루 구성 객체가 필요합니다."));
        }
        errors.addAll(violations(day));
        if (!errors.isEmpty()) {
            return new ValidationResult(null, errors);
        }
        if (day.weekday() != request.dayOfWeek()) {
            return new ValidationResult(null, List.of("response.weekday: 요청한 요일만 생성해 주세요."));
        }

        // 교체 전 해당 요일과 다른 요일의 조리 메뉴 모두 제외, 상비 반찬은 반복 허용
        Set<String> excluded = new HashSet<>();
        previousMenuNames(request.previousPlan()).forEach(name -> excluded.add(normalizeName(name)));
        for (Dish dish : cookingDishes(day)) {
            if (excluded.contains(normalizeName(dish.name()))) {
                errors.add("response: 기존 주간 계획의 조리 메뉴는 재사용할 수 없습니다.");
            }
        }
        if (!errors.isEmpty()) {
            return new ValidationResult(null, errors);
        }

        // 원본 주간 구성은 변경하지 않고 대상 하루만 바꾼 사본으로 합산 규칙 확인
        List<Day> days = new ArrayList<>(request.previousPlan().days());
        days.set(request.dayOfWeek().getValue() - 1, day);
        AiMealPlanResponse merged = new AiMealPlanResponse(
                request.input().weekStartDate(),
                request.input().servings(),
                List.copyOf(days)
        );
        return validateResponse(request.input(), merged, ingredients);
    }

    // 프롬프트와 검증에서 같은 범위로 사용할 기존 주간 조리 메뉴 이름 조회
    List<String> previousMenuNames(AiMealPlanResponse plan) {
        return plan.days().stream()
                .flatMap(day -> cookingDishes(day).stream())
                .map(Dish::name)
                .toList();
    }

    // 파싱한 전체 구성의 필수값과 주간 규칙 검사, 요일별 합산 결과에도 공통 적용
    private ValidationResult validateResponse(
            AiMealPlanRequest input,
            AiMealPlanResponse response,
            Map<Long, AllowedIngredient> ingredients
    ) {
        List<String> errors = new ArrayList<>();
        if (response == null) {
            return new ValidationResult(null, List.of("response: 응답 객체가 필요합니다."));
        }
        // 필수값과 개수 제약이 깨진 응답은 서비스 규칙까지 보지 않고 반환
        errors.addAll(violations(response));
        if (!errors.isEmpty()) {
            return new ValidationResult(null, errors);
        }
        // 다른 주나 인분으로 생성된 결과의 거부
        if (!response.weekStartDate().equals(input.weekStartDate()) || !response.servings().equals(input.servings())) {
            errors.add("response: 대상 주와 인분을 요청과 일치시켜 주세요.");
        }
        Set<Long> readyIds = MealPlanIngredientRules.resolveReadySideIds(input.allowedIngredients());
        Set<String> menuNames = new HashSet<>();
        List<Set<Long>> usedByDay = new ArrayList<>();
        int soupDays = 0;
        for (int index = 0; index < response.days().size(); index++) {
            var day = response.days().get(index);
            String path = "days[" + index + "]";
            // 배열 위치와 월~금 요일의 일치로 누락과 중복 및 순서 확인
            if (day.weekday() != DayOfWeek.of(index + 1)) {
                errors.add(path + ".weekday: 월~금 순서로 중복 없이 구성해 주세요.");
            }
            // SOUP일 때만 soup이 있고 나머지 유형은 null, 유형과 실제 구성의 일치 확인
            boolean soup = day.type() == MealPlanDayType.SOUP;
            int expectedDishes = day.type() == MealPlanDayType.SIDE ? 2 : 1;
            if (day.dishes().size() != expectedDishes || soup != (day.soup() != null)) {
                errors.add(path + ": 구성 유형에 맞는 국과 요리 개수를 지켜 주세요.");
            }
            if (soup) {
                soupDays++;
                if (!input.includeSoup()) {
                    errors.add(path + ": 국물 미선택 시 SOUP을 사용할 수 없습니다.");
                }
            }
            Set<Long> used = new HashSet<>();
            // 메뉴 중복과 재료 사용을 함께 세기 위해 국물류(국, 찌개)를 요리 목록에 합쳐 순회
            List<Dish> dishes = cookingDishes(day);
            for (int dishIndex = 0; dishIndex < dishes.size(); dishIndex++) {
                Dish dish = dishes.get(dishIndex);
                String dishPath = dishIndex < day.dishes().size()
                        ? path + ".dishes[" + dishIndex + "]" : path + ".soup";
                // 공백과 대소문자만 바꾼 같은 메뉴를 다른 이름으로 통과시키지 않음
                String normalizedName = normalizeName(dish.name());
                if (!menuNames.add(normalizedName)) {
                    errors.add(dishPath + ".name: 같은 조리 메뉴를 중복하지 마세요.");
                }
                // 그대로 내는 상비 반찬(김치, 맛김)을 요리 한 칸으로 세어 반찬 개수를 채우는 경우 거부
                if (readyIds.stream().anyMatch(id -> ingredients.get(id).name().equals(dish.name().strip()))) {
                    errors.add(dishPath + ".name: 그대로 내는 상비 반찬은 readySides로 전달해 주세요.");
                }
                for (int amountIndex = 0; amountIndex < dish.ingredients().size(); amountIndex++) {
                    validateAmount(
                            dish.ingredients().get(amountIndex),
                            ingredients,
                            dishPath + ".ingredients[" + amountIndex + "]",
                            used,
                            errors
                    );
                }
            }
            // 조리 요리 개수와 메뉴 중복에서는 제외하되 같은 날의 상비 반찬 중복은 거부
            Set<Long> seenReady = new HashSet<>();
            for (int amountIndex = 0; amountIndex < day.readySides().size(); amountIndex++) {
                Amount amount = day.readySides().get(amountIndex);
                String amountPath = path + ".readySides[" + amountIndex + "]";
                if (!readyIds.contains(amount.ingredientId()) || !seenReady.add(amount.ingredientId())) {
                    errors.add(amountPath + ": 허용 상비 반찬을 하루에 각각 한 번만 사용해 주세요.");
                }
                validateAmount(
                        amount,
                        ingredients,
                        amountPath,
                        used,
                        errors
                );
            }
            // 요일별 사용 재료는 추천 조건의 사용 일수와 추가 재료 집계에 재사용
            usedByDay.add(used);
        }
        if (soupDays > 3) {
            errors.add("days: SOUP은 주 3일까지 허용합니다.");
        }
        // 요리와 상비 반찬을 합친 월~화의 사용 여부로 우선 사용 조건 판정
        for (Long id : input.priorityIngredientIds()) {
            if (!usedByDay.get(0).contains(id) && !usedByDay.get(1).contains(id)) {
                errors.add("priorityIngredientIds: 재료 " + id + "를 월~화 중 최소 1일 사용해 주세요.");
            }
        }
        // 요일별 Set으로 같은 날의 여러 사용을 한 번으로 집계한 희망 재료 사용 일수
        for (Long id : input.preferredIngredientIds()) {
            long days = usedByDay.stream().filter(used -> used.contains(id)).count();
            if (days < 1 || days > 2) {
                errors.add("preferredIngredientIds: 재료 " + id + "를 주 1~2일 사용해 주세요.");
            }
        }
        // 사용한 재료에서 양수 보유분만 제외, 수량 0 행은 미보유로 두어 추가 재료에 포함
        Set<Long> added = new HashSet<>();
        usedByDay.forEach(added::addAll);
        for (var item : input.inventory()) {
            if (Boolean.TRUE.equals(item.present()) || (item.quantity() != null && item.quantity().signum() > 0)) {
                added.remove(item.ingredientId());
            }
        }
        if (added.size() > 8) {
            errors.add("ingredients: 주간 미보유 추가 재료는 8종 이하여야 합니다.");
        }
        return new ValidationResult(errors.isEmpty() ? response : null, errors);
    }

    // 국과 조리 요리만 합친 목록, 상비 반찬은 별도 유지
    private List<Dish> cookingDishes(Day day) {
        List<Dish> dishes = new ArrayList<>(day.dishes());
        if (day.soup() != null) {
            dishes.add(day.soup());
        }
        return dishes;
    }

    // 주간 중복과 기존 메뉴 제외에 같은 공백 및 대소문자 기준 적용
    private String normalizeName(String name) {
        return name.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    // 수량의 소수 자릿수를 보존하고 DTO 자동 보정 전에 원문 자료형 검사
    private JsonNode responseTree(String outputJson, List<String> errors) {
        JsonNode tree = mapper.reader()
                .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .readTree(outputJson);
        inspectTypes(tree, "response", errors);
        return tree;
    }

    // DTO 변환의 문자열과 숫자 자동 보정 전에 JSON 자료형 확인
    private void inspectTypes(JsonNode node, String path, List<String> errors) {
        if (node == null || !node.isObject()) {
            errors.add(path + ": 객체가 필요합니다.");
            return;
        }
        node.properties().forEach(entry -> {
            String name = entry.getKey();
            JsonNode value = entry.getValue();
            String field = path + "." + name;
            if (Set.of("ingredientId", "servings", "estimatedMinutes").contains(name)
                    && (!value.isIntegralNumber() || !value.canConvertToLong())) {
                errors.add(field + ": 정수가 필요합니다.");
            } else if ("quantity".equals(name) && !value.isNumber()) {
                errors.add(field + ": 숫자가 필요합니다.");
            } else if (Set.of("weekday", "type", "name", "unit", "weekStartDate").contains(name)
                    && !value.isString()) {
                errors.add(field + ": 문자열이 필요합니다.");
            } else if (Set.of("days", "dishes", "ingredients", "readySides").contains(name)) {
                // 중첩 배열의 각 요소도 객체와 필드 자료형까지 재귀 검사
                if (!value.isArray()) {
                    errors.add(field + ": 배열이 필요합니다.");
                } else {
                    for (int index = 0; index < value.size(); index++) {
                        inspectTypes(value.path(index), field + "[" + index + "]", errors);
                    }
                }
            } else if ("soup".equals(name) && !value.isNull()) {
                // 국물이 없는 null은 허용하고 실제 국물 객체만 내부 검사
                inspectTypes(value, field, errors);
            }
        });
    }

    // 단위와 정밀도 확인, 재료 ID는 해당 요일의 사용 집합에 추가
    private void validateAmount(
            Amount amount,
            Map<Long, AllowedIngredient> ingredients,
            String path,
            Set<Long> used,
            List<String> errors
    ) {
        AllowedIngredient ingredient = ingredients.get(amount.ingredientId());
        if (ingredient == null) {
            errors.add(path + ".ingredientId: 허용되지 않은 재료입니다.");
        } else if (!ingredient.unit().equals(amount.unit())
                || amount.quantity().stripTrailingZeros().scale() > ingredient.decimalPlaces()) {
            errors.add(path + ": 기준 단위와 허용 소수 자릿수를 지켜 주세요.");
        }
        used.add(amount.ingredientId());
    }

    // 필드와 컨테이너 요소 제약 위반을 경로순 메시지로 반환
    private <T> List<String> violations(T value) {
        return validator.validate(value).stream()
                .map(violation -> violation.getPropertyPath() + ": " + violation.getMessage())
                .sorted()
                .toList();
    }

    // 통과한 응답 또는 재요청에 쓸 오류 목록
    public record ValidationResult(AiMealPlanResponse response, List<String> errors) {
        // 생성자: 원본 오류 목록 변경의 영향을 막는 불변 복사본 보관
        public ValidationResult {
            errors = List.copyOf(errors);
        }

        // 모든 형식과 서비스 규칙 통과 여부
        public boolean isValid() {
            return response != null && errors.isEmpty();
        }
    }
}
