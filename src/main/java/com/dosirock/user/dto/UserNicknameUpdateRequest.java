package com.dosirock.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

// 로그인한 사용자의 닉네임 수정 요청
public record UserNicknameUpdateRequest(
        @NotBlank(message = "닉네임을 입력해 주세요.")
        @Size(min = 2, max = 10, message = "닉네임은 2자 이상 10자 이하여야 합니다.")
        @Pattern(regexp = "[\\p{IsHangul}A-Za-z0-9]+", message = "닉네임에는 한글, 영문, 숫자만 사용할 수 있습니다.")
        @Schema(description = "앞뒤 공백 제거 후 한글, 영문, 숫자로 구성된 2~10자 닉네임", example = "돌멩이2")
        String nickname
) {

    // 생성자: 형식 검증 전 닉네임 앞뒤 공백 제거
    public UserNicknameUpdateRequest {
        if (nickname != null) {
            nickname = nickname.strip();
        }
    }
}
