package com.dosirock.user.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

// 개인 식별 정보 없이 탈퇴일과 조리 완료 횟수만 보관하는 회원 탈퇴 통계 엔티티
// 탈퇴한 계정과 연결하지 않도록 사용자 참조와 이메일을 두지 않음
@Entity
@Table(name = "user_withdrawal_logs")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserWithdrawalLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 회원 탈퇴 날짜 (한국 기준), 생성 후 변경 불가
    @Column(name = "withdrawn_on", nullable = false, updatable = false)
    private LocalDate withdrawnOn;

    // 탈퇴 시점까지의 전체 조리 완료 횟수, 생성 후 변경 불가
    @Column(name = "cooking_completed_count", nullable = false, updatable = false)
    private int cookingCompletedCount;

    // 생성자: 한국 기준 탈퇴일과 조리 완료 횟수로 탈퇴 통계 생성
    // long 횟수를 INTEGER 컬럼 범위로 변환, 범위를 넘으면 Math.toIntExact가 예외 발생
    public UserWithdrawalLog(LocalDate withdrawnOn, long cookingCompletedCount) {
        if (withdrawnOn == null || cookingCompletedCount < 0) {
            throw new IllegalArgumentException("탈퇴일과 0 이상의 조리 완료 횟수는 필수입니다.");
        }
        this.withdrawnOn = withdrawnOn;
        this.cookingCompletedCount = Math.toIntExact(cookingCompletedCount);
    }
}
