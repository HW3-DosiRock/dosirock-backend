package com.dosirock.auth.dto;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

// 회원가입 요청 DTO의 필수 확인과 동의 항목 검증
class SignupRequestTest {

    // 연령 미확인, 필수 동의 미완료와 회원가입 토큰 누락의 필드별 검증 오류 확인
    @Test
    @DisplayName("연령 미확인, 필수 동의 미완료 및 회원가입 토큰 누락의 검증 오류")
    void 연령과_필수_동의_미확인_및_토큰_누락의_검증_오류() {
        SignupRequest request = new SignupRequest(
                "user@example.com",
                "Dosirock12!",
                "돌멩이1",
                null,
                false,
                null,
                "1.0",
                false,
                "1.0"
        );

        // Spring 실행 없이 DTO 제약을 확인하고 검증 자원 자동 해제
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            Validator validator = factory.getValidator();

            assertThat(validator.validate(request))
                    .extracting(violation -> violation.getPropertyPath().toString())
                    .containsExactlyInAnyOrder(
                            "signupToken",
                            "ageConfirmed",
                            "serviceTermsAgreed",
                            "privacyConsentAgreed"
                    );
        }
    }
}
