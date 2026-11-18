package com.dosirock.mealplan.dto;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;

// 이번 주(월~금) 도시락 추천 결과
// 프론트 연동용 더미 응답, 실제 AI 출력과 서버 계산은 별도로 연결
public record MealPlanResponse(
        LocalDate weekStartDate,
        List<DayPlan> days,
        List<Shortage> shortages    // 이번 주에 사야 할 재료 (냉장고에 없거나 모자람)
) {

    // 하루 도시락
    public record DayPlan(
            DayOfWeek dayOfWeek,    // MONDAY ~ FRIDAY
            LocalDate date,
            int totalCookMinutes,
            List<Menu> menus        // 밥 제외 1~3개 요리
    ) {
    }

    // 요리 하나
    public record Menu(
            String name,
            int cookMinutes,
            List<MenuIngredient> ingredients,
            List<String> steps      // 조리 순서 4줄
    ) {
    }

    // 요리에 들어가는 재료
    public record MenuIngredient(
            Long ingredientId,
            String name,
            BigDecimal amount,      // 보유 여부와 관계없이 이번 메뉴에서 사용하는 양
            String unit,
            boolean owned           // 냉장고에 있으면 true
    ) {
    }

    // 사야 할 재료
    public record Shortage(
            Long ingredientId,
            String name,
            BigDecimal amount,
            String unit
    ) {
    }
}
