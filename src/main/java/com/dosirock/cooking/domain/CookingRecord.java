package com.dosirock.cooking.domain;

import com.dosirock.mealplan.domain.MealPlanDay;
import com.dosirock.price.domain.CostEstimationStatus;
import com.dosirock.user.domain.User;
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
import jakarta.persistence.OneToOne;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

// 완료한 하루 도시락의 메뉴와 재료 사용 내역, 당시 금액을 보관하는 엔티티
@Entity
@Table(name = "cooking_records")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CookingRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 조리를 완료한 사용자
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;

    // 한 번만 완료할 수 있는 계획의 요일 구성
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "meal_plan_day_id", nullable = false, unique = true, updatable = false)
    private MealPlanDay day;

    // 실제 완료일과 구분하는 계획 날짜
    @Column(name = "plan_date", nullable = false, updatable = false)
    private LocalDate planDate;

    // 월간 집계에 사용할 실제 완료 시각, Service의 Clock 기준값
    @Column(name = "completed_at", nullable = false, updatable = false)
    private Instant completedAt;

    // 완료한 도시락 인분, 현재는 1인분 고정
    @Column(name = "servings", nullable = false, updatable = false)
    private int servings;

    // 하루 전체 필요량으로 계산하고 원 단위로 반올림한 재료비
    @Column(name = "estimated_cost", nullable = false, updatable = false, columnDefinition = "numeric")
    private BigDecimal estimatedCost;

    // 완료 당시 가격 누락 범위에 따른 재료비 산정 상태
    @Enumerated(EnumType.STRING)
    @Column(name = "estimation_status", nullable = false, updatable = false, length = 16)
    private CostEstimationStatus estimationStatus;

    // 이후 설정 변경과 무관하게 유지할 당시 외식 기준 금액
    @Column(name = "dining_out_cost", nullable = false, updatable = false)
    private int diningOutCost;

    // 음수도 그대로 보관하는 예상 절약액, 미산정이면 null
    @Column(name = "estimated_savings", updatable = false, columnDefinition = "numeric")
    private BigDecimal estimatedSavings;

    // 완료 당시 메뉴 정보, 메뉴 표시 순번으로 조회
    @ElementCollection
    @CollectionTable(
            name = "cooking_record_menus",
            joinColumns = @JoinColumn(name = "cooking_record_id")
    )
    @OrderBy("displayOrder ASC")
    @Getter(AccessLevel.NONE)
    private List<CookingRecordMenu> menus = new ArrayList<>();

    // 국과 요리, 상비 반찬을 합산한 재료별 사용 내역
    @ElementCollection
    @CollectionTable(
            name = "cooking_record_ingredients",
            joinColumns = @JoinColumn(name = "cooking_record_id")
    )
    @Getter(AccessLevel.NONE)
    private List<CookingRecordIngredient> ingredients = new ArrayList<>();

    // 생성자: 완료 대상과 당시 계산 결과를 검증하고 변경되지 않는 기록 구성
    public CookingRecord(
            User user,
            MealPlanDay day,
            Instant completedAt,
            BigDecimal estimatedCost,
            CostEstimationStatus estimationStatus,
            int diningOutCost,
            List<CookingRecordMenu> menus,
            List<CookingRecordIngredient> ingredients
    ) {
        if (user == null || day == null || completedAt == null || estimatedCost == null
                || estimationStatus == null || menus == null || ingredients == null) {
            throw new IllegalArgumentException("조리 기록의 사용자와 요일, 완료 시각, 금액 및 사용 내역은 필수입니다.");
        }
        User owner = day.getMealPlan().getUser();
        if (owner != user && (owner.getId() == null || !owner.getId().equals(user.getId()))) {
            throw new IllegalArgumentException("사용자 소유 계획의 조리 기록만 저장할 수 있습니다.");
        }
        if (estimatedCost.signum() < 0 || estimatedCost.stripTrailingZeros().scale() > 0
                || diningOutCost < 1000 || diningOutCost > 100000) {
            throw new IllegalArgumentException("재료비는 0 이상 원 단위이며 외식 기준 금액은 1,000~100,000원이어야 합니다.");
        }

        // 메뉴와 재료 사용 내역의 누락 및 중복 검증
        validateContents(menus, ingredients);

        // 가격 누락 재료 수에 따른 산정 상태와 전달받은 상태의 일치 여부 검증
        long missingCount = ingredients.stream().filter(CookingRecordIngredient::isPriceMissing).count();
        CostEstimationStatus expected;
        if (missingCount == 0) {
            expected = CostEstimationStatus.COMPLETE;
        } else if (missingCount == ingredients.size()) {
            expected = CostEstimationStatus.UNAVAILABLE;
        } else {
            expected = CostEstimationStatus.PARTIAL;
        }
        if (estimationStatus != expected
                || (estimationStatus == CostEstimationStatus.UNAVAILABLE && estimatedCost.signum() != 0)) {
            throw new IllegalArgumentException("재료비 산정 상태와 가격 누락 내역이 일치해야 합니다.");
        }

        this.user = user;
        this.day = day;
        this.planDate = day.getMealPlan().getWeekStartDate().plusDays(day.getWeekday().getValue() - 1);
        this.completedAt = completedAt;
        this.servings = 1;
        this.estimatedCost = estimatedCost;
        this.estimationStatus = estimationStatus;
        this.diningOutCost = diningOutCost;
        // 미산정 재료비 0을 외식 기준 금액 전액 절약으로 계산하지 않도록 null 보관
        this.estimatedSavings = estimationStatus == CostEstimationStatus.UNAVAILABLE
                ? null : BigDecimal.valueOf(diningOutCost).subtract(estimatedCost);
        // 전달받은 목록이 나중에 변경돼도 기록을 유지하도록 복사
        this.menus.addAll(menus);
        this.ingredients.addAll(ingredients);
    }

    // 메뉴 표시 순번과 재료별 사용 내역의 필수값 및 중복 검증
    private static void validateContents(List<CookingRecordMenu> menus, List<CookingRecordIngredient> ingredients) {
        if (menus.isEmpty() || ingredients.isEmpty()) {
            throw new IllegalArgumentException("조리 기록의 메뉴와 재료 사용 내역은 비어 있을 수 없습니다.");
        }
        Set<Integer> orders = new HashSet<>();
        for (CookingRecordMenu menu : menus) {
            if (menu == null || !orders.add(menu.getDisplayOrder())) {
                throw new IllegalArgumentException("메뉴는 필수이며 메뉴 표시 순번은 중복될 수 없습니다.");
            }
        }
        Set<Object> ingredientKeys = new HashSet<>();
        for (CookingRecordIngredient amount : ingredients) {
            if (amount == null) {
                throw new IllegalArgumentException("재료 사용 내역은 필수입니다.");
            }
            // 식별자가 없는 재료는 객체로, 저장된 재료는 식별자로 중복 판정
            var ingredient = amount.getIngredient();
            Object key = ingredient.getId() == null ? ingredient : ingredient.getId();
            if (!ingredientKeys.add(key)) {
                throw new IllegalArgumentException("같은 재료는 합산한 한 건으로 기록해야 합니다.");
            }
        }
    }

    // getter: 외부에서 직접 변경할 수 없는 완료 당시 메뉴 목록
    public List<CookingRecordMenu> getMenus() {
        return Collections.unmodifiableList(menus);
    }

    // getter: 외부에서 직접 변경할 수 없는 재료 사용 내역
    public List<CookingRecordIngredient> getIngredients() {
        return Collections.unmodifiableList(ingredients);
    }
}
