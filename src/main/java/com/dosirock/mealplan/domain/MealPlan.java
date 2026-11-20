package com.dosirock.mealplan.domain;

import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.user.domain.User;
import jakarta.persistence.CascadeType;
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
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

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

    // 생성에 사용한 국물 포함 조건
    @Column(name = "include_soup", nullable = false)
    private boolean includeSoup;

    // 최근 AI 제안의 입력 준비 시점에 확인한 냉장고 변경 버전
    @Column(name = "inventory_version", nullable = false)
    private long inventoryVersion;

    // 먼저 사용할 재료 목록, 공통 재료의 생명주기와 별도 관리
    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(name = "meal_plan_priority_ingredients",
            joinColumns = @JoinColumn(name = "meal_plan_id"),
            inverseJoinColumns = @JoinColumn(name = "ingredient_id"))
    @Getter(AccessLevel.NONE)
    private Set<Ingredient> priorityIngredients = new LinkedHashSet<>();

    // 먹고 싶은 재료 목록, 선택하지 않은 경우 빈 목록
    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(name = "meal_plan_preferred_ingredients",
            joinColumns = @JoinColumn(name = "meal_plan_id"),
            inverseJoinColumns = @JoinColumn(name = "ingredient_id"))
    @Getter(AccessLevel.NONE)
    private Set<Ingredient> preferredIngredients = new LinkedHashSet<>();

    // 계획에 속한 요일 구성, 계획 저장과 삭제에 함께 반영
    @OneToMany(mappedBy = "mealPlan", cascade = CascadeType.ALL, orphanRemoval = true)
    @Getter(AccessLevel.NONE)
    private List<MealPlanDay> days = new ArrayList<>();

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
    public MealPlan(
            User user,
            LocalDate weekStartDate,
            boolean includeSoup,
            long inventoryVersion,
            Set<Ingredient> priorityIngredients,
            Set<Ingredient> preferredIngredients
    ) {
        if (user == null || weekStartDate == null) {
            throw new IllegalArgumentException("주간 계획의 사용자와 대상 주 시작일은 필수입니다.");
        }
        if (weekStartDate.getDayOfWeek() != DayOfWeek.MONDAY) {
            throw new IllegalArgumentException("주간 계획의 대상 주 시작일은 월요일이어야 합니다.");
        }
        validateGenerationConditions(inventoryVersion, priorityIngredients, preferredIngredients);
        this.user = user;
        this.weekStartDate = weekStartDate;
        this.status = MealPlanStatus.DRAFT;
        this.includeSoup = includeSoup;
        this.inventoryVersion = inventoryVersion;
        this.priorityIngredients.addAll(priorityIngredients);
        this.preferredIngredients.addAll(preferredIngredients);
    }

    // 초안 확정, 이미 확정된 계획은 변경 없이 유지
    public void confirm() {
        if (status == MealPlanStatus.DRAFT) {
            status = MealPlanStatus.CONFIRMED;
        }
    }

    // 확정 전 계획의 추천 조건과 최근 제안에 사용한 재고 버전 변경
    public void updateGenerationConditions(
            boolean includeSoup,
            long inventoryVersion,
            Set<Ingredient> priorityIngredients,
            Set<Ingredient> preferredIngredients
    ) {
        ensureDraft();
        validateGenerationConditions(inventoryVersion, priorityIngredients, preferredIngredients);

        // 기존 목록을 입력으로 받은 경우에도 값이 지워지지 않도록 변경 전 복사
        Set<Ingredient> priority = new LinkedHashSet<>(priorityIngredients);
        Set<Ingredient> preferred = new LinkedHashSet<>(preferredIngredients);
        this.includeSoup = includeSoup;
        this.inventoryVersion = inventoryVersion;
        this.priorityIngredients.clear();
        this.priorityIngredients.addAll(priority);
        this.preferredIngredients.clear();
        this.preferredIngredients.addAll(preferred);
    }

    // 계획과 하위 요일의 변경에 공통 적용하는 확정 전 상태 확인
    void ensureDraft() {
        if (status != MealPlanStatus.DRAFT) {
            throw new IllegalStateException("확정된 주간 계획은 변경할 수 없습니다.");
        }
    }

    // 최초 생성과 다시 제안에 공통 적용하는 재고 버전과 추천 재료 검증
    private void validateGenerationConditions(
            long inventoryVersion,
            Set<Ingredient> priorityIngredients,
            Set<Ingredient> preferredIngredients
    ) {
        if (inventoryVersion < 0) {
            throw new IllegalArgumentException("생성에 사용한 재고 버전은 0 이상이어야 합니다.");
        }
        if (priorityIngredients == null || preferredIngredients == null
                || priorityIngredients.stream().anyMatch(Objects::isNull)
                || preferredIngredients.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("추천 조건의 재료 목록과 항목은 필수입니다.");
        }
    }

    // 계획에 속한 요일 구성 추가, 다른 계획 참조와 같은 요일 중복 거부
    public void addDay(MealPlanDay day) {
        ensureDraft();
        if (day == null || day.getMealPlan() != this) {
            throw new IllegalArgumentException("요일 구성은 해당 주간 계획에 속해야 합니다.");
        }
        if (days.stream().anyMatch(existing -> existing.getWeekday() == day.getWeekday())) {
            throw new IllegalArgumentException("같은 요일을 중복으로 추가할 수 없습니다.");
        }
        days.add(day);
    }

    // getter: 외부에서 직접 변경할 수 없는 우선 사용 재료 목록
    public Set<Ingredient> getPriorityIngredients() {
        return Collections.unmodifiableSet(priorityIngredients);
    }

    // getter: 외부에서 직접 변경할 수 없는 희망 재료 목록
    public Set<Ingredient> getPreferredIngredients() {
        return Collections.unmodifiableSet(preferredIngredients);
    }

    // getter: 외부에서 직접 변경할 수 없는 요일 구성 목록
    public List<MealPlanDay> getDays() {
        return Collections.unmodifiableList(days);
    }
}
