package com.dosirock.price.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

// 비용 합계와 산정 상태, 입력 순서를 유지한 가격 누락 재료 목록
public record CostEstimate(
        // totalCost: 최종 합산 후 원 단위로 반올림한 금액, 미산정도 0이므로 status와 함께 확인
        BigDecimal totalCost,

        // status: 전체 산정, 부분 산정과 미산정 구분
        CostEstimationStatus status,

        // missingPriceIngredientIds: 가격이 없는 재료 ID의 입력 순서 유지, 누락이 없으면 빈 목록
        List<Long> missingPriceIngredientIds
) {

    // 생성자: 필수 결과값 확인과 누락 목록의 변경 불가능한 복사본 보관
    public CostEstimate {
        // 세 결과 필드의 null 거부, 가격 누락이 없는 경우에는 빈 목록 전달
        Objects.requireNonNull(totalCost, "비용 합계는 필수입니다.");
        Objects.requireNonNull(status, "비용 산정 상태는 필수입니다.");
        Objects.requireNonNull(missingPriceIngredientIds, "가격 누락 재료 목록은 null일 수 없습니다.");
        // 생성에 사용한 원본 목록을 바꿔도 이미 만든 산정 결과에 영향을 주지 않도록 불변 복사
        missingPriceIngredientIds = List.copyOf(missingPriceIngredientIds);
    }
}
