package com.dosirock.user.repository;

import com.dosirock.user.domain.UserWithdrawalLog;
import org.springframework.data.jpa.repository.JpaRepository;

// 회원 탈퇴 통계 저장을 담당하는 Repository
public interface UserWithdrawalLogRepository extends JpaRepository<UserWithdrawalLog, Long> {
}
