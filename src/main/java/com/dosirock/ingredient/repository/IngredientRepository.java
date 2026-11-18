package com.dosirock.ingredient.repository;

import com.dosirock.ingredient.domain.Ingredient;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

// 서비스 공통 재료 기준 정보의 저장과 조회를 담당하는 Repository
public interface IngredientRepository extends JpaRepository<Ingredient, Long> {

    // 카테고리 코드와 카테고리 안의 표시 순서 오름차순 조회
    // 카테고리는 문자열순 정렬이며 화면의 분류 섹션 순서는 앱에서 관리
    List<Ingredient> findAllByOrderByCategoryAscDisplayOrderAsc();
}
