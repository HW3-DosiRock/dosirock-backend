package com.dosirock.recipe.domain;

import com.dosirock.ingredient.domain.IngredientManagementType;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

// 앞선 구성의 사용량을 반영한 메뉴별 재료 사용 가능량과 부족량 계산
public final class RecipeIngredientCalculator {

    // 생성자: 정적 계산 메서드만 사용하는 클래스의 객체 생성 방지
    private RecipeIngredientCalculator() {
    }

    // 앞선 구성에 재고를 먼저 배분한 뒤 선택 메뉴의 재료별 사용 가능량과 부족량을 입력 순서대로 반환
    public static List<Availability> calculate(
            List<Requirement> precedingRequirements,
            List<Requirement> menuRequirements,
            Map<Long, BigDecimal> inventoryQuantities,
            Set<Long> ownedBasicIngredientIds
    ) {
        Objects.requireNonNull(precedingRequirements, "앞선 구성의 재료 필요량 목록은 필수입니다.");
        Objects.requireNonNull(menuRequirements, "메뉴 재료 필요량 목록은 필수입니다.");
        Objects.requireNonNull(inventoryQuantities, "수량 재고 목록은 필수입니다.");
        Objects.requireNonNull(ownedBasicIngredientIds, "보유 기본 재료 목록은 필수입니다.");

        // 재고의 재료 ID와 보유량 누락, 양수가 아닌 ID와 음수 보유량 확인
        for (var entry : inventoryQuantities.entrySet()) {
            if (entry.getKey() == null || entry.getKey() <= 0
                    || entry.getValue() == null || entry.getValue().signum() < 0) {
                throw new IllegalArgumentException("수량 재고의 재료 ID는 양수이며 보유량은 0 이상이어야 합니다.");
            }
        }
        if (ownedBasicIngredientIds.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new IllegalArgumentException("보유 기본 재료 ID는 양수여야 합니다.");
        }

        // 실제 재고를 변경하지 않고 앞선 국과 조리 요리 및 상비 반찬의 사용량 반영
        Map<Long, BigDecimal> remaining = new HashMap<>(inventoryQuantities);
        for (Requirement requirement : precedingRequirements) {
            if (requirement == null) {
                throw new IllegalArgumentException("앞선 구성의 재료 필요량 항목은 필수입니다.");
            }
            if (requirement.managementType() == IngredientManagementType.QUANTITY) {
                BigDecimal owned = remaining.getOrDefault(requirement.ingredientId(), BigDecimal.ZERO);
                // 앞선 필요량이 재고를 초과해도 남은 양은 0 이상으로 유지
                remaining.put(
                        requirement.ingredientId(),
                        owned.subtract(requirement.requiredQuantity()).max(BigDecimal.ZERO)
                );
            }
        }

        // 기본 재료는 반복 사용해도 보유 상태를 유지하고 수량 재료만 남은 재고로 계산
        List<Availability> result = new ArrayList<>();
        Set<Long> ingredientIds = new HashSet<>();
        for (Requirement requirement : menuRequirements) {
            if (requirement == null) {
                throw new IllegalArgumentException("메뉴 재료 필요량 항목은 필수입니다.");
            }
            if (!ingredientIds.add(requirement.ingredientId())) {
                throw new IllegalArgumentException("메뉴 재료 ID는 중복될 수 없습니다.");
            }
            BigDecimal available;
            if (requirement.managementType() == IngredientManagementType.PRESENCE) {
                available = ownedBasicIngredientIds.contains(requirement.ingredientId())
                        ? requirement.requiredQuantity() : BigDecimal.ZERO;
            } else {
                available = remaining.getOrDefault(requirement.ingredientId(), BigDecimal.ZERO)
                        .min(requirement.requiredQuantity());
            }
            result.add(new Availability(
                    requirement.ingredientId(),
                    requirement.requiredQuantity(),
                    available,
                    requirement.requiredQuantity().subtract(available)
            ));
        }
        return List.copyOf(result);
    }

    // 앞선 구성 또는 선택 메뉴의 재료별 관리 방식과 필요량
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

    // 메뉴 필요량과 해당 메뉴에 배분할 수 있는 양 및 부족량, 실제 냉장고 보유량과 구분
    public record Availability(
            Long ingredientId,
            BigDecimal requiredQuantity,
            BigDecimal availableQuantity,
            BigDecimal shortageQuantity
    ) {
    }
}
