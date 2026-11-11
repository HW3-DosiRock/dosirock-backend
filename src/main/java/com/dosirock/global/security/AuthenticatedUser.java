package com.dosirock.global.security;

import java.util.UUID;

// JWT와 현재 세션 검증을 마친 요청의 사용자 정보
public record AuthenticatedUser(
        // userId: 인증된 사용자 계정 ID
        Long userId,

        // sessionId: 요청의 Access 토큰에 포함된 현재 로그인 세션 식별자
        UUID sessionId
) {
}
