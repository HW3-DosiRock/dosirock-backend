package com.dosirock.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

// 로그인한 사용자의 현재 비밀번호 확인과 새 비밀번호 변경 요청
public record UserPasswordChangeRequest(
        @NotBlank(message = "현재 비밀번호를 입력해 주세요.")
        @Size(min = 8, max = 20, message = "비밀번호는 8자 이상 20자 이하여야 합니다.")
        @Schema(description = "현재 로그인 비밀번호", format = "password", example = "Dosirock12!")
        String currentPassword,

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
}
