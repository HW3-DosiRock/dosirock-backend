package com.dosirock.cooking.domain;

import com.dosirock.ingredient.domain.IngredientManagementType;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

// 하루 도시락의 재료 필요량과 현재 재고를 이용한 차감량 및 부족량 계산
public final class CookingInventoryCalculator {

    // 생성자: 정적 계산 메서드만 사용하는 클래스의 객체 생성 방지
    private CookingInventoryCalculator() {
    }

    // 같은 재료의 필요량을 합산하고 처음 등장한 재료 순서로 차감량과 부족량 반환
    public static List<Deduction> calculate(
            List<Requirement> requirements,
            Map<Long, BigDecimal> inventoryQuantities,
            Set<Long> ownedBasicIngredientIds
    ) {
        Objects.requireNonNull(requirements, "하루 재료 필요량 목록은 필수입니다.");
        Objects.requireNonNull(inventoryQuantities, "수량 재고 목록은 필수입니다.");
        Objects.requireNonNull(ownedBasicIngredientIds, "보유 기본 재료 목록은 필수입니다.");

        // 잘못된 재고가 음수 차감이나 과도한 부족량으로 이어지지 않도록 입력 확인
        for (var entry : inventoryQuantities.entrySet()) {
            if (entry.getKey() == null || entry.getKey() <= 0
                    || entry.getValue() == null || entry.getValue().signum() < 0) {
                throw new IllegalArgumentException("수량 재고의 재료 ID는 양수이며 보유량은 0 이상이어야 합니다.");
            }
        }
        if (ownedBasicIngredientIds.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new IllegalArgumentException("보유 기본 재료 ID는 양수여야 합니다.");
        }

        // 국과 조리 요리, 상비 반찬의 같은 재료를 합쳐 보유량을 한 번만 적용
        Map<Long, Requirement> totals = new LinkedHashMap<>();
        for (Requirement requirement : requirements) {
            if (requirement == null) {
                throw new IllegalArgumentException("하루 재료 필요량 항목은 필수입니다.");
            }
            Requirement previous = totals.get(requirement.ingredientId());
            if (previous != null && previous.managementType() != requirement.managementType()) {
                throw new IllegalArgumentException("같은 재료 ID의 관리 방식은 일치해야 합니다.");
            }
            BigDecimal total = previous == null ? requirement.requiredQuantity()
                    : previous.requiredQuantity().add(requirement.requiredQuantity());
            totals.put(requirement.ingredientId(), new Requirement(
                    requirement.ingredientId(),
                    requirement.managementType(),
                    total
            ));
        }

        // 수량 재료는 현재 보유량까지만 차감하고 기본 재료는 보유 여부로 부족량만 판단
        List<Deduction> result = new ArrayList<>();
        for (Requirement requirement : totals.values()) {
            BigDecimal deducted;
            BigDecimal shortage;
            if (requirement.managementType() == IngredientManagementType.PRESENCE) {
                deducted = BigDecimal.ZERO;
                shortage = ownedBasicIngredientIds.contains(requirement.ingredientId())
                        ? BigDecimal.ZERO : requirement.requiredQuantity();
            } else {
                deducted = inventoryQuantities.getOrDefault(requirement.ingredientId(), BigDecimal.ZERO)
                        .min(requirement.requiredQuantity());
                shortage = requirement.requiredQuantity().subtract(deducted);
            }
            result.add(new Deduction(
                    requirement.ingredientId(),
                    requirement.managementType(),
                    requirement.requiredQuantity(),
                    deducted,
                    shortage
            ));
        }
        return List.copyOf(result);
    }

    // 하루의 국과 조리 요리 또는 상비 반찬에 필요한 재료 정보
    public record Requirement(
            Long ingredientId,
            IngredientManagementType managementType,
            BigDecimal requiredQuantity
    ) {
        // 생성자: 양수 재료 ID와 필요량 및 필수 관리 방식 확인
        public Requirement {
            if (ingredientId == null || ingredientId <= 0 || managementType == null
                    || requiredQuantity == null || requiredQuantity.signum() <= 0) {
                throw new IllegalArgumentException("재료 ID와 필요량은 양수이며 관리 방식은 필수입니다.");
            }
        }
    }

    // 재료별 하루 합산 필요량과 실제 차감량, 기본 재료 보유 여부를 반영한 부족량
    public record Deduction(
            Long ingredientId,
            IngredientManagementType managementType,
            BigDecimal requiredQuantity,
            BigDecimal deductedQuantity,
            BigDecimal shortageQuantity
    ) {
    }
}
