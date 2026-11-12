package com.dosirock.auth.dto;

import com.dosirock.global.util.EmailNormalizer;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

// 비밀번호 재설정 요청의 이메일, 확인을 완료한 코드와 새 비밀번호
public record PasswordResetRequest(
        // email: 비밀번호를 변경할 가입 이메일
        @NotBlank(message = "이메일을 입력해 주세요.")
        @Email(message = "올바른 이메일 주소를 입력해 주세요.")
        @Size(max = 255, message = "이메일은 255자 이하여야 합니다.")
        @Schema(description = "비밀번호를 변경할 가입 이메일", example = "user@example.com")
        String email,

        // code: 확인을 완료한 숫자 6자리 문자열, 앞자리 0 유지
        @NotBlank(message = "인증 코드를 입력해 주세요.")
        @Pattern(regexp = "[0-9]{6}", message = "인증 코드는 숫자 6자리여야 합니다.")
        @Schema(description = "PASSWORD_RESET 목적으로 확인을 완료한 숫자 6자리 문자열", example = "012345")
        String code,

        // newPassword: 현재 비밀번호와 다른 영문 및 숫자를 포함한 8~20자 비밀번호 원문
        @NotBlank(message = "새 비밀번호를 입력해 주세요.")
        @Size(min = 8, max = 20, message = "비밀번호는 8자 이상 20자 이하여야 합니다.")
        @Pattern(regexp = "(?s)(?=.*[A-Za-z])(?=.*[0-9]).*", message = "비밀번호에 영문과 숫자를 포함해 주세요.")
        @Schema(
                description = "현재 비밀번호와 다른 영문 및 숫자를 포함한 8~20자 새 비밀번호",
                format = "password",
                example = "Changed123!"
        )
        String newPassword
) {

    // 생성자: 형식 검증 전 이메일 정규화(앞뒤 공백 제거 및 소문자 변환)
    public PasswordResetRequest {
        if (email != null) {
            email = EmailNormalizer.normalize(email);
        }
    }
}
