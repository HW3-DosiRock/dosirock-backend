package com.dosirock.inventory.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

// 내 냉장고 재료 한 줄 (iOS InventoryItem과 같은 칸)
public record InventoryItemResponse(
        Long ingredientId,
        String name,
        String unit,
        String managementType,      // QUANTITY(수량 관리) / PRESENCE(보유 여부만)
        BigDecimal quantity,        // PRESENCE 재료는 null
        LocalDate expirationDate,   // PRESENCE 재료는 null
        Boolean present             // PRESENCE는 true, QUANTITY는 null
) {
}
