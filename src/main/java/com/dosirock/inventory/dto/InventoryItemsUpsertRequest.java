package com.dosirock.inventory.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

// 구매 재료의 최종 보유 정보를 한 번에 저장하는 요청
@Schema(description = "구매 재료 일괄 저장 요청")
public record InventoryItemsUpsertRequest(
        @NotEmpty(message = "저장할 재료를 한 개 이상 입력해 주세요.")
        @Size(max = MAX_ITEMS, message = "재료는 한 번에 {max}개까지 저장할 수 있습니다.")
        @Schema(description = "저장할 재료 목록")
        List<@NotNull(message = "재료 항목은 null일 수 없습니다.") @Valid Item> items
) {
    // 허용 재료 58종을 넘는 요청을 앞단에서 막는 요청 크기 상한
    private static final int MAX_ITEMS = 58;

    // 서비스 공통 재료 ID와 관리 방식별 최종 보유 정보
    @Schema(description = "일괄 저장할 재료의 최종 보유 정보")
    public record Item(
            @NotNull(message = "재료 ID를 입력해 주세요.")
            @Schema(description = "서비스 공통 재료 ID", example = "1")
            Long ingredientId,

            @DecimalMin(value = "0", inclusive = false, message = "보유량은 0보다 커야 합니다.")
            @DecimalMax(value = "99999", message = "보유량은 99,999 이하여야 합니다.")
            @Schema(
                    description = "수량 재료의 최종 보유량(필수), 기본 재료는 생략 또는 null",
                    types = {"number", "null"},
                    example = "300"
            )
            BigDecimal quantity,

            // 관리 방식별 필수 여부와 기존 날짜에 따른 입력 범위는 Service에서 검증
            @Schema(
                    description = "수량 재료의 필수 소비기한, 기본 재료는 생략 또는 null",
                    types = {"string", "null"},
                    format = "date",
                    example = "2026-12-02"
            )
            LocalDate expirationDate,

            // 관리 방식에 따라 입력 허용 여부가 달라 Service에서 검증
            @Schema(
                    description = "기본 재료는 true 필수, 수량 재료는 생략 또는 null",
                    types = {"boolean", "null"},
                    example = "true"
            )
            Boolean present
    ) {
    }
}
