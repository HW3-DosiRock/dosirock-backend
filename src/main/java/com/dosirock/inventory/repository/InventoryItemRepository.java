package com.dosirock.inventory.repository;

import com.dosirock.inventory.domain.InventoryItem;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

// 사용자별 냉장고 재고의 저장과 조회를 담당하는 Repository
public interface InventoryItemRepository extends JpaRepository<InventoryItem, Long> {

    // 기본 재료 보유 또는 양수 수량 재고의 존재 여부, 소진된 수량 0은 제외
    @Query("""
            SELECT COUNT(item) > 0 FROM InventoryItem item
            WHERE item.user.id = :userId
              AND (item.ingredient.managementType = com.dosirock.ingredient.domain.IngredientManagementType.PRESENCE
                   OR item.quantity > 0)
            """)
    boolean existsAvailableByUserId(@Param("userId") Long userId);

    // 사용자별 재고와 재료 기준 정보 함께 조회, 분류와 표시 순서로 정렬
    @EntityGraph(attributePaths = "ingredient")
    List<InventoryItem> findAllByUserIdOrderByIngredientCategoryAscIngredientDisplayOrderAsc(Long userId);

    // 남은 양이 있는 재고와 재료 정보 조회, 소비기한과 재료 분류 및 표시 순서로 정렬
    @Query("""
            SELECT item FROM InventoryItem item
            JOIN FETCH item.ingredient ingredient
            WHERE item.user.id = :userId
              AND item.quantity > 0
              AND item.expirationDate <= :lastDate
            ORDER BY item.expirationDate ASC, ingredient.category ASC, ingredient.displayOrder ASC
            """)
    List<InventoryItem> findPriorityItems(
            @Param("userId") Long userId,
            @Param("lastDate") LocalDate lastDate
    );

    // 사용자와 재료 ID로 재고 조회
    Optional<InventoryItem> findByUserIdAndIngredientId(Long userId, Long ingredientId);

    // 요청한 재료의 사용자별 재고와 재료 기준 정보 함께 조회
    @EntityGraph(attributePaths = "ingredient")
    List<InventoryItem> findAllByUserIdAndIngredientIdIn(Long userId, Collection<Long> ingredientIds);
}
