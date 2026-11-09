package com.dosirock.global.util;

import java.util.Locale;

// 이메일 정규화 규칙을 한곳에서 관리하는 유틸리티
// users와 email_verifications의 CHECK 제약도 같은 형식의 이메일만 허용
public final class EmailNormalizer {

    // 객체를 만들 필요 없이 메서드만 쓰는 유틸리티라 생성자를 막아둠
    private EmailNormalizer() {
    }

    // 이메일 정규화(앞뒤 공백 제거 및 소문자 변환)
    public static String normalize(String email) {
        return email
                .trim() // 앞뒤 공백 제거
                .toLowerCase(Locale.ROOT); // 시스템 언어 설정과 무관한 소문자 변환
    }
}
