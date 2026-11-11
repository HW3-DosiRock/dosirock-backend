package com.dosirock.global.security;

import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

// 이메일로 로그인 사용자를 조회하는 UserDetailsService 구현, 비밀번호 비교는 Provider에서 수행
@Service
@RequiredArgsConstructor
public class CustomUserDetailsService implements UserDetailsService {

    // 로그인 이메일에 해당하는 사용자 계정 조회
    private final UserRepository userRepository;

    // DaoAuthenticationProvider에서 호출하는 이메일 기준 사용자 조회
    @Override
    public CustomUserDetails loadUserByUsername(String email) {
        User user = userRepository.findByEmail(email)
                // 미가입 예외는 Provider의 기본 처리에서 BadCredentialsException으로 변환
                .orElseThrow(() -> new UsernameNotFoundException("이메일 또는 비밀번호가 올바르지 않습니다."));

        return new CustomUserDetails(user);
    }
}
