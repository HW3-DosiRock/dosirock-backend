package com.dosirock.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

// 로그인한 사용자의 현재 비밀번호 확인과 새 비밀번호 변경 요청
public record UserPasswordChangeRequest(
        @NotBlank(message = "현재 비밀번호를 입력해 주세요.")
        @Size(min = 8, max = 20, message = "비밀번호는 8자 이상 20자 이하여야 합니다.")
        String currentPassword,

        @NotBlank(message = "새 비밀번호를 입력해 주세요.")
        @Size(min = 8, max = 20, message = "비밀번호는 8자 이상 20자 이하여야 합니다.")
        @Pattern(regexp = "(?s)(?=.*[A-Za-z])(?=.*[0-9]).*", message = "비밀번호에 영문과 숫자를 포함해 주세요.")
        String newPassword
) {
}
