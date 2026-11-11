package com.dosirock.auth.dto;

import com.dosirock.global.util.EmailNormalizer;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

// 회원가입에 필요한 계정 정보, 회원가입 토큰과 필수 동의 항목
public record SignupRequest(
        // email: 이메일 인증에 사용한 가입 이메일, 최대 255자
        @NotBlank(message = "이메일을 입력해 주세요.")
        @Email(message = "올바른 이메일 주소를 입력해 주세요.")
        @Size(max = 255, message = "이메일은 255자 이하여야 합니다.")
        @Schema(description = "이메일 인증에 사용한 주소", example = "user@example.com")
        String email,

        // password: 영문과 숫자를 포함한 8~20자 비밀번호 원문, Service에서 BCrypt 해시로 변환 후 저장
        @NotBlank(message = "비밀번호를 입력해 주세요.")
        @Size(min = 8, max = 20, message = "비밀번호는 8자 이상 20자 이하여야 합니다.")
        @Pattern(regexp = "(?s)(?=.*[A-Za-z])(?=.*[0-9]).*", message = "비밀번호에 영문과 숫자를 포함해 주세요.")
        @Schema(description = "영문과 숫자를 포함한 8~20자 비밀번호", example = "Dosirock12!")
        String password,

        // nickname: 앞뒤 공백 제거 후 한글, 영문, 숫자로 구성된 2~10자 닉네임
        @NotBlank(message = "닉네임을 입력해 주세요.")
        @Size(min = 2, max = 10, message = "닉네임은 2자 이상 10자 이하여야 합니다.")
        @Pattern(regexp = "[\\p{IsHangul}A-Za-z0-9]+", message = "닉네임에는 한글, 영문, 숫자만 사용할 수 있습니다.")
        @Schema(description = "앞뒤 공백 제거 후 한글, 영문, 숫자로 구성된 2~10자 닉네임", example = "돌멩이1")
        String nickname,

        // signupToken: 이메일 인증 확인 성공 시 받은 회원가입 토큰 원문, 32바이트 난수를 Base64URL로 변환한 43자 문자열
        // DB에 저장된 해시와의 일치 여부 및 만료는 Service에서 검증
        @NotNull(message = "회원가입 토큰을 입력해 주세요.")
        @Pattern(regexp = "[A-Za-z0-9_-]{43}", message = "회원가입 토큰 형식이 올바르지 않습니다.")
        @Schema(
                description = "이메일 인증 확인 응답의 data.signupToken",
                example = "c7fO7eMZdRsHvJtUOMftRYEDpk_GYLyYvLFrJKn-tHo"
        )
        String signupToken,

        // ageConfirmed: 만 14세 이상 확인 여부, true 필수
        // Boolean: 누락 시 null, 미선택 시 false 구분. @NotNull로 누락 거부, @AssertTrue로 false 거부
        @NotNull(message = "만 14세 이상 여부를 확인해 주세요.")
        @AssertTrue(message = "만 14세 이상만 가입할 수 있습니다.")
        @Schema(description = "만 14세 이상 확인 여부, true 필수", example = "true")
        Boolean ageConfirmed,

        // serviceTermsAgreed: 서비스 이용약관 동의 여부, true 필수
        @NotNull(message = "서비스 이용약관에 동의해 주세요.")
        @AssertTrue(message = "서비스 이용약관에 동의해 주세요.")
        @Schema(description = "서비스 이용약관 동의 여부, true 필수", example = "true")
        Boolean serviceTermsAgreed,

        // serviceTermsVersion: 동의한 서비스 이용약관 버전
        // 문서 버전의 필수 입력과 길이는 DTO에서, 현재 적용 중인 버전과의 일치 여부는 Service에서 검증
        @NotBlank(message = "서비스 이용약관 버전을 입력해 주세요.")
        @Size(max = 32, message = "서비스 이용약관 버전은 32자 이하여야 합니다.")
        @Schema(description = "동의한 서비스 이용약관 버전, 현재 적용 버전과 일치 필수", example = "1.0")
        String serviceTermsVersion,

        // privacyConsentAgreed: 개인정보 수집 및 이용 동의 여부, true 필수
        @NotNull(message = "개인정보 수집 및 이용에 동의해 주세요.")
        @AssertTrue(message = "개인정보 수집 및 이용에 동의해 주세요.")
        @Schema(description = "개인정보 수집 및 이용 동의 여부, true 필수", example = "true")
        Boolean privacyConsentAgreed,

        // privacyConsentVersion: 동의한 개인정보 수집 및 이용 동의 문서 버전
        @NotBlank(message = "개인정보 수집 및 이용 동의 문서 버전을 입력해 주세요.")
        @Size(max = 32, message = "개인정보 수집 및 이용 동의 문서 버전은 32자 이하여야 합니다.")
        @Schema(description = "동의한 개인정보 수집 및 이용 동의 문서 버전, 현재 적용 버전과 일치 필수", example = "1.0")
        String privacyConsentVersion
) {

    // 생성자: 형식 검증 전 이메일 정규화(앞뒤 공백 제거 및 소문자 변환)와 닉네임 앞뒤 공백 제거
    public SignupRequest {
        // 누락된 값은 변환하지 않고 @NotBlank에서 검증하도록 null 확인
        if (email != null) {
            email = EmailNormalizer.normalize(email);
        }
        if (nickname != null) {
            nickname = nickname.strip();
        }
    }
}
