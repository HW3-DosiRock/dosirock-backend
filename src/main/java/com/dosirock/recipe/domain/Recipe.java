package com.dosirock.recipe.domain;

import com.dosirock.mealplan.domain.MealPlanMenu;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

// 주간 계획의 메뉴별 상세 레시피와 조리 단계를 보관하는 엔티티
@Entity
@Table(name = "recipes")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Recipe {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 조리법의 재료와 기준 수량을 보유한 메뉴, 메뉴당 레시피 한 건
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "meal_plan_menu_id", nullable = false, unique = true, updatable = false)
    private MealPlanMenu menu;

    // 레시피와 함께 저장하고 삭제하는 조리 단계, 단계 번호순 조회
    @OneToMany(mappedBy = "recipe", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("stepNumber ASC")
    @Getter(AccessLevel.NONE)
    private List<RecipeStep> steps = new ArrayList<>();

    // 생성자: 조리 단계가 속할 메뉴 지정
    public Recipe(MealPlanMenu menu) {
        if (menu == null) {
            throw new IllegalArgumentException("레시피의 메뉴는 필수입니다.");
        }
        this.menu = menu;
    }

    // 추가 순서대로 1부터 번호를 부여한 조리 단계 보관
    public void addStep(String instruction, Set<Long> ingredientIds) {
        steps.add(new RecipeStep(this, steps.size() + 1, instruction, ingredientIds));
    }

    // getter: 외부에서 직접 변경할 수 없는 조리 단계 목록
    public List<RecipeStep> getSteps() {
        return Collections.unmodifiableList(steps);
    }
}
