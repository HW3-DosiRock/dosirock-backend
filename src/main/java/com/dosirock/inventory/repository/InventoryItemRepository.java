package com.dosirock.inventory.repository;

import com.dosirock.inventory.domain.InventoryItem;
import org.springframework.data.jpa.repository.JpaRepository;

// 사용자별 냉장고 재고의 저장과 조회를 담당하는 Repository
public interface InventoryItemRepository extends JpaRepository<InventoryItem, Long> {
}
