package com.dosirock.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;

// 이메일 인증 확인 성공 응답의 data에 포함할 회원가입 토큰
public record EmailVerificationConfirmResponse(
        @Schema(description = "가입 요청에 제출할 일회용 회원가입 토큰")
        String signupToken
) {
}
