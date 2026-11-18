package com.dosirock.inventory.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

// 냉장고에 재료 넣기 (이미 있으면 값 수정)
public record InventoryItemUpsertRequest(
        BigDecimal quantity,        // PRESENCE 재료는 null
        LocalDate expirationDate,   // PRESENCE 재료는 null
        Boolean present             // PRESENCE는 true, QUANTITY는 null
) {
}
