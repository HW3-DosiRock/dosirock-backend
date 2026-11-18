package com.dosirock.inventory.domain;

import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.user.domain.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

// 사용자와 재료별 냉장고 재고를 저장하는 엔티티
// 기본 재료의 보유 여부는 별도 컬럼 없이 재고 행의 존재로 구분
@Entity
@Table(name = "inventory_items")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)

// 재고가 저장되거나 변경되는 시점을 AuditingEntityListener가 감지하도록 연결
@EntityListeners(AuditingEntityListener.class)
public class InventoryItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 재고를 보유한 사용자, 생성 후 변경 불가
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;

    // 재고에 담은 서비스 공통 재료, 생성 후 변경 불가
    // 단위와 허용 소수 자릿수, 관리 방식의 기준 정보
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ingredient_id", nullable = false, updatable = false)
    private Ingredient ingredient;

    // 수량 관리 재료의 현재 보유량, 기본 재료는 null
    // 입력값의 DB 반올림을 막기 위해 고정 소수 자릿수를 지정하지 않음
    @Column(name = "quantity", columnDefinition = "numeric")
    private BigDecimal quantity;

    // 수량 관리 재료의 소비기한, 기본 재료는 null
    @Column(name = "expiration_date")
    private LocalDate expirationDate;

    // 재고 등록 시각 (Entity 최초 저장 시 자동으로 기록)
    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    // 재고 마지막 수정 시각 (Entity 변경 시 자동으로 갱신)
    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    // 생성자: 수량 관리 재료의 재고 등록
    public InventoryItem(
            User user,
            Ingredient ingredient,
            BigDecimal quantity,
            LocalDate expirationDate
    ) {
        validateCreation(user, ingredient, IngredientManagementType.QUANTITY);
        validateQuantity(ingredient, quantity, expirationDate);
        this.user = user;
        this.ingredient = ingredient;
        this.quantity = quantity;
        this.expirationDate = expirationDate;
    }

    // 생성자: 기본 재료의 보유 등록
    // 수량과 소비기한 입력 없이 두 필드의 null 유지
    public InventoryItem(User user, Ingredient ingredient) {
        validateCreation(user, ingredient, IngredientManagementType.PRESENCE);
        this.user = user;
        this.ingredient = ingredient;
    }

    // 최종 보유량과 소비기한의 동시 변경, 같은 값이면 변경 없이 false 반환
    public boolean changeQuantity(BigDecimal quantity, LocalDate expirationDate) {
        if (ingredient.getManagementType() != IngredientManagementType.QUANTITY) {
            throw new IllegalArgumentException("수량 관리 재료의 보유량만 변경할 수 있습니다.");
        }
        validateQuantity(ingredient, quantity, expirationDate);
        // 숫자 값이 같은 300과 300.0은 동일한 보유량으로 판단
        if (this.quantity.compareTo(quantity) == 0 && this.expirationDate.equals(expirationDate)) {
            return false;
        }
        this.quantity = quantity;
        this.expirationDate = expirationDate;
        return true;
    }

    // 생성과 변경에 공통 적용할 수량 필수값과 재료별 정밀도 검증
    private static void validateQuantity(Ingredient ingredient, BigDecimal quantity, LocalDate expirationDate) {
        if (quantity == null || expirationDate == null) {
            throw new IllegalArgumentException("수량 관리 재료의 보유량과 소비기한은 필수입니다.");
        }
        // 끝자리 0을 제외한 소수 자릿수 비교, 입력 수량은 그대로 유지
        int decimalPlaces = Math.max(quantity.stripTrailingZeros().scale(), 0);
        if (decimalPlaces > ingredient.getDecimalPlaces()) {
            throw new IllegalArgumentException("재료의 허용 소수 자릿수를 초과한 수량입니다.");
        }
    }

    // 재고 생성의 필수 연관과 생성 경로별 관리 방식 검증
    private static void validateCreation(User user, Ingredient ingredient, IngredientManagementType managementType) {
        if (user == null || ingredient == null) {
            throw new IllegalArgumentException("재고의 사용자와 재료는 필수입니다.");
        }
        if (ingredient.getManagementType() != managementType) {
            throw new IllegalArgumentException("재고 생성 방식과 재료 관리 방식이 일치하지 않습니다.");
        }
    }
}
