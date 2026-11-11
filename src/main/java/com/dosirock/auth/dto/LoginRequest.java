package com.dosirock.auth.dto;

import com.dosirock.global.util.EmailNormalizer;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

// 이메일과 비밀번호를 전달하는 로그인 요청
public record LoginRequest(
        // email: 가입한 이메일 주소, 앞뒤 공백 제거 후 소문자 변환
        @Schema(description = "가입한 이메일 주소", example = "stone@example.com")
        @NotBlank(message = "이메일을 입력해 주세요.")
        @Email(message = "올바른 이메일 주소를 입력해 주세요.")
        @Size(max = 255, message = "이메일은 255자 이하여야 합니다.")
        String email,

        // password: 가입 시 설정한 비밀번호 원문, 공백 제거와 대소문자 변환 미적용
        @Schema(description = "가입 시 설정한 비밀번호", example = "Dosirock12!", format = "password")
        @NotBlank(message = "비밀번호를 입력해 주세요.")
        @Size(min = 8, max = 20, message = "비밀번호는 8자 이상 20자 이하여야 합니다.")
        String password
) {

    // 생성자: 형식 검증 전 이메일 정규화(앞뒤 공백 제거 및 소문자 변환)
    public LoginRequest {
        if (email != null) {
            email = EmailNormalizer.normalize(email);
        }
    }
}
