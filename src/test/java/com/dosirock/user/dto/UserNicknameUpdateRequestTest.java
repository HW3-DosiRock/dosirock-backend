package com.dosirock.user.dto;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

// 닉네임 수정 요청의 공백 제거와 길이 및 허용 문자 검증
class UserNicknameUpdateRequestTest {

    // 앞뒤 공백 제거 후 최소 2자와 최대 10자 닉네임 허용 확인
    @Test
    @DisplayName("닉네임 앞뒤 공백 제거와 정상 입력 허용")
    void 닉네임_앞뒤_공백_제거와_정상_입력_허용() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            for (String nickname : new String[]{"돌1", "가나다라마바사아자차", "Rock123"}) {
                UserNicknameUpdateRequest request = new UserNicknameUpdateRequest(" " + nickname + " ");
                assertThat(request.nickname()).isEqualTo(nickname);
                assertThat(factory.getValidator().validate(request)).isEmpty();
            }
        }
    }

    // 필수값 누락과 길이 및 문자 조건 위반 거부 확인
    @Test
    @DisplayName("닉네임 누락과 길이 및 허용 문자 위반 거부")
    void 닉네임_누락과_길이_및_허용_문자_위반_거부() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            for (String nickname : new String[]{null, " ", "돌", "a".repeat(11), "돌 멩이", "돌멩이!", "돌🪨"}) {
                assertThat(factory.getValidator().validate(new UserNicknameUpdateRequest(nickname)))
                        .isNotEmpty().allMatch(violation ->
                                violation.getPropertyPath().toString().equals("nickname"));
            }
        }
    }
}
