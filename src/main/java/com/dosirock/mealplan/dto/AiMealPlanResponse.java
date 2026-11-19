package com.dosirock.mealplan.dto;

import com.dosirock.mealplan.domain.MealPlanDayType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;

// AI가 제안한 대상 주와 요일별 요리 및 상비 반찬
public record AiMealPlanResponse(
        // weekStartDate: 요청과 같은 대상 주 시작일
        @NotNull LocalDate weekStartDate,

        // servings: 요청과 같은 1인분
        @NotNull @Min(1) @Max(1) Integer servings,

        // days: 월~금 5일, 순서와 중복은 Service에서 확인
        @NotNull @Size(min = 5, max = 5) List<@NotNull @Valid Day> days
) {
    // 요리와 상비 반찬을 구분한 하루 구성
    public record Day(
            // weekday: 해당 요일, 월요일부터 금요일 순서 유지
            @NotNull DayOfWeek weekday,

            // type: 하루 구성 유형, 국과 요리 개수의 기준
            @NotNull MealPlanDayType type,

            // soup: SOUP 유형일 때만 있고 나머지 유형은 null
            @Valid Dish soup,

            // dishes: 조리 요리, 유형별 개수는 Service에서 확인
            @NotNull @Size(min = 1, max = 2) List<@NotNull @Valid Dish> dishes,

            // readySides: 그대로 내는 상비 반찬, 없으면 빈 배열
            @NotNull @Size(max = 2) List<@NotNull @Valid Amount> readySides
    ) {
    }

    // 조리 요리의 이름과 사용량 및 예상 조리 시간
    public record Dish(
            // name: 통용되는 요리 이름, 같은 주 안에서 중복 불가
            @NotBlank String name,

            // ingredients: 조리에 사용하는 모든 허용 재료의 사용량
            @NotEmpty List<@NotNull @Valid Amount> ingredients,

            // estimatedMinutes: 메뉴별 예상 조리 시간, 하루 합계는 서버가 계산
            @NotNull @Positive Integer estimatedMinutes
    ) {
    }

    // 기준 단위로 표시한 재료별 사용량
    public record Amount(
            // ingredientId: 허용 재료 목록에 있는 재료 ID
            @NotNull @Positive Long ingredientId,

            // quantity: 0 초과 99,999 이하 사용량, 허용 소수 자릿수는 Service에서 확인
            @NotNull
            @DecimalMin(value = "0", inclusive = false)
            @DecimalMax(value = "99999", message = "재료 필요량은 99,999 이하이어야 합니다.") BigDecimal quantity,

            // unit: 허용 재료 기준과 같은 단위
            @NotBlank String unit
    ) {
    }
}
