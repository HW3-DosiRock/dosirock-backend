package com.dosirock.user.repository;

import com.dosirock.user.domain.User;
import org.springframework.data.jpa.repository.JpaRepository;

// 사용자 계정 저장과 조회를 담당하는 Repository
public interface UserRepository extends JpaRepository<User, Long> {

    // 정규화된 이메일에 해당하는 사용자 계정의 존재 여부 조회
    boolean existsByEmail(String email);
}
