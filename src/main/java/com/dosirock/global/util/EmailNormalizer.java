package com.dosirock.global.util;

import java.util.Locale;

// 이메일 정규화 규칙을 한곳에서 관리하는 유틸리티
// users와 email_verifications의 CHECK 제약도 같은 형식의 이메일만 허용
public final class EmailNormalizer {

    // 생성자: 정적 메서드만 사용하는 유틸리티의 객체 생성 방지
    private EmailNormalizer() {
    }

    // 이메일 정규화(앞뒤 공백 제거 및 소문자 변환)
    public static String normalize(String email) {
        return email
                .trim() // 앞뒤 공백 제거
                .toLowerCase(Locale.ROOT); // 시스템 언어 설정과 무관한 소문자 변환
    }
}
