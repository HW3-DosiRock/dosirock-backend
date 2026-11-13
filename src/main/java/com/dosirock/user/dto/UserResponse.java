package com.dosirock.user.dto;

import com.dosirock.user.domain.User;

// 마이페이지에 표시할 사용자 계정 정보와 외식 기준 금액
public record UserResponse(String email, String nickname, int diningOutCost) {

    // 비밀번호 해시를 제외한 내 정보 응답 생성
    public static UserResponse from(User user) {
        return new UserResponse(user.getEmail(), user.getNickname(), user.getDiningOutCost());
    }
}
