package com.dosirock.price.domain;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

// DB와 현재 날짜에 의존하지 않는 사용분 비용, 산정 상태와 변동률 계산
public final class PriceCalculator {

    // 생성자: 정적 계산 메서드만 사용하는 클래스의 객체 생성 방지
    private PriceCalculator() {
    }

    // 양수 가격과 기준 수량, 사용 수량에 따른 원 단위 반올림 전 비용 계산
    public static BigDecimal calculateCost(
            BigDecimal price,
            BigDecimal baseQuantity,
            BigDecimal quantity
    ) {
        // signum() <= 0: 소수 수량을 정수로 자르지 않고 0과 음수를 함께 거부
        if (price == null || price.signum() <= 0
                || baseQuantity == null || baseQuantity.signum() <= 0
                || quantity == null || quantity.signum() <= 0) {
            throw new IllegalArgumentException("가격과 기준 수량, 사용 수량은 양수여야 합니다.");
        }
        // 기준 수량 전체의 가격을 실제 사용 수량만큼 환산하기 위한 단위당 가격 계산
        // DECIMAL128: 순환소수 나눗셈의 정밀도 지정, 원 단위 반올림은 합산 후 수행
        return price.divide(baseQuantity, MathContext.DECIMAL128).multiply(quantity);
    }

    // 계산된 비용의 최종 반올림과 가격 누락 범위에 따른 산정 결과 생성
    // 비용 Map에는 계산한 항목만 포함하고 가격이 없는 재료 ID는 별도 목록으로 전달
    public static CostEstimate estimate(
            Map<Long, BigDecimal> costs,
            List<Long> missingPriceIngredientIds
    ) {
        // requireNonNull: 빈 Map과 빈 목록은 허용하고 null 객체만 거부
        Objects.requireNonNull(costs, "재료별 비용 Map은 null일 수 없습니다.");
        Objects.requireNonNull(missingPriceIngredientIds, "가격 누락 재료 목록은 null일 수 없습니다.");

        // Set은 중복을 제거하므로 원본 List와 개수가 다르면 중복 ID 존재, 결과 순서는 원본 List 유지
        Set<Long> missingIds = new HashSet<>(missingPriceIngredientIds);
        if (missingIds.contains(null) || missingIds.size() != missingPriceIngredientIds.size()) {
            throw new IllegalArgumentException("가격 누락 재료 ID에는 null이나 중복값을 넣을 수 없습니다.");
        }

        // Map 항목의 key는 재료 ID, value는 원 단위 반올림 전 비용
        BigDecimal totalCost = BigDecimal.ZERO;
        for (Map.Entry<Long, BigDecimal> entry : costs.entrySet()) {
            // 가격이 없는 재료는 별도 목록으로 받으므로 비용 Map의 null과 음수 금액은 거부
            if (entry.getKey() == null || entry.getValue() == null || entry.getValue().signum() < 0) {
                throw new IllegalArgumentException("재료 ID와 비용은 null일 수 없으며, 비용은 0 이상이어야 합니다.");
            }
            // 계산에 포함한 재료를 동시에 누락으로 분류해 잘못된 부분 산정이 되는 상황 방지
            if (missingIds.contains(entry.getKey())) {
                throw new IllegalArgumentException("비용을 계산한 재료 ID는 가격 누락 목록에 포함할 수 없습니다.");
            }
            // BigDecimal은 불변이므로 add 결과를 다시 대입해 개별 원 단위 반올림 없이 누적
            totalCost = totalCost.add(entry.getValue());
        }

        // 합계가 0원이어도 가격 전체 누락과 정상 계산 결과를 구분하기 위한 상태 판정
        CostEstimationStatus status;
        if (missingPriceIngredientIds.isEmpty()) {
            // 누락이 없는 전체 산정, 양쪽 입력이 모두 비어 있는 경우도 정상 0원
            status = CostEstimationStatus.COMPLETE;
        } else if (costs.isEmpty()) {
            // 누락 목록은 있지만 계산된 비용이 없어 모든 대상의 가격을 모르는 미산정
            status = CostEstimationStatus.UNAVAILABLE;
        } else {
            // 계산된 비용과 누락 재료가 모두 있어 알려진 비용만 합산한 부분 산정
            status = CostEstimationStatus.PARTIAL;
        }

        // setScale(0, HALF_UP): 합산이 끝난 금액만 원 단위로 반올림, 예: 12.5원 -> 13원
        return new CostEstimate(
                totalCost.setScale(0, RoundingMode.HALF_UP),
                status,
                missingPriceIngredientIds
        );
    }

    // 양수 비교 가격이 있을 때 소수점 첫째 자리로 반올림한 지난주 대비 변동률 계산
    public static BigDecimal calculateChangeRate(
            BigDecimal price,
            BigDecimal weekAgoPrice
    ) {
        // 현재 가격이 없는 항목은 Service에서 제외하며, 계산기에 전달된 경우 잘못된 호출로 처리
        if (price == null || price.signum() <= 0) {
            throw new IllegalArgumentException("현재 가격은 양수여야 합니다.");
        }
        // 지난주 원본의 0과 음수는 저장할 수 있지만 유효한 비교 가격으로는 사용하지 않음
        if (weekAgoPrice == null || weekAgoPrice.signum() <= 0) {
            return null;
        }
        // 가격 차이를 지난주 가격으로 나눈 뒤 100을 곱해 퍼센트로 환산
        // 반올림 후 부호로 방향을 판정할 수 있도록 표시 정밀도를 소수점 첫째 자리로 통일
        return price.subtract(weekAgoPrice)
                .divide(weekAgoPrice, MathContext.DECIMAL128)
                .multiply(BigDecimal.valueOf(100))
                .setScale(1, RoundingMode.HALF_UP);
    }
}
