package com.dosirock.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

// 현재 Refresh 토큰을 제출하는 토큰 재발급 요청
public record TokenRefreshRequest(
        // refreshToken: 로그인 또는 직전 재발급 응답의 토큰 원문, 공백 제거 등 변환 미적용
        @Schema(
                description = "현재 사용 중인 43자 Refresh 토큰",
                example = "tP6Gv7ZpO8h2Xr3yN4w5Q6s7U8v9W0x1Y2z3A4b5C6D"
        )
        @NotBlank(message = "Refresh 토큰을 입력해 주세요.")
        @Pattern(regexp = "[A-Za-z0-9_-]{43}", message = "Refresh 토큰 형식이 올바르지 않습니다.")
        String refreshToken
) {
}
