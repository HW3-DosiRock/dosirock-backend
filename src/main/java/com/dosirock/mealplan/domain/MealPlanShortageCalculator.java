package com.dosirock.mealplan.domain;

import com.dosirock.ingredient.domain.IngredientCategory;
import com.dosirock.ingredient.domain.IngredientManagementType;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

// 주간 재료 필요량과 현재 보유 상태를 이용한 재료별 부족량 계산
public final class MealPlanShortageCalculator {

    // 생성자: 정적 계산 메서드만 사용하는 클래스의 객체 생성 방지
    private MealPlanShortageCalculator() {
    }

    // 재료별 필요량 합산 후 부족한 재료만 기존 재료 목록 순서로 반환
    public static List<Shortage> calculate(
            List<Requirement> requirements,
            Map<Long, BigDecimal> ownedQuantities,
            Set<Long> presentIngredientIds
    ) {
        Objects.requireNonNull(requirements, "재료 필요량 목록은 필수입니다.");
        Objects.requireNonNull(ownedQuantities, "수량 재고 목록은 필수입니다.");
        Objects.requireNonNull(presentIngredientIds, "보유 기본 재료 목록은 필수입니다.");

        // 잘못된 재고가 부족량을 늘리거나 계산 중 누락되지 않도록 입력 확인
        for (var entry : ownedQuantities.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null || entry.getValue().signum() < 0) {
                throw new IllegalArgumentException("수량 재고의 재료 ID와 보유량은 필수이며 보유량은 0 이상이어야 합니다.");
            }
        }
        if (presentIngredientIds.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("보유 기본 재료 ID는 필수입니다.");
        }

        // 같은 재료를 사용하는 메뉴를 모아 보유량을 재료당 한 번만 차감
        Map<Long, List<Requirement>> grouped = new HashMap<>();
        for (Requirement requirement : requirements) {
            if (requirement == null) {
                throw new IllegalArgumentException("재료 필요량 항목은 필수입니다.");
            }
            grouped.computeIfAbsent(requirement.ingredientId(), ignored -> new ArrayList<>()).add(requirement);
        }
        List<List<Requirement>> ordered = new ArrayList<>(grouped.values());
        // 기존 재료 API와 동일하게 분류 코드의 알파벳순, 같은 분류에서는 재료 표시 순서로 정렬
        ordered.sort(Comparator.comparing((List<Requirement> group) -> group.get(0).category().name())
                .thenComparingInt(group -> group.get(0).displayOrder()));

        // 재료별 주간 필요량과 사용 메뉴 이름을 모아 부족량 계산
        List<Shortage> shortages = new ArrayList<>();
        for (List<Requirement> group : ordered) {
            // 같은 재료 ID로 모은 항목의 공통 재료 정보
            Requirement ingredient = group.get(0);
            BigDecimal total = BigDecimal.ZERO;
            Set<String> menuNames = new LinkedHashSet<>();
            // 모든 메뉴의 필요량 합산, 메뉴 이름은 처음 등장한 순서로 중복 제거
            for (Requirement requirement : group) {
                total = total.add(requirement.requiredQuantity());
                menuNames.add(requirement.menuName());
            }

            // 기본 재료는 보유 여부만 적용하고, 수량 재료는 주간 총 필요량에서 보유량 차감
            BigDecimal shortage;
            if (ingredient.managementType() == IngredientManagementType.PRESENCE) {
                shortage = presentIngredientIds.contains(ingredient.ingredientId()) ? BigDecimal.ZERO : total;
            } else {
                shortage = total.subtract(ownedQuantities.getOrDefault(ingredient.ingredientId(), BigDecimal.ZERO));
            }
            if (shortage.signum() > 0) {
                shortages.add(new Shortage(ingredient.ingredientId(), shortage, List.copyOf(menuNames)));
            }
        }
        return List.copyOf(shortages);
    }

    // 메뉴나 상비 반찬 한 항목에 필요한 재료와 목록 정렬 기준
    public record Requirement(
            Long ingredientId,
            IngredientCategory category,
            short displayOrder,
            IngredientManagementType managementType,
            BigDecimal requiredQuantity,
            // menuName: 조리 메뉴 이름, 상비 반찬은 재료 이름으로 전달
            String menuName
    ) {
        // 생성자: 필수 재료 정보와 양수 필요량 및 표시할 이름 확인
        public Requirement {
            if (ingredientId == null || category == null || managementType == null
                    || requiredQuantity == null || requiredQuantity.signum() <= 0
                    || menuName == null || menuName.isBlank()) {
                throw new IllegalArgumentException("재료 정보와 메뉴 이름은 필수이며 필요량은 양수여야 합니다.");
            }
        }
    }

    // 부족한 재료의 수량과 해당 재료를 사용하는 메뉴 이름 목록
    public record Shortage(Long ingredientId, BigDecimal shortageQuantity, List<String> menuNames) {

        // 생성자: 전달받은 메뉴 이름을 변경할 수 없는 목록으로 복사
        public Shortage {
            menuNames = List.copyOf(menuNames);
        }
    }
}
