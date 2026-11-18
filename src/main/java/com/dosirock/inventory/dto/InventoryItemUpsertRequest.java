package com.dosirock.inventory.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;

import java.math.BigDecimal;
import java.time.LocalDate;

// 수량 재료의 최종 보유량과 소비기한 또는 기본 재료의 보유 저장 요청
@Schema(description = "냉장고 재료 저장 요청")
public record InventoryItemUpsertRequest(
        @DecimalMin(value = "0", inclusive = false, message = "보유량은 0보다 커야 합니다.")
        @DecimalMax(value = "99999", message = "보유량은 99,999 이하여야 합니다.")
        @Schema(
                description = "수량 재료의 최종 보유량(필수), 기본 재료는 생략 또는 null",
                types = {"number", "null"},
                example = "300"
        )
        BigDecimal quantity,

        // 기본 재료의 null과 기존 과거 날짜를 허용하므로 조건부 필수값과 범위는 Service에서 검증
        @Schema(
                description = "수량 재료의 필수 소비기한, 기본 재료는 생략 또는 null",
                types = {"string", "null"},
                format = "date",
                example = "2026-12-02"
        )
        LocalDate expirationDate,

        // 재료 관리 방식에 따라 입력 허용 여부가 달라 Service에서 검증
        @Schema(
                description = "기본 재료는 true 필수, 수량 재료는 생략 또는 null",
                types = {"boolean", "null"},
                example = "true"
        )
        Boolean present
) {
}
