package com.dosirock.mealplan.domain;

import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

// 주간 계획에 속한 하루의 구성 유형과 메뉴 및 상비 반찬을 저장하는 엔티티
@Entity
@Table(name = "meal_plan_days")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MealPlanDay {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 요일 구성이 속한 주간 계획
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "meal_plan_id", nullable = false, updatable = false)
    private MealPlan mealPlan;

    // 대상 주의 월요일부터 금요일 중 하루
    @Enumerated(EnumType.STRING)
    @Column(name = "weekday", nullable = false, length = 9, updatable = false)
    private DayOfWeek weekday;

    // 한그릇형, 반찬형, 국물 포함형의 구성 구분
    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 16)
    private MealPlanDayType type;

    // 요일 구성에 속한 조리 메뉴, 저장과 삭제에 함께 반영
    @OneToMany(mappedBy = "day", cascade = CascadeType.ALL, orphanRemoval = true)
    @Getter(AccessLevel.NONE)
    private List<MealPlanMenu> menus = new ArrayList<>();

    // 메뉴 식별자 없이 재료와 필요량만 보관하는 상비 반찬
    @ElementCollection
    @CollectionTable(name = "meal_plan_ready_sides", joinColumns = @JoinColumn(name = "meal_plan_day_id"))
    @Getter(AccessLevel.NONE)
    private List<MealPlanIngredient> readySides = new ArrayList<>();

    // 생성자: 월~금의 하루 구성과 중복 없는 상비 반찬 보관
    public MealPlanDay(
            MealPlan mealPlan,
            DayOfWeek weekday,
            MealPlanDayType type,
            List<MealPlanIngredient> readySides
    ) {
        if (mealPlan == null || weekday == null || type == null || readySides == null) {
            throw new IllegalArgumentException("계획과 요일, 구성 유형 및 상비 반찬 목록은 필수입니다.");
        }
        if (weekday == DayOfWeek.SATURDAY || weekday == DayOfWeek.SUNDAY) {
            throw new IllegalArgumentException("계획의 요일은 월요일부터 금요일까지 허용합니다.");
        }
        validateContents(type, readySides);
        this.mealPlan = mealPlan;
        this.weekday = weekday;
        this.type = type;
        this.readySides.addAll(readySides);
    }

    // 요일의 구성 유형과 상비 반찬 교체, 기존 조리 메뉴 제거
    // 메뉴 표시 순번이 중복되지 않도록 새 메뉴 추가 전 기존 메뉴 삭제 반영 필요
    public void replaceContents(MealPlanDayType type, List<MealPlanIngredient> readySides) {
        mealPlan.ensureDraft();
        validateContents(type, readySides);

        // 기존 상비 반찬 목록을 다시 전달해도 보존되도록 변경 전 복사
        List<MealPlanIngredient> replacement = new ArrayList<>(readySides);
        this.type = type;
        this.readySides.clear();
        this.readySides.addAll(replacement);
        menus.clear();
    }

    // 생성과 교체에 공통 적용하는 구성 유형과 상비 반찬 항목 및 중복 검증
    private void validateContents(MealPlanDayType type, List<MealPlanIngredient> readySides) {
        if (type == null || readySides == null) {
            throw new IllegalArgumentException("구성 유형과 상비 반찬 목록은 필수입니다.");
        }
        Set<Object> ingredients = new HashSet<>();
        for (MealPlanIngredient readySide : readySides) {
            if (readySide == null) {
                throw new IllegalArgumentException("상비 반찬 항목은 필수입니다.");
            }
            // 저장 전 재료 객체와 저장된 재료 ID 모두에서 같은 재료의 중복 차단
            var ingredient = readySide.getIngredient();
            Object key = ingredient.getId() == null ? ingredient : ingredient.getId();
            if (!ingredients.add(key)) {
                throw new IllegalArgumentException("같은 날의 상비 반찬 재료는 중복될 수 없습니다.");
            }
        }
    }

    // 하루에 속한 메뉴 추가, 다른 요일 참조와 메뉴 표시 순번 중복 거부
    public void addMenu(MealPlanMenu menu) {
        mealPlan.ensureDraft();
        if (menu == null || menu.getDay() != this) {
            throw new IllegalArgumentException("메뉴는 해당 요일 구성에 속해야 합니다.");
        }
        if (menus.stream().anyMatch(existing -> existing.getDisplayOrder() == menu.getDisplayOrder())) {
            throw new IllegalArgumentException("같은 날의 메뉴 표시 순서는 중복될 수 없습니다.");
        }
        menus.add(menu);
    }

    // getter: 외부에서 직접 변경할 수 없는 조리 메뉴 목록
    public List<MealPlanMenu> getMenus() {
        return Collections.unmodifiableList(menus);
    }

    // getter: 외부에서 직접 변경할 수 없는 상비 반찬 목록
    public List<MealPlanIngredient> getReadySides() {
        return Collections.unmodifiableList(readySides);
    }
}
