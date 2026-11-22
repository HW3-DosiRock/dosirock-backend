package com.dosirock.recipe.repository;

import com.dosirock.recipe.domain.RecipeStep;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

// 레시피의 조리 단계별 사용 재료 ID 일괄 조회
public interface RecipeStepRepository extends JpaRepository<RecipeStep, Long> {

    // 대기 단계도 포함하도록 재료가 없는 단계를 유지하며 번호순으로 조회
    @Query("""
            SELECT step FROM RecipeStep step
            LEFT JOIN FETCH step.ingredientIds
            WHERE step.recipe.id = :recipeId
            ORDER BY step.stepNumber
            """)
    List<RecipeStep> findAllWithIngredientsByRecipeId(@Param("recipeId") Long recipeId);
}
