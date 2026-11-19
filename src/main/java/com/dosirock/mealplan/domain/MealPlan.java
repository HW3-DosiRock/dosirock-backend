package com.dosirock.mealplan.domain;

import com.dosirock.user.domain.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;

// 사용자와 대상 주별 주간 도시락 계획을 저장하는 엔티티
@Entity
@Table(name = "meal_plans")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)

// 계획이 저장되거나 변경되는 시점을 AuditingEntityListener가 감지하도록 연결
@EntityListeners(AuditingEntityListener.class)
public class MealPlan {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 계획을 보유한 사용자, 생성 후 변경 불가
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;

    // 계획 대상 주의 시작일인 월요일, 생성 후 변경 불가
    @Column(name = "week_start_date", nullable = false, updatable = false)
    private LocalDate weekStartDate;

    // 계획의 저장 상태 (DRAFT, CONFIRMED)
    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 16, nullable = false)
    private MealPlanStatus status;

    // 계획 생성 시각 (Entity 최초 저장 시 자동으로 기록)
    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    // 계획 마지막 수정 시각 (Entity 변경 시 자동으로 갱신)
    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    // 생성자: 대상 주의 초안 계획 생성
    // 저장 상태는 인자로 받지 않고 항상 DRAFT로 시작
    public MealPlan(User user, LocalDate weekStartDate) {
        if (user == null || weekStartDate == null) {
            throw new IllegalArgumentException("주간 계획의 사용자와 대상 주 시작일은 필수입니다.");
        }
        if (weekStartDate.getDayOfWeek() != DayOfWeek.MONDAY) {
            throw new IllegalArgumentException("주간 계획의 대상 주 시작일은 월요일이어야 합니다.");
        }
        this.user = user;
        this.weekStartDate = weekStartDate;
        this.status = MealPlanStatus.DRAFT;
    }
}
