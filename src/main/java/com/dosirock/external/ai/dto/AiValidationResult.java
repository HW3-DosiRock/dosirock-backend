package com.dosirock.external.ai.dto;

import java.util.List;

// 검증을 통과한 AI 응답과 재시도에 사용할 오류 목록
public record AiValidationResult<T>(T response, List<String> errors) {

    // 생성자: 전달받은 오류 목록을 변경할 수 없는 목록으로 복사
    public AiValidationResult {
        errors = List.copyOf(errors);
    }

    // 응답 존재와 모든 검증 통과 여부
    public boolean isValid() {
        return response != null && errors.isEmpty();
    }
}
