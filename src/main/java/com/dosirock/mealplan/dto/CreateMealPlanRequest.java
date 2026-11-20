package com.dosirock.mealplan.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

// 이번 주 도시락 추천 받기 조건
public record CreateMealPlanRequest(
        @Schema(description = "먼저 사용할 재료 ID, 미선택 시 빈 목록", example = "[1]")
        @NotNull(message = "먼저 사용할 재료 목록을 전달해 주세요.")
        @Size(max = 58, message = "재료는 {max}개까지 선택할 수 있습니다.")
        List<@NotNull(message = "재료 ID는 필수입니다.")
                @Positive(message = "재료 ID는 양의 정수여야 합니다.") Long> priorityIngredientIds,
        @Schema(description = "먹고 싶은 재료 ID, 미선택 시 빈 목록", example = "[]")
        @NotNull(message = "먹고 싶은 재료 목록을 전달해 주세요.")
        @Size(max = 58, message = "재료는 {max}개까지 선택할 수 있습니다.")
        List<@NotNull(message = "재료 ID는 필수입니다.")
                @Positive(message = "재료 ID는 양의 정수여야 합니다.") Long> preferredIngredientIds,
        @Schema(description = "국물 포함 여부", example = "false")
        boolean includeSoup
) {
}
