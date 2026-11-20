package com.dosirock.external.ai.dto;

// 생성된 JSON 원문과 제공자가 반환한 모델 및 토큰 사용량
public record OpenAiResponse(
        String outputJson,    // 응답 스키마를 따르는 출력 JSON 원문, 서비스 규칙 검증은 AiMealPlanValidationService 담당
        String model,         // 요청한 모델이 아니라 제공자가 실제 사용한 모델 이름
        TokenUsage usage      // 제공자가 보고한 토큰 사용량, 미제공 시 null
) {

    // 제공된 사용량, 전체 또는 세부 항목 미제공 시 해당 값은 null
    public record TokenUsage(
            Long inputTokens,          // 입력 토큰 수
            Long cachedInputTokens,    // 입력 중 캐시에서 읽은 토큰 수, 단가가 다름
            Long outputTokens,         // 출력 토큰 수
            Long totalTokens           // 제공자가 합산한 전체 토큰 수
    ) {
    }
}
