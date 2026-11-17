package com.dosirock.price.domain;

// 계산 대상 재료의 가격 유무에 따른 비용 산정 상태
public enum CostEstimationStatus {
    COMPLETE,   // 전체 산정, 계산 대상이 없는 정상 0원 포함
    PARTIAL,    // 일부 재료의 가격 누락
    UNAVAILABLE // 모든 계산 대상 재료의 가격 누락
}
