package com.dosirock.mealplan.domain;

import com.dosirock.user.domain.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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

import java.time.LocalDate;

// 사용자와 한국 날짜 및 집계 구분별 주간 제안 이용 횟수를 저장하는 엔티티
// 구분마다 한도가 달라 한도 판정은 Service가 담당
@Entity
@Table(name = "meal_plan_usage_counts")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MealPlanUsageCount {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 횟수를 사용한 사용자 계정, 생성 후 변경 불가
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;

    // 이용 횟수의 집계 날짜 (한국 기준), 생성 후 변경 불가
    @Column(name = "usage_date", nullable = false, updatable = false)
    private LocalDate usageDate;

    // 전체 제안과 기능별 다시 제안을 구분하는 집계 단위, 생성 후 변경 불가
    @Enumerated(EnumType.STRING)
    @Column(name = "scope", nullable = false, length = 32, updatable = false)
    private MealPlanUsageScope scope;

    // 최종 성공한 요청만 집계한 이용 횟수
    @Column(name = "success_count", nullable = false)
    private int successCount;

    // 생성자: 사용자와 집계 날짜 및 구분을 지정한 0회 기록 생성
    public MealPlanUsageCount(User user, LocalDate usageDate, MealPlanUsageScope scope) {
        if (user == null || usageDate == null || scope == null) {
            throw new IllegalArgumentException("이용 횟수의 사용자와 날짜 및 집계 구분은 필수입니다.");
        }
        this.user = user;
        this.usageDate = usageDate;
        this.scope = scope;
        this.successCount = 0;
    }

    // 최종 성공한 요청 한 건 반영, 한도 확인은 MealPlanUsageService 담당
    public void increase() {
        successCount++;
    }
}
