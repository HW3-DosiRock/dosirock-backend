package com.dosirock.mealplan.dto;

import com.dosirock.mealplan.domain.MealPlanDayType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;

// 저장된 주간 계획의 식별자와 추천 조건 및 월~금 구성
public record MealPlanResponse(
        @Schema(description = "주간 계획 식별자, 확정과 다시 제안 요청에 사용")
        Long mealPlanId,

        @Schema(description = "생성에 반영한 먼저 사용할 재료 ID 목록")
        List<Long> priorityIngredientIds,

        @Schema(description = "생성에 반영한 먹고 싶은 재료 ID 목록")
        List<Long> preferredIngredientIds,

        @Schema(description = "생성에 반영한 국물 포함 여부")
        boolean includeSoup,

        @Schema(description = "월요일부터 금요일 순서의 5일 구성")
        List<DayPlan> days
) {

    // 하루의 국과 조리 요리, 상비 반찬 및 합산 조리 시간
    public record DayPlan(
            @Schema(description = "해당 요일")
            DayOfWeek dayOfWeek,

            @Schema(description = "해당 요일의 날짜")
            LocalDate date,

            @Schema(description = "한그릇형 ONE, 반찬형 SIDE, 국물 포함형 SOUP")
            MealPlanDayType type,

            @Schema(description = "국과 조리 요리의 예상 시간 합계(분), 상비 반찬 제외")
            int totalCookMinutes,

            @Schema(description = "국 또는 찌개, SOUP이 아니면 null", types = {"object", "null"})
            Menu soup,

            @Schema(description = "조리 요리 목록, 국과 상비 반찬 제외")
            List<Menu> dishes,

            @Schema(description = "그대로 제공하는 상비 반찬, 없으면 빈 목록")
            List<MenuIngredient> readySides,

            @Schema(description = "해당 요일 계획 다시 제안의 남은 일일 횟수", minimum = "0", maximum = "2")
            int remainingResuggestionCount,

            @Schema(description = "해당 요일의 조리 완료 여부")
            boolean completed
    ) {
    }

    // 상세 레시피에서 사용할 메뉴 식별자와 실제 사용 재료
    public record Menu(
            @Schema(description = "메뉴 식별자")
            Long menuId,

            @Schema(description = "메뉴 이름")
            String name,

            @Schema(description = "메뉴별 예상 조리 시간(분)")
            int cookMinutes,

            @Schema(description = "메뉴에 사용하는 재료별 필요량")
            List<MenuIngredient> ingredients
    ) {
    }

    // 보유량과 관계없이 계획에서 사용하는 재료별 필요량
    public record MenuIngredient(
            @Schema(description = "서비스 공통 재료 ID")
            Long ingredientId,

            @Schema(description = "재료 이름")
            String name,

            @Schema(description = "재료 기준 단위의 필요량")
            BigDecimal amount,

            @Schema(description = "재료 기준 단위", allowableValues = {"g", "ml", "개"})
            String unit
    ) {
    }
}
