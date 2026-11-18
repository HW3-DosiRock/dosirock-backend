package com.dosirock.price.domain;

import com.dosirock.ingredient.domain.IngredientUnit;

import java.math.BigDecimal;
import java.time.LocalDate;

// 참고 시세 표시와 비용 계산에 전달하는 재료별 가격 조회 결과
public record IngredientPrice(
        Long ingredientId,

        // source: 대표 가격 매핑의 가격 출처
        PriceSource source,

        // status: 조사일 경과와 이력 유무로 정한 가격 사용 가능 여부
        PriceStatus status,

        // price: 계산용 원본 가격, 사용할 수 없는 가격은 null
        BigDecimal price,
        // displayPrice: 원 단위로 반올림한 표시 가격, 계산에 사용하지 않음
        BigDecimal displayPrice,

        // baseQuantity, baseUnit: 가격에 대응하는 수량과 재료 단위, 사용할 수 없는 가격은 null
        BigDecimal baseQuantity,
        IngredientUnit baseUnit,

        // rawUnit, rawUnitSize: 출처의 원본 규격, 서버 등록 기준가격은 null
        String rawUnit,
        String rawUnitSize,

        // surveyDate: 실제 조사일, 365일을 초과해도 유지하며 이력이 없을 때만 null
        LocalDate surveyDate,

        // changeRate, changeDirection: 비교 자료 부재와 서버 등록 기준가격은 모두 null
        BigDecimal changeRate,
        PriceChangeDirection changeDirection
) {

    // 가격 없음 결과 생성 (가격과 규격 및 변동 정보는 비우고, 확인된 출처와 조사일은 유지)
    public static IngredientPrice unavailable(
            Long ingredientId,
            PriceSource source,
            LocalDate surveyDate
    ) {
        return new IngredientPrice(
                ingredientId,
                source,
                PriceStatus.UNAVAILABLE,
                null,
                null,
                null,
                null,
                null,
                null,
                surveyDate,
                null,
                null
        );
    }
}
