package com.dosirock.mealplan.domain;

import com.dosirock.ingredient.domain.Ingredient;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

// 메뉴와 상비 반찬에 필요한 재료 및 사용량을 보관하는 값 타입
@Embeddable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MealPlanIngredient {

    // 비정상적으로 큰 AI 사용량의 저장을 막는 필요량 상한
    private static final BigDecimal MAX_QUANTITY = new BigDecimal("99999");

    // 단위와 허용 소수 자릿수의 기준이 되는 서비스 공통 재료
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ingredient_id", nullable = false)
    private Ingredient ingredient;

    // 기본 재료도 실제 사용량 저장, 입력값의 DB 반올림 방지를 위한 NUMERIC 사용
    @Column(name = "quantity", nullable = false, columnDefinition = "numeric")
    private BigDecimal quantity;

    // 생성자: 재료 기준의 정밀도에 맞는 양수 사용량 보관
    public MealPlanIngredient(Ingredient ingredient, BigDecimal quantity) {
        if (ingredient == null || quantity == null) {
            throw new IllegalArgumentException("계획의 재료와 필요량은 필수입니다.");
        }
        if (quantity.signum() <= 0 || quantity.compareTo(MAX_QUANTITY) > 0) {
            throw new IllegalArgumentException("재료 필요량은 0 초과 99,999 이하이어야 합니다.");
        }
        if (quantity.stripTrailingZeros().scale() > ingredient.getDecimalPlaces()) {
            throw new IllegalArgumentException("재료의 허용 소수 자릿수를 초과했습니다.");
        }
        this.ingredient = ingredient;
        this.quantity = quantity;
    }
}
