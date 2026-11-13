package com.dosirock.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

// 로그인한 사용자의 외식 기준 금액 수정 요청
public record UserDiningOutCostUpdateRequest(
        // BigDecimal: JSON 소수를 정수로 잘라내지 않고 소수 입력 자체를 검증
        @NotNull(message = "외식 기준 금액을 입력해 주세요.")
        @DecimalMin(value = "1000", message = "외식 기준 금액은 1,000원 이상이어야 합니다.")
        @DecimalMax(value = "100000", message = "외식 기준 금액은 100,000원 이하여야 합니다.")
        @Digits(integer = 6, fraction = 0, message = "외식 기준 금액은 정수로 입력해 주세요.")
        @Schema(
                description = "외식 한 끼에 사용하는 기준 금액 (원), 1,000~100,000원 정수",
                implementation = Integer.class,
                example = "12000"
        )
        BigDecimal diningOutCost
) {
}
