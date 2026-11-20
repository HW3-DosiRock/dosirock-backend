package com.dosirock.external.ai.dto;

import tools.jackson.databind.JsonNode;

// Responses API에 전달할 지침과 입력 및 구조화된 응답 형식
public record OpenAiRequest(
        String instructions,    // 모델이 지킬 역할과 규칙, 호출마다 함께 전달
        String input,           // 이번 요청의 데이터 JSON 원문
        String schemaName,      // 응답 형식 이름, text.format.name에 사용
        JsonNode schema         // 응답 구조를 제한할 JSON Schema 객체
) {
}
