package com.dosirock.recipe.repository;

import com.dosirock.recipe.domain.Recipe;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

// 메뉴별 상세 레시피와 조리 단계 조회 및 저장
public interface RecipeRepository extends JpaRepository<Recipe, Long> {

    // 단계별 재료 목록은 별도 조회하고 레시피와 조리 단계를 번호순으로 조회
    @Query("""
            SELECT recipe FROM Recipe recipe
            LEFT JOIN FETCH recipe.steps step
            WHERE recipe.menu.id = :menuId
            ORDER BY step.stepNumber
            """)
    Optional<Recipe> findWithStepsByMenuId(@Param("menuId") Long menuId);
}
