package com.dosirock.recipe.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.util.List;

// AI가 작성한 조리 단계 또는 작성 불가 사유, 메뉴의 재료와 기준 수량은 재생성하지 않음
public record AiRecipeResponse(
        // status: 조리법 작성 성공 또는 입력 재료로 작성 불가
        @NotNull Status status,

        // reason: UNABLE일 때 작성 불가 사유, OK일 때 null
        String reason,

        // steps: 조리 순서대로 반환할 단계, UNABLE일 때 빈 목록
        @NotNull List<@NotNull @Valid Step> steps
) {

    // 통신 실패와 구분하는 조리법 작성 결과
    public enum Status {
        OK,
        UNABLE
    }

    // 조리 설명과 해당 단계에서 사용하는 재료 ID
    public record Step(
            @NotBlank String instruction,

            // ingredientIds: 단계별 사용 재료 ID, 중복 확인을 위해 List로 수신
            @NotNull List<@NotNull @Positive Long> ingredientIds
    ) {
    }
}
