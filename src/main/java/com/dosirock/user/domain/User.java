package com.dosirock.user.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.Instant;

// OffsetDateTime: 날짜와 시간에 UTC 기준 시차를 함께 표현
// Instant: 전 세계에서 동일한 하나의 UTC 시점을 표현
// TIMESTAMPTZ는 동일한 시점을 저장하므로 Instant 사용
// 화면 표시 시 사용자 시간대로 변환

// 사용자 계정 정보와 개인 설정을 저장하는 User 엔티티
@Entity
@Table(name = "users")
@Getter
// 필드 임의 변경 방지를 위한 전체 Setter 미사용, 상태 변경은 기능별 메서드로 제한

// 매개변수가 없는 생성자를 protected 접근 범위로 자동 생성
@NoArgsConstructor(access = AccessLevel.PROTECTED)

// User가 저장되거나 변경되는 시점을 AuditingEntityListener가 감지하도록 연결
@EntityListeners(AuditingEntityListener.class)
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 로그인과 이메일 인증에 사용하는 정규화된 이메일
    @Column(name = "email", nullable = false, length = 255)
    private String email;

    // BCrypt 비밀번호 해시
    @Column(name = "password_hash", nullable = false, length = 255)
    private String passwordHash;

    // 서비스 표시용 닉네임
    @Column(name = "nickname", nullable = false, length = 10)
    private String nickname;

    // 예상 절약액 계산에 사용할 외식 기준 금액, 기본 12,000원
    @Column(name = "dining_out_cost", nullable = false)
    private int diningOutCost = 12_000;

    // 회원가입 이메일 인증 완료 시각
    @Column(name = "email_verified_at", nullable = false)
    private Instant emailVerifiedAt;

    // 계획 생성 이후 냉장고 변경 여부를 판단하는 재고 변경 버전
    // JPA의 @Version과 별개로 실제 재고 변경 시 Service에서 증가
    @Column(name = "inventory_version", nullable = false)
    private long inventoryVersion = 0L;

    // 계정 생성 시각 (Entity 최초 저장 시 자동으로 기록)
    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    // 계정 마지막 수정 시각 (Entity 변경 시 자동으로 갱신)
    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    // 생성자: 이메일 인증과 가입을 완료한 사용자의 계정 생성
    // Service가 가공하고 검증한 값을 생성자에 전달해야 함
    public User(String email, String passwordHash, String nickname, Instant emailVerifiedAt) {
        this.email = email;
        this.passwordHash = passwordHash;
        this.nickname = nickname;
        this.emailVerifiedAt = emailVerifiedAt;
    }

    // 앞뒤 공백 제거와 형식 검증을 마친 닉네임 반영
    public void changeNickname(String nickname) {
        this.nickname = nickname;
    }

    // 허용 금액 범위 검증을 마친 외식 기준 금액 반영
    public void changeDiningOutCost(int diningOutCost) {
        this.diningOutCost = diningOutCost;
    }

    // 새 비밀번호의 BCrypt 해시 반영
    public void changePasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    // 실제 재고 변경 시 사용자별 재고 변경 버전 증가
    public void increaseInventoryVersion() {
        this.inventoryVersion++;
    }
}
