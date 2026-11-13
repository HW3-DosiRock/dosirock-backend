package com.dosirock.user.repository;

import com.dosirock.user.domain.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

// 사용자 계정 저장과 조회를 담당하는 Repository
public interface UserRepository extends JpaRepository<User, Long> {

    // 정규화된 이메일에 해당하는 사용자 계정의 존재 여부 조회
    boolean existsByEmail(String email);

    // 로그인 비밀번호 검증에 사용할 정규화된 이메일 기준 계정 조회
    Optional<User> findByEmail(String email);

    // 같은 사용자의 계정 정보와 세션 변경을 한 번에 하나씩 처리할 사용자 행 락 획득
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM User u WHERE u.id = :userId")
    Optional<User> findByIdForUpdate(@Param("userId") Long userId);

    // 비밀번호 재설정에 사용할 계정 조회와 사용자 행 쓰기 락 획득
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM User u WHERE u.email = :email")
    Optional<User> findByEmailForUpdate(@Param("email") String email);
}
