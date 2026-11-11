package com.dosirock.auth.dto;

// 로그인과 토큰 재발급의 성공 결과로 전달할 토큰 원문
public record TokenResponse(
        // accessToken: 보호 API(로그인한 사용자만 호출할 수 있는 API)의 Bearer 인증에 사용할 JWT
        String accessToken,

        // refreshToken: 토큰 재발급 요청에 사용할 무작위 문자열, DB에는 해시만 저장
        String refreshToken
) {
}
