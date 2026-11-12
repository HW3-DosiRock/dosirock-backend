package com.dosirock.auth.dto;

import com.dosirock.global.util.EmailNormalizer;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

// 인증 코드 발송 요청에 포함된 이메일과 인증 목적
public record EmailVerificationSendRequest(
        @NotBlank(message = "이메일을 입력해 주세요.")
        @Email(message = "올바른 이메일 주소를 입력해 주세요.")
        @Size(max = 255, message = "이메일은 255자 이하여야 합니다.")
        @Schema(description = "인증 코드를 받을 이메일", example = "user@example.com")
        String email,

        @NotNull(message = "인증 목적을 입력해 주세요.")
        @Pattern(regexp = "SIGNUP|PASSWORD_RESET", message = "인증 목적은 SIGNUP 또는 PASSWORD_RESET이어야 합니다.")
        @Schema(description = "이메일 인증 목적", allowableValues = {"SIGNUP", "PASSWORD_RESET"}, example = "SIGNUP")
        String purpose
) {

    // 생성자: 형식 검증 전 이메일 정규화(앞뒤 공백 제거 및 소문자 변환)
    public EmailVerificationSendRequest {
        if (email != null) {
            email = EmailNormalizer.normalize(email);
        }
    }
}
