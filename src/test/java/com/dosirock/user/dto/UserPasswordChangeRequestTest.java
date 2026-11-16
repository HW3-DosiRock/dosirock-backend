package com.dosirock.user.dto;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

// 현재 비밀번호와 새 비밀번호의 필수값 및 새 비밀번호 형식 검증
class UserPasswordChangeRequestTest {

    // 비밀번호 원문 유지와 새 비밀번호의 최소 8자 및 최대 20자 허용 확인
    @Test
    @DisplayName("비밀번호 원문 유지와 정상 입력 허용")
    void 비밀번호_원문_유지와_정상_입력_허용() {
        for (String password : new String[]{"Abcd1234", "A1" + "a".repeat(18)}) {
            UserPasswordChangeRequest request = new UserPasswordChangeRequest("Current123!", password);
            assertThat(request.currentPassword()).isEqualTo("Current123!");
            assertThat(request.newPassword()).isEqualTo(password);
            assertThat(검증_오류_필드(request)).isEmpty();
        }
    }

    // 현재 비밀번호와 새 비밀번호 누락 및 빈 문자열 거부 확인
    @Test
    @DisplayName("현재 비밀번호와 새 비밀번호 누락 거부")
    void 현재_비밀번호와_새_비밀번호_누락_거부() {
        assertThat(검증_오류_필드(new UserPasswordChangeRequest(null, null)))
                .containsExactlyInAnyOrder("currentPassword", "newPassword");
        assertThat(검증_오류_필드(new UserPasswordChangeRequest(" ", " ")))
                .containsExactlyInAnyOrder("currentPassword", "newPassword");
    }

    // 길이와 영문 및 숫자 포함 조건 위반 거부 확인
    @Test
    @DisplayName("비밀번호 길이와 새 비밀번호 형식 위반 거부")
    void 비밀번호_길이와_새_비밀번호_형식_위반_거부() {
        for (String password : new String[]{"Abc1234", "A1" + "a".repeat(19), "abcdefgh", "12345678"}) {
            assertThat(검증_오류_필드(new UserPasswordChangeRequest("Current123!", password)))
                    .containsExactly("newPassword");
        }
        assertThat(검증_오류_필드(new UserPasswordChangeRequest("a".repeat(21), "Changed123!")))
                .containsExactly("currentPassword");
    }

    // Spring 실행 없이 DTO의 필드별 검증 오류 확인
    private Set<String> 검증_오류_필드(UserPasswordChangeRequest request) {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            return factory.getValidator().validate(request).stream()
                    .map(violation -> violation.getPropertyPath().toString())
                    .collect(Collectors.toSet());
        }
    }
}
