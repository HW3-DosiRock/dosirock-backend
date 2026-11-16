package com.dosirock.ingredient.service;

import com.dosirock.ingredient.dto.IngredientResponse;
import com.dosirock.ingredient.repository.IngredientRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

// 서비스 공통 재료 기준 정보의 목록 조회
@Service
@RequiredArgsConstructor
public class IngredientService {

    private final IngredientRepository ingredientRepository;

    // 카테고리 코드와 카테고리별 표시 순서로 조회한 전체 목록의 응답 변환
    @Transactional(readOnly = true)
    public List<IngredientResponse> getIngredients() {
        return ingredientRepository.findAllByOrderByCategoryAscDisplayOrderAsc().stream()
                .map(IngredientResponse::from)
                .toList();
    }
}
