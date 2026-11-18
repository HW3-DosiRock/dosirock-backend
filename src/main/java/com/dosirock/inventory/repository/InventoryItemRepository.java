package com.dosirock.inventory.repository;

import com.dosirock.inventory.domain.InventoryItem;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

// 사용자별 냉장고 재고의 저장과 조회를 담당하는 Repository
public interface InventoryItemRepository extends JpaRepository<InventoryItem, Long> {

    // 사용자별 재고와 재료 기준 정보 함께 조회, 분류와 표시 순서로 정렬
    @EntityGraph(attributePaths = "ingredient")
    List<InventoryItem> findAllByUserIdOrderByIngredientCategoryAscIngredientDisplayOrderAsc(Long userId);

    // 사용자와 재료 ID로 재고 조회
    Optional<InventoryItem> findByUserIdAndIngredientId(Long userId, Long ingredientId);
}
