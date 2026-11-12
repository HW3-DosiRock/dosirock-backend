package com.dosirock.auth.dto;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

// 비밀번호 재설정 요청의 이메일 정규화와 코드 및 새 비밀번호 입력 조건 검증
class PasswordResetRequestTest {

    // 정규화한 이메일과 코드 앞자리 0 유지, 비밀번호 길이의 양 끝 경계 허용 확인
    @Test
    @DisplayName("이메일 정규화와 코드 앞자리 0 유지 및 정상 요청 허용")
    void 이메일_정규화와_코드_앞자리_0_유지_및_정상_요청_허용() {
        for (String password : new String[]{"Abcd1234", "A1" + "a".repeat(18)}) {
            PasswordResetRequest request = new PasswordResetRequest(" User@Example.COM ", "012345", password);

            assertThat(request.email()).isEqualTo("user@example.com");
            assertThat(request.code()).isEqualTo("012345");
            assertThat(request.newPassword()).isEqualTo(password);
            assertThat(검증_오류_필드(request)).isEmpty();
        }
    }

    // 필수값이 빠진 재설정 요청의 필드별 검증 오류 확인
    @Test
    @DisplayName("이메일과 코드 및 새 비밀번호 누락 거부")
    void 이메일과_코드_및_새_비밀번호_누락_거부() {
        assertThat(검증_오류_필드(new PasswordResetRequest(null, null, null)))
                .containsExactlyInAnyOrder("email", "code", "newPassword");
        assertThat(검증_오류_필드(new PasswordResetRequest(" ", " ", " ")))
                .containsExactlyInAnyOrder("email", "code", "newPassword");
    }

    // 이메일 형식과 숫자 6자리 코드 조건 위반 거부 확인
    @Test
    @DisplayName("이메일과 인증 코드 형식 오류 거부")
    void 이메일과_인증_코드_형식_오류_거부() {
        assertThat(검증_오류_필드(new PasswordResetRequest("invalid-email", "012345", "Abcd1234")))
                .containsExactly("email");
        for (String code : new String[]{"12345", "1234567", "12345a", " 123456"}) {
            assertThat(검증_오류_필드(new PasswordResetRequest("user@example.com", code, "Abcd1234")))
                    .containsExactly("code");
        }
    }

    // 비밀번호 길이와 영문 및 숫자 포함 조건 위반 거부 확인
    @Test
    @DisplayName("새 비밀번호의 길이와 영문 및 숫자 조건 위반 거부")
    void 새_비밀번호의_길이와_영문_및_숫자_조건_위반_거부() {
        for (String password : new String[]{"Abc1234", "A1" + "a".repeat(19), "abcdefgh", "12345678"}) {
            assertThat(검증_오류_필드(new PasswordResetRequest("user@example.com", "012345", password)))
                    .containsExactly("newPassword");
        }
    }

    // Spring 실행 없이 DTO 제약 확인, 같은 필드의 여러 제약 오류는 필드명으로 묶음
    private Set<String> 검증_오류_필드(PasswordResetRequest request) {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            return factory.getValidator().validate(request).stream()
                    .map(violation -> violation.getPropertyPath().toString())
                    .collect(Collectors.toSet());
        }
    }
}
