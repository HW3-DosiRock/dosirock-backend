package com.dosirock.idempotency.domain;

// 중복 요청 방지 기록의 작업별 적용 범위
public enum IdempotencyOperation {
    INVENTORY_ITEMS_UPSERT // 구매 재료의 최종 보유 정보 일괄 저장
}
