package com.dosirock.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;

// 로그인과 토큰 재발급의 성공 결과로 전달할 토큰 원문
public record TokenResponse(
        // accessToken: 보호 API(로그인한 사용자만 호출할 수 있는 API)의 Bearer 인증에 사용할 JWT
        @Schema(
                description = "API 인증용 Access JWT, 유효기간 30분",
                example = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.signature"
        )
        String accessToken,

        // refreshToken: 토큰 재발급 요청에 사용할 무작위 문자열, DB에는 해시만 저장
        @Schema(description = "재발급용 Refresh 토큰, 유효기간 7일", example = "tP6Gv7ZpO8h2Xr3yN4w5Q6s7U8v9W0x1Y2z3A4b5C6D")
        String refreshToken
) {
}
