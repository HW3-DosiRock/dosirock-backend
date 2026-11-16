package com.dosirock.user.dto;

import com.dosirock.user.domain.User;
import io.swagger.v3.oas.annotations.media.Schema;

// 마이페이지의 내 정보 조회 응답
public record UserResponse(
        @Schema(description = "가입 이메일, 변경 불가", example = "user@example.com")
        String email,

        @Schema(description = "서비스 표시용 닉네임", example = "돌멩이1")
        String nickname,

        @Schema(description = "외식 기준 금액 (원)", example = "12000")
        int diningOutCost
) {

    // User 엔티티를 비밀번호 해시가 포함되지 않은 내 정보 조회 응답으로 변환
    public static UserResponse from(User user) {
        return new UserResponse(user.getEmail(), user.getNickname(), user.getDiningOutCost());
    }
}
