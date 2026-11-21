package com.dosirock.cooking.domain;

import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.ingredient.domain.IngredientUnit;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

// 완료 당시 재료 정보와 하루 필요량, 차감량 및 부족량을 보관하는 값 타입
@Embeddable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CookingRecordIngredient {

    // 사용 내역과 연결할 서비스 공통 재료
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ingredient_id", nullable = false)
    private Ingredient ingredient;

    // 기준 재료 이름이 바뀌어도 유지할 완료 당시 이름
    @Column(name = "name", nullable = false, columnDefinition = "text")
    private String name;

    // 완료 당시 수량 계산 단위
    @Enumerated(EnumType.STRING)
    @Column(name = "unit", nullable = false, length = 16)
    private IngredientUnit unit;

    // 차감 여부를 판단한 완료 당시 관리 방식
    @Enumerated(EnumType.STRING)
    @Column(name = "management_type", nullable = false, length = 16)
    private IngredientManagementType managementType;

    // 국과 요리, 상비 반찬을 합산한 하루 전체 필요량
    @Column(name = "required_quantity", nullable = false, columnDefinition = "numeric")
    private BigDecimal requiredQuantity;

    // 실제 재고 차감량, 기본 재료는 0
    @Column(name = "deducted_quantity", nullable = false, columnDefinition = "numeric")
    private BigDecimal deductedQuantity;

    // 완료 당시 필요량 중 부족했던 수량
    @Column(name = "shortage_quantity", nullable = false, columnDefinition = "numeric")
    private BigDecimal shortageQuantity;

    // 예상 재료비 계산에서 해당 재료 가격이 누락됐는지 여부
    @Column(name = "price_missing", nullable = false)
    private boolean priceMissing;

    // 생성자: 재료 기준의 정밀도와 관리 방식에 맞는 사용 내역 보관
    public CookingRecordIngredient(
            Ingredient ingredient,
            BigDecimal requiredQuantity,
            BigDecimal deductedQuantity,
            BigDecimal shortageQuantity,
            boolean priceMissing
    ) {
        if (ingredient == null || ingredient.getName() == null || ingredient.getName().isBlank()
                || ingredient.getUnit() == null || ingredient.getManagementType() == null
                || requiredQuantity == null || deductedQuantity == null || shortageQuantity == null) {
            throw new IllegalArgumentException("조리 기록의 재료 정보와 필요량, 차감량 및 부족량은 필수입니다.");
        }
        if (requiredQuantity.signum() <= 0 || deductedQuantity.signum() < 0 || shortageQuantity.signum() < 0) {
            throw new IllegalArgumentException("필요량은 양수이며 차감량과 부족량은 0 이상이어야 합니다.");
        }

        // 하루 합산량에는 단건 상한을 적용하지 않고 재료별 허용 소수 자릿수 확인
        for (BigDecimal quantity : new BigDecimal[]{requiredQuantity, deductedQuantity, shortageQuantity}) {
            if (quantity.stripTrailingZeros().scale() > ingredient.getDecimalPlaces()) {
                throw new IllegalArgumentException("재료의 허용 소수 자릿수를 초과했습니다.");
            }
        }
        if (ingredient.getManagementType() == IngredientManagementType.QUANTITY) {
            if (requiredQuantity.compareTo(deductedQuantity.add(shortageQuantity)) != 0) {
                throw new IllegalArgumentException("수량 재료의 필요량은 차감량과 부족량의 합이어야 합니다.");
            }
        } else if (deductedQuantity.signum() != 0
                || (shortageQuantity.signum() != 0 && shortageQuantity.compareTo(requiredQuantity) != 0)) {
            // 기본 재료는 차감하지 않고 보유 여부에 따라 부족량만 구분
            throw new IllegalArgumentException("기본 재료는 차감량 0, 부족량 0 또는 필요량 전체로 기록해야 합니다.");
        }

        this.ingredient = ingredient;
        this.name = ingredient.getName();
        this.unit = ingredient.getUnit();
        this.managementType = ingredient.getManagementType();
        this.requiredQuantity = requiredQuantity;
        this.deductedQuantity = deductedQuantity;
        this.shortageQuantity = shortageQuantity;
        this.priceMissing = priceMissing;
    }
}
