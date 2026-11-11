package com.dosirock.global.security;

import com.dosirock.user.domain.User;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.List;

// 로그인 인증에 필요한 사용자 정보를 Spring Security의 UserDetails 규격으로 제공
public class CustomUserDetails implements UserDetails {

    // 사용자 ID, 로그인 이메일과 BCrypt 비밀번호 해시 조회용 계정
    private final User user;

    // 생성자: 로그인 인증에 사용할 사용자 계정 연결
    public CustomUserDetails(User user) {
        this.user = user;
    }

    // getter: 로그인 세션과 JWT의 sub에 사용할 사용자 ID 조회
    public Long getUserId() {
        return user.getId();
    }

    // getter: 로그인 식별자로 사용하는 이메일 조회
    @Override
    public String getUsername() {
        return user.getEmail();
    }

    // getter: DaoAuthenticationProvider에서 비밀번호를 비교할 BCrypt 해시 조회
    @Override
    public String getPassword() {
        return user.getPasswordHash();
    }

    // getter: 관리자 등 별도 사용자 역할을 구분하지 않아 빈 권한 목록 반환
    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of();
    }
}
