package com.dosirock.user.dto;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

// 외식 기준 금액의 필수값, 정수와 허용 범위 검증
class UserDiningOutCostUpdateRequestTest {

    // 최소 금액 1,000원과 최대 금액 100,000원 및 기본 금액 허용 확인
    @Test
    @DisplayName("허용 범위의 정수 금액 입력 허용")
    void 허용_범위의_정수_금액_입력_허용() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            for (String cost : new String[]{"1000", "12000", "100000"}) {
                assertThat(factory.getValidator().validate(
                        new UserDiningOutCostUpdateRequest(new BigDecimal(cost))
                )).isEmpty();
            }
        }
    }

    // 누락과 범위 밖 금액 및 소수 입력 거부 확인
    @Test
    @DisplayName("금액 누락과 허용 범위 위반 및 소수 입력 거부")
    void 금액_누락과_허용_범위_위반_및_소수_입력_거부() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            for (BigDecimal cost : new BigDecimal[]{null, BigDecimal.ZERO, new BigDecimal("999"),
                    new BigDecimal("100001"), new BigDecimal("12000.5"), new BigDecimal("12000.0")}) {
                assertThat(factory.getValidator().validate(new UserDiningOutCostUpdateRequest(cost)))
                        .isNotEmpty().allMatch(violation ->
                                violation.getPropertyPath().toString().equals("diningOutCost"));
            }
        }
    }

    // JSON 소수가 정수로 잘려 검증을 통과하지 않는지 DTO 변환 결과 확인
    @Test
    @DisplayName("JSON 소수 정밀도 유지와 입력 거부")
    void JSON_소수_정밀도_유지와_입력_거부() {
        UserDiningOutCostUpdateRequest request = JsonMapper.builder().build().readValue(
                "{\"diningOutCost\":12000.5}", UserDiningOutCostUpdateRequest.class
        );
        assertThat(request.diningOutCost()).isEqualByComparingTo("12000.5");
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            assertThat(factory.getValidator().validate(request)).isNotEmpty();
        }
    }
}
