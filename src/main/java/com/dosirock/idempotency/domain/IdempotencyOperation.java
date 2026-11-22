package com.dosirock.idempotency.domain;

// 중복 요청 방지 기록의 작업별 적용 범위
public enum IdempotencyOperation {
    INVENTORY_ITEMS_UPSERT, // 냉장고 재료 일괄 저장 (신규 등록과 보유량 수정)
    COOKING_COMPLETE        // 요일별 조리 완료 (재고 차감과 조리 기록 저장)
}
