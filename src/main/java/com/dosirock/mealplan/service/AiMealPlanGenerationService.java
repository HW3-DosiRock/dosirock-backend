package com.dosirock.mealplan.service;

import com.dosirock.external.ai.service.AiGenerationService;
import com.dosirock.mealplan.dto.AiMealPlanDayRequest;
import com.dosirock.mealplan.dto.AiMealPlanRequest;
import com.dosirock.mealplan.dto.AiMealPlanResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

// 주간 계획 최초 생성과 다시 제안의 AI 요청 및 응답 검증 연결
@Service
@RequiredArgsConstructor
public class AiMealPlanGenerationService {

    // AI 호출과 재시도 및 전체 제한시간 처리
    private final AiGenerationService generation;
    // 생성 범위별 프롬프트와 입력 구성
    private final AiMealPlanPromptService prompt;
    // 응답 변환과 주간 계획 규칙 검사
    private final AiMealPlanValidationService validation;

    // 추천 조건을 반영한 주간 계획 최초 생성
    public AiMealPlanResponse generate(AiMealPlanRequest input) {
        return generation.generate(
                () -> prompt.createRequest(input),
                output -> validation.validate(input, output)
        );
    }

    // 기존 계획과 변경한 추천 조건을 반영한 주간 계획 다시 제안 결과 반환
    public AiMealPlanResponse regenerate(AiMealPlanRequest input, AiMealPlanResponse previousPlan) {
        return generation.generate(
                () -> prompt.createRegenerationRequest(input, previousPlan),
                output -> validation.validate(input, output)
        );
    }

    // 선택한 요일만 생성한 뒤 유지할 요일과 합쳐 검증한 주간 계획 반환
    public AiMealPlanResponse generateDay(AiMealPlanDayRequest input) {
        return generation.generate(
                () -> prompt.createDayRequest(input),
                output -> validation.validateDay(input, output)
        );
    }
}
