package com.dosirock.recipe.domain;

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

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

// 레시피의 조리 단계 번호와 설명 및 사용 재료 ID를 보관하는 엔티티
@Entity
@Table(name = "recipe_steps")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RecipeStep {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 조리 단계가 속한 레시피
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "recipe_id", nullable = false, updatable = false)
    private Recipe recipe;

    // 1부터 시작하는 조리 순서
    @Column(name = "step_number", nullable = false)
    private int stepNumber;

    // 단계별 조리 설명
    @Column(name = "instruction", nullable = false, columnDefinition = "text")
    private String instruction;

    // 해당 단계의 사용 재료 ID, 재료를 다루지 않는 대기 단계는 빈 목록
    @ElementCollection
    @CollectionTable(
            name = "recipe_step_ingredients",
            joinColumns = @JoinColumn(name = "recipe_step_id")
    )
    @Column(name = "ingredient_id", nullable = false)
    @Getter(AccessLevel.NONE)
    private Set<Long> ingredientIds = new LinkedHashSet<>();

    // 생성자: 양수 단계 번호와 설명 및 사용 재료 ID의 복사본 보관
    public RecipeStep(
            Recipe recipe,
            int stepNumber,
            String instruction,
            Set<Long> ingredientIds
    ) {
        if (recipe == null || instruction == null || instruction.isBlank() || ingredientIds == null) {
            throw new IllegalArgumentException("레시피와 조리 설명, 사용 재료 목록은 필수입니다.");
        }
        if (stepNumber <= 0) {
            throw new IllegalArgumentException("조리 단계 번호는 1 이상이어야 합니다.");
        }
        for (Long ingredientId : ingredientIds) {
            if (ingredientId == null || ingredientId <= 0) {
                throw new IllegalArgumentException("사용 재료 ID는 양수여야 합니다.");
            }
        }
        this.recipe = recipe;
        this.stepNumber = stepNumber;
        this.instruction = instruction;
        this.ingredientIds.addAll(ingredientIds);
    }

    // getter: 외부에서 직접 변경할 수 없는 사용 재료 ID 목록
    public Set<Long> getIngredientIds() {
        return Collections.unmodifiableSet(ingredientIds);
    }
}
