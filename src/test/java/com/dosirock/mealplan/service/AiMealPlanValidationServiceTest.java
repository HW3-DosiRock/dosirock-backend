package com.dosirock.mealplan.service;

import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.mealplan.dto.AiMealPlanDayRequest;
import com.dosirock.mealplan.dto.AiMealPlanRequest;
import com.dosirock.mealplan.dto.AiMealPlanResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.time.DayOfWeek;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// 기존 응답과 모의 응답의 구조 및 주간 구성과 재료 사용 조건 검증
class AiMealPlanValidationServiceTest {
    private final WeeklyTestData data = new WeeklyTestData();

    // 입력 검증에 사용한 ValidatorFactory 자원 정리
    @AfterEach
    void 자원_정리() {
        data.close();
    }

    // 과거 응답을 최신 규칙으로 검증하고 국물 모의 사례 포함 확인
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3})
    @DisplayName("보유 조건별 기존 응답과 국물 모의 응답의 통과")
    void 보유_조건별_기존_응답과_국물_모의_응답의_통과(int index) {
        var result = data.validation.validate(data.input(index), data.plan(index).toString());
        assertThat(result.errors()).isEmpty();
        assertThat(result.isValid()).isTrue();
    }

    // 비어 있거나 객체가 아닌 출력의 검증 실패 반환 확인
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"null", "true", "[]", " "})
    @DisplayName("빈 출력과 객체가 아닌 출력의 거부")
    void 빈_출력과_객체가_아닌_출력의_거부(String output) {
        assertInvalid(input(), output, null);
    }

    // 문자열 숫자와 추가 필드 등 자동 보정에 의존하지 않는 거부 확인
    @ParameterizedTest
    @ValueSource(strings = {"malformed", "root", "missing", "extra", "quantityString", "fractionalId",
            "fractionalMinutes", "numericType", "nullDay", "nullAmount", "emptyIngredients", "zeroMinutes"})
    @DisplayName("응답 JSON 형식과 필수값 및 자료형 오류의 거부")
    void 응답_JSON_형식과_필수값_및_자료형_오류의_거부(String fault) {
        ObjectNode plan = simplePlan();
        switch (fault) {
            case "malformed" -> {
                assertInvalid(input(), "{", "JSON");
                return;
            }
            case "root" -> {
                assertInvalid(input(), "[]", "객체");
                return;
            }
            case "missing" -> plan.remove("servings");
            case "extra" -> plan.put("unexpected", true);
            case "quantityString" -> amount(plan).put("quantity", "10");
            case "fractionalId" -> amount(plan).put("ingredientId", 1.5);
            case "fractionalMinutes" -> dish(plan, 0).put("estimatedMinutes", 1.5);
            case "numericType" -> day(plan, 0).put("type", 0);
            case "nullDay" -> ((ArrayNode) plan.get("days")).set(0, data.mapper.nullNode());
            case "nullAmount" -> ((ArrayNode) dish(plan, 0).get("ingredients")).set(0, data.mapper.nullNode());
            case "emptyIngredients" -> dish(plan, 0).putArray("ingredients");
            case "zeroMinutes" -> dish(plan, 0).put("estimatedMinutes", 0);
        }
        assertInvalid(input(), plan.toString(), null);
    }

    // 요일과 대상 주 및 인분의 요청 일치와 구성 개수 확인
    @ParameterizedTest
    @ValueSource(strings = {"week", "servings", "dayCount", "weekday", "oneCount", "sideCount", "soupMissing", "unexpectedSoup"})
    @DisplayName("대상 주와 요일 및 유형별 구성 오류의 거부")
    void 대상_주와_요일_및_유형별_구성_오류의_거부(String fault) {
        ObjectNode plan = simplePlan();
        switch (fault) {
            case "week" -> plan.put("weekStartDate", "2026-11-23");
            case "servings" -> plan.put("servings", 2);
            case "dayCount" -> ((ArrayNode) plan.get("days")).remove(4);
            case "weekday" -> day(plan, 0).put("weekday", "TUESDAY");
            case "oneCount" -> ((ArrayNode) day(plan, 0).get("dishes")).add(dish(plan, 1).deepCopy());
            case "sideCount" -> day(plan, 0).put("type", "SIDE");
            case "soupMissing" -> day(plan, 0).put("type", "SOUP");
            case "unexpectedSoup" -> day(plan, 0).set("soup", dish(plan, 1).deepCopy());
        }
        assertInvalid(input(), plan.toString(), null);
    }

    // 국물 미선택과 주 3회 상한 초과의 독립적인 거부 확인
    @Test
    @DisplayName("국물 미선택과 주간 국물 횟수 초과의 거부")
    void 국물_미선택과_주간_국물_횟수_초과의_거부() {
        ObjectNode plan = data.plan(3);
        assertInvalid(input(), plan.toString(), "국물 미선택");
        plan = simplePlan();
        for (int index = 0; index < 4; index++) {
            day(plan, index).put("type", "SOUP");
            ObjectNode soup = dish(plan, index).deepCopy();
            soup.put("name", "테스트 국 " + index);
            day(plan, index).set("soup", soup);
        }
        ObjectNode request = emptyConditions();
        request.put("includeSoup", true);
        assertInvalid(request(request), plan.toString(), "주 3일");
    }

    // 허용 ID와 단위 및 수량 정밀도 확인
    @ParameterizedTest
    @ValueSource(strings = {"unknown", "unit", "zero", "negative", "precision", "egg"})
    @DisplayName("재료 ID와 단위 및 사용량 오류의 거부")
    void 재료_ID와_단위_및_사용량_오류의_거부(String fault) {
        ObjectNode plan = simplePlan();
        switch (fault) {
            case "unknown" -> amount(plan).put("ingredientId", 999999);
            case "unit" -> amount(plan).put("unit", "ml");
            case "zero" -> amount(plan).put("quantity", 0);
            case "negative" -> amount(plan).put("quantity", -1);
            case "precision" -> amount(plan).put("quantity", new BigDecimal("10.25"));
            case "egg" -> {
                amount(plan).put("ingredientId", data.id("달걀"));
                amount(plan).put("unit", "개");
                amount(plan).put("quantity", new BigDecimal("0.5"));
            }
        }
        assertInvalid(input(), plan.toString(), null);
    }

    // 요리와 국 및 상비 반찬의 동일한 필요량 상한과 초과 피드백 검증
    @ParameterizedTest
    @ValueSource(strings = {"dish", "soup", "readySide"})
    @DisplayName("요리와 국 및 상비 반찬의 필요량 상한 검증")
    void 요리와_국_및_상비_반찬의_필요량_상한_검증(String target) {
        ObjectNode plan = simplePlan();
        ObjectNode request = emptyConditions();
        ObjectNode targetAmount;
        if (target.equals("soup")) {
            request.put("includeSoup", true);
            day(plan, 0).put("type", "SOUP");
            ObjectNode soup = dish(plan, 0).deepCopy().put("name", "양파국");
            day(plan, 0).set("soup", soup);
            targetAmount = (ObjectNode) soup.path("ingredients")
                    .path(0);
        } else if (target.equals("readySide")) {
            ready(plan, 0, "김치");
            targetAmount = (ObjectNode) day(plan, 0).path("readySides")
                    .path(0);
        } else {
            targetAmount = amount(plan);
        }
        targetAmount.put("quantity", new BigDecimal("99999"));
        assertValid(request(request), plan);

        targetAmount.put("quantity", new BigDecimal("99999.1"));
        assertInvalid(request(request), plan.toString(), "99,999");
        targetAmount.put("quantity", new BigDecimal("100000"));
        assertInvalid(request(request), plan.toString(), "99,999");
    }

    // 허용된 개 단위 소수와 값이 같은 끝자리 0의 정상 처리 확인
    @Test
    @DisplayName("개 단위 허용 소수와 끝자리 0의 통과")
    void 개_단위_허용_소수와_끝자리_0의_통과() {
        ObjectNode plan = simplePlan();
        var ingredient = input().allowedIngredients().stream()
                .filter(item -> "개".equals(item.unit()) && item.decimalPlaces() == 1)
                .findFirst().orElseThrow();
        amount(plan).put("ingredientId", ingredient.ingredientId());
        amount(plan).put("unit", "개");
        amount(plan).put("quantity", new BigDecimal("0.5"));
        assertValid(input(), plan);
        amount(plan).put("quantity", new BigDecimal("0.25"));
        assertInvalid(input(), plan.toString(), "소수");
        amount(plan).put("ingredientId", data.id("양파"));
        amount(plan).put("unit", "g");
        amount(plan).put("quantity", new BigDecimal("300.0"));
        assertValid(input(), plan);
    }

    // 조리 메뉴만 중복 검사하고 그대로 내는 반찬의 요일별 반복 허용 확인
    @Test
    @DisplayName("조리 메뉴 중복 거부와 상비 반찬의 주간 반복 허용")
    void 조리_메뉴_중복_거부와_상비_반찬의_주간_반복_허용() {
        ObjectNode plan = simplePlan();
        for (int index = 0; index < 5; index++) {
            ready(plan, index, "김치");
        }
        assertValid(input(), plan);
        dish(plan, 1).put("name", " " + dish(plan, 0).get("name").asString() + " ");
        assertInvalid(input(), plan.toString(), "중복");
    }

    // 상비 반찬의 허용 대상과 하루 한 번 및 요리 개수 제외 확인
    @ParameterizedTest
    @ValueSource(strings = {"unknownReady", "duplicateReady", "cookedReady", "side"})
    @DisplayName("상비 반찬의 대상과 개수 규칙 위반 거부")
    void 상비_반찬의_대상과_개수_규칙_위반_거부(String fault) {
        ObjectNode plan = simplePlan();
        ready(plan, 0, "김치");
        switch (fault) {
            case "unknownReady" -> ((ObjectNode) day(plan, 0).get("readySides").get(0)).put("ingredientId", data.id("양파"));
            case "duplicateReady" -> ready(plan, 0, "김치");
            case "cookedReady" -> dish(plan, 0).put("name", "김치");
            case "side" -> day(plan, 0).put("type", "SIDE");
        }
        assertInvalid(input(), plan.toString(), null);
    }

    // 상비 반찬만 사용한 날도 월~화 우선 사용과 희망 일수에 합산 확인
    @Test
    @DisplayName("상비 반찬의 우선 사용과 희망 재료 사용 일수 합산")
    void 상비_반찬의_우선_사용과_희망_재료_사용_일수_합산() {
        ObjectNode request = emptyConditions();
        request.putArray("priorityIngredientIds").add(data.id("김치"));
        request.putArray("preferredIngredientIds").add(data.id("김치"));
        ObjectNode plan = simplePlan();
        ready(plan, 0, "김치");
        assertValid(request(request), plan);
        ready(plan, 1, "김치");
        assertValid(request(request), plan);
        ready(plan, 2, "김치");
        assertInvalid(request(request), plan.toString(), "주 1~2일");
        ((ArrayNode) day(plan, 0).get("readySides")).removeAll();
        ((ArrayNode) day(plan, 1).get("readySides")).removeAll();
        assertInvalid(request(request), plan.toString(), "월~화");
    }

    // 국과 요리 및 상비 반찬에서 같은 날 쓴 재료의 중복 일수 방지 확인
    @Test
    @DisplayName("같은 날 여러 구성에 사용한 재료의 하루 집계")
    void 같은_날_여러_구성에_사용한_재료의_하루_집계() {
        ObjectNode request = emptyConditions();
        request.put("includeSoup", true);
        request.putArray("preferredIngredientIds").add(data.id("김치"));
        ObjectNode plan = simplePlan();
        day(plan, 0).put("type", "SOUP");
        ObjectNode soup = dish(plan, 0).deepCopy();
        soup.put("name", "김치국");
        day(plan, 0).set("soup", soup);
        ((ArrayNode) soup.get("ingredients")).add(amount("김치"));
        ((ArrayNode) dish(plan, 0).get("ingredients")).add(amount("김치"));
        ready(plan, 0, "김치");
        assertValid(request(request), plan);
        request.putArray("preferredIngredientIds").add(data.id("맛김"));
        assertInvalid(request(request), plan.toString(), "주 1~2일");
    }

    // 추가 재료의 다섯 종 목표와 여덟 종 상한 구분 확인
    @ParameterizedTest
    @ValueSource(ints = {5, 6, 8, 9})
    @DisplayName("미보유 추가 재료의 목표와 상한 구분")
    void 미보유_추가_재료의_목표와_상한_구분(int count) {
        ObjectNode request = emptyConditions();
        request.putArray("inventory");
        ObjectNode plan = simplePlan();
        ArrayNode amounts = dish(plan, 0).putArray("ingredients");
        var ingredients = input().allowedIngredients().stream()
                .filter(item -> item.ingredientId() != data.id("양파"))
                .limit(count - 1L).toList();
        amounts.add(amount("양파"));
        for (var ingredient : ingredients) {
            amounts.addObject().put("ingredientId", ingredient.ingredientId())
                    .put("quantity", 1).put("unit", ingredient.unit());
        }
        var result = data.validation.validate(request(request), plan.toString());
        assertThat(result.isValid()).isEqualTo(count <= 8);
        if (count > 8) {
            assertThat(result.errors()).anyMatch(error -> error.contains("8종"));
        }
    }

    // 요리 개수에서는 빠지는 상비 반찬도 추가 재료 상한에 포함 확인
    @Test
    @DisplayName("상비 반찬을 포함한 추가 재료 여덟 종 상한")
    void 상비_반찬을_포함한_추가_재료_여덟_종_상한() {
        ObjectNode request = emptyConditions();
        request.putArray("inventory");
        ObjectNode plan = simplePlan();
        ArrayNode amounts = dish(plan, 0).putArray("ingredients");
        amounts.add(amount("양파"));
        input().allowedIngredients().stream()
                .filter(item -> item.ingredientId() != data.id("양파") && item.ingredientId() != data.id("김치"))
                .limit(7)
                .forEach(item -> amounts.addObject().put("ingredientId", item.ingredientId())
                        .put("quantity", 1).put("unit", item.unit()));
        assertValid(request(request), plan);
        ready(plan, 0, "김치");
        assertInvalid(request(request), plan.toString(), "8종");
    }

    // 수량 부족은 허용하되 수량 0과 기본 재료 미보유는 추가 재료로 집계 확인
    @Test
    @DisplayName("보유량 초과 사용의 허용과 수량 0 및 미보유의 추가 재료 집계")
    void 보유량_초과_사용의_허용과_수량_0_및_미보유의_추가_재료_집계() {
        ObjectNode request = emptyConditions();
        ArrayNode inventory = request.putArray("inventory");
        ObjectNode owned = inventory.addObject().put("ingredientId", data.id("양파"));
        owned.put("quantity", 1).putNull("present");
        ObjectNode plan = simplePlan();
        ArrayNode amounts = dish(plan, 0).putArray("ingredients");
        amounts.add(amount("양파"));
        var extras = input().allowedIngredients().stream()
                .filter(item -> item.ingredientId() != data.id("양파"))
                .filter(item -> item.managementType() == IngredientManagementType.QUANTITY)
                .limit(8).toList();
        for (var ingredient : extras) {
            amounts.addObject().put("ingredientId", ingredient.ingredientId()).put("quantity", 1).put("unit", ingredient.unit());
        }
        assertValid(request(request), plan);
        owned.put("quantity", 0);
        assertInvalid(request(request), plan.toString(), "8종");
        owned.put("quantity", 1);
        var presence = input().allowedIngredients().stream()
                .filter(item -> item.managementType() == IngredientManagementType.PRESENCE)
                .findFirst().orElseThrow();
        inventory.addObject().put("ingredientId", presence.ingredientId()).putNull("quantity").put("present", false);
        amounts.addObject().put("ingredientId", presence.ingredientId()).put("quantity", 1).put("unit", presence.unit());
        assertInvalid(request(request), plan.toString(), "8종");
        ((ObjectNode) inventory.get(1)).put("present", true);
        assertValid(request(request), plan);
    }

    // 내부 입력의 불완전한 스냅샷을 호출 전에 거부하는 상황 확인
    @ParameterizedTest
    @ValueSource(strings = {"week", "catalogSize", "duplicateId", "duplicateName", "inventoryId", "quantity",
            "presence", "selectedId", "duplicateSelected", "nullItem"})
    @DisplayName("허용 목록과 보유 상태 및 추천 조건 입력 오류의 거부")
    void 허용_목록과_보유_상태_및_추천_조건_입력_오류의_거부(String fault) {
        ObjectNode request = emptyConditions();
        ArrayNode catalog = (ArrayNode) request.get("allowedIngredients");
        switch (fault) {
            case "week" -> request.put("weekStartDate", "2026-11-17");
            case "catalogSize" -> catalog.remove(0);
            case "duplicateId" -> ((ObjectNode) catalog.get(1)).set("ingredientId", catalog.get(0).get("ingredientId"));
            case "duplicateName" -> ((ObjectNode) catalog.get(1)).set("name", catalog.get(0).get("name"));
            case "inventoryId" -> request.putArray("inventory").addObject().put("ingredientId", 999999);
            case "quantity" -> request.putArray("inventory").addObject().put("ingredientId", data.id("양파"))
                    .put("quantity", -1).putNull("present");
            case "presence" -> request.putArray("inventory").addObject().put("ingredientId", data.id("소금"))
                    .put("quantity", 1).put("present", true);
            case "selectedId" -> request.putArray("priorityIngredientIds").add(999999);
            case "duplicateSelected" -> request.putArray("preferredIngredientIds").add(data.id("양파")).add(data.id("양파"));
            case "nullItem" -> request.putArray("inventory").addNull();
        }
        assertThatThrownBy(() -> data.validation.validateInput(request(request))).isInstanceOf(IllegalArgumentException.class);
    }

    // JSON 읽기 중 double 반올림으로 정밀도 초과가 가려지는 문제 방지 확인
    @Test
    @DisplayName("아주 작은 소수 차이의 정밀도 초과 거부")
    void 아주_작은_소수_차이의_정밀도_초과_거부() {
        ObjectNode plan = simplePlan();
        amount(plan).put("quantity", new BigDecimal("300.00000000000000001"));
        assertInvalid(input(), plan.toString(), "소수");
    }

    // 하루 결과만 교체하고 다른 4일과 원본 입력을 그대로 보존하는지 검증
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3})
    @DisplayName("요일별 정상 결과의 주간 합산과 다른 요일 유지")
    void 요일별_정상_결과의_주간_합산과_다른_요일_유지(int index) {
        var request = data.dayRequest(index, DayOfWeek.MONDAY);
        String before = data.mapper.writeValueAsString(request.previousPlan());
        var result = data.validation.validateDay(request, data.replacementDay(index, DayOfWeek.MONDAY).toString());

        assertThat(result.errors()).isEmpty();
        assertThat(result.isValid()).isTrue();
        for (int day = 1; day < 5; day++) {
            assertThat(result.response().days().get(day)).isEqualTo(request.previousPlan().days().get(day));
        }
        assertThat(result.response().days().get(0)).isNotEqualTo(request.previousPlan().days().get(0));
        assertThat(data.mapper.writeValueAsString(request.previousPlan())).isEqualTo(before);
    }

    // 교체 전 해당 요일과 다른 요일 및 국물 메뉴의 공백만 바꾼 재사용 거부 검증
    @ParameterizedTest
    @ValueSource(strings = {"sameDay", "otherDay", "soup"})
    @DisplayName("요일별 계획 다시 제안의 기존 주간 조리 메뉴 제외")
    void 요일별_계획_다시_제안의_기존_주간_조리_메뉴_제외(String source) {
        var request = data.dayRequest(3, DayOfWeek.MONDAY);
        String name = switch (source) {
            case "otherDay" -> request.previousPlan().days().get(1).dishes().get(0).name();
            case "soup" -> request.previousPlan().days().stream()
                    .filter(day -> day.soup() != null)
                    .findFirst().orElseThrow().soup().name();
            default -> request.previousPlan().days().get(0).dishes().get(0).name();
        };
        ObjectNode replacement = data.replacementDay(3, DayOfWeek.MONDAY);
        ((ObjectNode) replacement.path("dishes")
                .path(0)).put("name", " " + name.replace(" ", "  ") + " ");

        var result = data.validation.validateDay(request, replacement.toString());

        assertThat(result.isValid()).isFalse();
        assertThat(result.errors()).anyMatch(error -> error.contains("재사용"));
    }

    // 하루 응답에도 엄격한 필드와 자료형 및 대상 요일 검증을 적용하는지 확인
    @ParameterizedTest
    @ValueSource(strings = {"weekday", "extra", "missing", "quantityString", "fractionalMinutes", "wholeWeek", "null", "empty"})
    @DisplayName("요일별 출력의 형식과 대상 요일 오류 거부")
    void 요일별_출력의_형식과_대상_요일_오류_거부(String fault) {
        ObjectNode replacement = data.replacementDay(2, DayOfWeek.MONDAY);
        ObjectNode dish = (ObjectNode) replacement.path("dishes")
                .path(0);
        switch (fault) {
            case "weekday" -> replacement.put("weekday", "TUESDAY");
            case "extra" -> replacement.put("unexpected", true);
            case "missing" -> replacement.remove("readySides");
            case "quantityString" -> ((ObjectNode) dish.path("ingredients")
                    .path(0)).put("quantity", "10");
            case "fractionalMinutes" -> dish.put("estimatedMinutes", 1.5);
            case "empty" -> replacement.putArray("dishes");
        }
        String json = "wholeWeek".equals(fault) ? data.plan(2).toString()
                : "null".equals(fault) ? "null" : replacement.toString();

        var result = data.validation.validateDay(data.dayRequest(2, DayOfWeek.MONDAY), json);

        assertThat(result.isValid()).isFalse();
        assertThat(result.response()).isNull();
        assertThat(result.errors()).isNotEmpty();
    }

    // 기존 주간의 조건 충족 여부가 아닌 교체 후의 요리와 상비 반찬 합산으로 조건 판정 검증
    @Test
    @DisplayName("요일 교체 후 우선 재료와 희망 재료의 상비 반찬 합산")
    void 요일_교체_후_우선_재료와_희망_재료의_상비_반찬_합산() {
        ObjectNode conditions = emptyConditions();
        conditions.putArray("priorityIngredientIds").add(data.id("김치"));
        conditions.putArray("preferredIngredientIds").add(data.id("김치"));
        ObjectNode previous = simplePlan();
        ObjectNode replacement = day(previous.deepCopy(), 0);
        ((ObjectNode) replacement.path("dishes")
                .path(0)).put("name", "새 양파 요리");
        replacement.withArray("readySides").add(amount("김치"));
        var request = new AiMealPlanDayRequest(
                request(conditions),
                data.mapper.treeToValue(previous, AiMealPlanResponse.class),
                DayOfWeek.MONDAY
        );

        assertThat(data.validation.validateDay(request, replacement.toString()).isValid()).isTrue();
        replacement.putArray("readySides");
        var failed = data.validation.validateDay(request, replacement.toString());
        assertThat(failed.errors()).anyMatch(error -> error.contains("priorityIngredientIds"));
        assertThat(failed.errors()).anyMatch(error -> error.contains("preferredIngredientIds"));
    }

    // 유지할 요일의 사용 일수와 합산한 희망 재료 상한 거부 검증
    @Test
    @DisplayName("요일 교체 후 희망 재료의 주간 사용 일수 초과 거부")
    void 요일_교체_후_희망_재료의_주간_사용_일수_초과_거부() {
        ObjectNode conditions = emptyConditions();
        conditions.putArray("preferredIngredientIds").add(data.id("양파"));
        ObjectNode previous = simplePlan();
        ObjectNode replacement = day(previous.deepCopy(), 0);
        ((ObjectNode) replacement.path("dishes")
                .path(0)).put("name", "새 양파 요리");
        var request = new AiMealPlanDayRequest(
                request(conditions),
                data.mapper.treeToValue(previous, AiMealPlanResponse.class),
                DayOfWeek.MONDAY
        );

        assertThat(data.validation.validateDay(request, replacement.toString()).errors())
                .anyMatch(error -> error.contains("주 1~2일"));
    }

    // 새 하루만이 아닌 유지할 요일까지 포함한 국물 일수와 추가 재료 상한 검증
    @Test
    @DisplayName("요일 교체 후 주간 국물 일수와 추가 재료 상한 검증")
    void 요일_교체_후_주간_국물_일수와_추가_재료_상한_검증() {
        ObjectNode conditions = emptyConditions();
        conditions.put("includeSoup", true);
        ObjectNode previous = simplePlan();
        for (int index = 0; index < 3; index++) {
            day(previous, index).put("type", "SOUP");
            day(previous, index).set("soup", dish(previous, index).deepCopy().put("name", "기존 국 " + index));
        }
        ObjectNode replacement = day(previous.deepCopy(), 4);
        replacement.put("type", "SOUP");
        ((ObjectNode) replacement.path("dishes")
                .path(0)).put("name", "새 반찬");
        replacement.set("soup", dish(previous, 4).deepCopy().put("name", "새 국"));
        var request = new AiMealPlanDayRequest(
                request(conditions),
                data.mapper.treeToValue(previous, AiMealPlanResponse.class),
                DayOfWeek.FRIDAY
        );
        assertThat(data.validation.validateDay(request, replacement.toString()).errors())
                .anyMatch(error -> error.contains("주 3일"));

        conditions = emptyConditions();
        conditions.putArray("inventory");
        previous = simplePlan();
        replacement = day(previous.deepCopy(), 0);
        ObjectNode newDish = (ObjectNode) replacement.path("dishes")
                .path(0);
        newDish.put("name", "새 재료 요리");
        ArrayNode amounts = newDish.putArray("ingredients");
        input().allowedIngredients().stream().limit(9).forEach(ingredient -> amounts.addObject()
                .put("ingredientId", ingredient.ingredientId())
                .put("quantity", 10)
                .put("unit", ingredient.unit()));
        request = new AiMealPlanDayRequest(
                request(conditions),
                data.mapper.treeToValue(previous, AiMealPlanResponse.class),
                DayOfWeek.MONDAY
        );
        assertThat(data.validation.validateDay(request, replacement.toString()).errors())
                .anyMatch(error -> error.contains("8종"));
    }

    // 추천 조건이 없는 독립 입력 구성
    private AiMealPlanRequest input() {
        return request(emptyConditions());
    }

    // 목록 순서와 원본 자료를 유지한 조건 초기화
    private ObjectNode emptyConditions() {
        ObjectNode request = data.inputTree(2);
        request.putArray("priorityIngredientIds");
        request.putArray("preferredIngredientIds");
        request.put("includeSoup", false);
        return request;
    }

    // JSON 입력의 내부 타입 변환
    private AiMealPlanRequest request(ObjectNode request) {
        return data.mapper.treeToValue(request, AiMealPlanRequest.class);
    }

    // 각 규칙의 영향을 분리하기 위한 하루 한 요리와 단일 재료 구성
    private ObjectNode simplePlan() {
        ObjectNode plan = data.plan(2);
        for (int index = 0; index < 5; index++) {
            ObjectNode day = day(plan, index);
            day.put("type", "ONE").putNull("soup");
            day.putArray("readySides");
            ObjectNode dish = dish(plan, index);
            dish.putArray("ingredients").add(amount("양파"));
        }
        return plan;
    }

    // 인덱스별 요일 구성 조회
    private ObjectNode day(ObjectNode plan, int index) {
        return (ObjectNode) plan.path("days")
                .path(index);
    }

    // 요일별 첫 조리 요리 조회
    private ObjectNode dish(ObjectNode plan, int index) {
        return (ObjectNode) day(plan, index).path("dishes")
                .path(0);
    }

    // 첫 요리의 수량 검증 대상 조회
    private ObjectNode amount(ObjectNode plan) {
        return (ObjectNode) dish(plan, 0).path("ingredients")
                .path(0);
    }

    // 이름으로 식별한 수량 재료 사용량 생성
    private ObjectNode amount(String name) {
        return data.mapper.createObjectNode().put("ingredientId", data.id(name)).put("quantity", 10).put("unit", "g");
    }

    // 지정 요일의 상비 반찬 추가
    private void ready(ObjectNode plan, int index, String name) {
        ((ArrayNode) day(plan, index).get("readySides")).add(amount(name));
    }

    // 통과한 응답과 빈 오류 목록 확인
    private void assertValid(AiMealPlanRequest request, ObjectNode plan) {
        var result = data.validation.validate(request, plan.toString());
        assertThat(result.errors()).isEmpty();
        assertThat(result.isValid()).isTrue();
    }

    // 실패 결과와 피드백 사유 확인
    private void assertInvalid(AiMealPlanRequest request, String plan, String message) {
        var result = data.validation.validate(request, plan);
        assertThat(result.isValid()).isFalse();
        assertThat(result.response()).isNull();
        assertThat(result.errors()).isNotEmpty();
        if (message != null) {
            assertThat(result.errors()).anyMatch(error -> error.contains(message));
        }
    }
}
