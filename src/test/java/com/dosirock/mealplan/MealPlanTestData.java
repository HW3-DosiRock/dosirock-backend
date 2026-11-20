package com.dosirock.mealplan;

import com.dosirock.mealplan.domain.MealPlanDayType;
import com.dosirock.mealplan.dto.AiMealPlanRequest;
import com.dosirock.mealplan.dto.AiMealPlanResponse;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.List;

// 실제 API와 저장 Service 테스트에서 공유하는 비과금 AI 응답 자료
public final class MealPlanTestData {

    private MealPlanTestData() {
    }

    // 입력의 실제 재료 ID와 대상 주를 유지한 월~금 구성
    public static AiMealPlanResponse result(AiMealPlanRequest input) {
        List<AiMealPlanResponse.Day> days = new ArrayList<>();
        List<String> names = List.of("양파달걀볶음밥", "달걀덮밥", "양파덮밥", "달걀볶음밥", "양파비빔밥");
        for (int index = 0; index < 5; index++) {
            boolean withSoup = input.includeSoup() && index == 0;
            var ingredients = List.of(amount(input, "양파", "30"), amount(input, "달걀", "1"));
            var dish = new AiMealPlanResponse.Dish(withSoup ? "양파달걀볶음" : names.get(index), ingredients, 7);
            var soup = withSoup ? new AiMealPlanResponse.Dish("달걀국", List.of(amount(input, "달걀", "1")), 10) : null;
            days.add(new AiMealPlanResponse.Day(
                    DayOfWeek.of(index + 1),
                    withSoup ? MealPlanDayType.SOUP : MealPlanDayType.ONE,
                    soup,
                    List.of(dish),
                    index == 0 ? List.of(amount(input, "김치", "20")) : List.of()
            ));
        }
        return new AiMealPlanResponse(input.weekStartDate(), 1, List.copyOf(days));
    }

    // 기존 구성과 구별되는 메뉴 이름을 가진 전체 교체용 응답
    public static AiMealPlanResponse regenerated(AiMealPlanRequest input) {
        var source = result(input);
        var days = source.days().stream().map(day -> new AiMealPlanResponse.Day(
                day.weekday(),
                day.type(),
                day.soup() == null ? null : new AiMealPlanResponse.Dish(
                        "교체 " + day.soup().name(), day.soup().ingredients(), day.soup().estimatedMinutes()),
                day.dishes().stream().map(dish -> new AiMealPlanResponse.Dish(
                        "교체 " + dish.name(), dish.ingredients(), dish.estimatedMinutes())).toList(),
                day.readySides()
        )).toList();
        return new AiMealPlanResponse(input.weekStartDate(), 1, days);
    }

    // 재료명으로 입력 목록의 실제 식별자와 기준 단위 사용
    private static AiMealPlanResponse.Amount amount(AiMealPlanRequest input, String name, String quantity) {
        var ingredient = input.allowedIngredients().stream()
                .filter(item -> item.name().equals(name))
                .findFirst()
                .orElseThrow();
        return new AiMealPlanResponse.Amount(ingredient.ingredientId(), new BigDecimal(quantity), ingredient.unit());
    }
}
