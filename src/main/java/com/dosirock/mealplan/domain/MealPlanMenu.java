package com.dosirock.mealplan.domain;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

// 요일별 조리 메뉴의 식별 정보와 예상 조리 시간 및 재료 사용량을 저장하는 엔티티
@Entity
@Table(name = "meal_plan_menus")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MealPlanMenu {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 메뉴가 속한 요일 구성
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "meal_plan_day_id", nullable = false, updatable = false)
    private MealPlanDay day;

    // AI 검증을 통과한 메뉴명, 임의의 길이 제한 없이 보관
    @Column(name = "name", nullable = false, columnDefinition = "text")
    private String name;

    // 메뉴별 예상 조리 시간, 분 단위
    @Column(name = "estimated_minutes", nullable = false)
    private int estimatedMinutes;

    // 국 또는 찌개 여부
    @Column(name = "soup", nullable = false)
    private boolean soup;

    // 같은 날의 메뉴 표시 순서, 0부터 시작
    @Column(name = "display_order", nullable = false)
    private int displayOrder;

    // 기본 재료를 포함한 실제 조리 사용량
    @ElementCollection
    @CollectionTable(name = "meal_plan_menu_ingredients", joinColumns = @JoinColumn(name = "meal_plan_menu_id"))
    @Getter(AccessLevel.NONE)
    private List<MealPlanIngredient> ingredients = new ArrayList<>();

    // 생성자: 필수 정보와 중복 없는 재료 사용량으로 조리 메뉴 생성
    public MealPlanMenu(
            MealPlanDay day,
            String name,
            int estimatedMinutes,
            boolean soup,
            int displayOrder,
            List<MealPlanIngredient> ingredients
    ) {
        if (day == null || name == null || name.isBlank() || ingredients == null || ingredients.isEmpty()) {
            throw new IllegalArgumentException("메뉴의 요일과 이름, 사용 재료는 필수입니다.");
        }
        if (estimatedMinutes <= 0 || displayOrder < 0) {
            throw new IllegalArgumentException("조리 시간은 양수, 표시 순서는 0 이상이어야 합니다.");
        }
        Set<Object> ingredientKeys = new HashSet<>();
        for (MealPlanIngredient amount : ingredients) {
            if (amount == null) {
                throw new IllegalArgumentException("메뉴의 재료 항목은 필수입니다.");
            }
            // 재료 ID가 같은 서로 다른 객체도 하나의 재료로 판정
            var ingredient = amount.getIngredient();
            Object key = ingredient.getId() == null ? ingredient : ingredient.getId();
            if (!ingredientKeys.add(key)) {
                throw new IllegalArgumentException("메뉴의 사용 재료는 중복될 수 없습니다.");
            }
        }
        this.day = day;
        this.name = name;
        this.estimatedMinutes = estimatedMinutes;
        this.soup = soup;
        this.displayOrder = displayOrder;
        this.ingredients.addAll(ingredients);
    }

    // getter: 외부에서 직접 변경할 수 없는 재료 사용량 목록
    public List<MealPlanIngredient> getIngredients() {
        return Collections.unmodifiableList(ingredients);
    }
}
