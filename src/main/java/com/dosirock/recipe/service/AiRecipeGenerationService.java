package com.dosirock.recipe.service;

import com.dosirock.external.ai.service.AiGenerationService;
import com.dosirock.recipe.dto.AiRecipeRequest;
import com.dosirock.recipe.dto.AiRecipeResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

// 상세 조리법의 요청과 응답 검증을 공통 AI 생성 처리에 연결
@Service
@RequiredArgsConstructor
public class AiRecipeGenerationService {

    // 호출 최대 2회와 전체 180초 제한 및 피드백 재시도
    private final AiGenerationService generation;
    // 저장된 메뉴의 재료와 상품 범위로 요청 구성
    private final AiRecipePromptService prompt;
    // 작성 결과와 조리 단계별 재료 ID 검사
    private final AiRecipeValidationService validation;

    // 검증된 조리법 또는 정상적인 작성 불가 결과 반환
    public AiRecipeResponse generate(AiRecipeRequest input) {
        return generation.generate(
                () -> prompt.createRequest(input),
                output -> validation.validate(input, output)
        );
    }
}
