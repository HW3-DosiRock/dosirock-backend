package com.dosirock.price.domain;

// 실제 조사일 경과와 가격 이력 유무에 따른 가격 상태
public enum PriceStatus {
    AVAILABLE,  // 조사일 경과 30일 이하, 계산에 사용
    STALE,      // 조사일 경과 31~365일, 오래된 자료로 안내하며 계산에 사용
    UNAVAILABLE // 이력 부재 또는 조사일 경과 365일 초과, 계산에서 제외
}
