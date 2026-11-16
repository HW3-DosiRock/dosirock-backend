package com.dosirock.ingredient.repository;

import com.dosirock.ingredient.domain.Ingredient;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

// 서비스 공통 재료 기준 정보의 저장과 조회를 담당하는 Repository
public interface IngredientRepository extends JpaRepository<Ingredient, Long> {

    // 재료 ID 오름차순의 전체 목록 조회
    List<Ingredient> findAllByOrderByIdAsc();
}
