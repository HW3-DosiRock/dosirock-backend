package com.dosirock.global.health;

import io.swagger.v3.oas.annotations.media.Schema;

// 헬스 체크 성공 응답의 data에 포함할 상태 정보
public record HealthResponse(
        @Schema(description = "애플리케이션 응답 상태", example = "UP")
        String status
) {
}
