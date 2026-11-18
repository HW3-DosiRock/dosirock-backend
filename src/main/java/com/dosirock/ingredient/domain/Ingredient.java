package com.dosirock.ingredient.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

// 서비스 공통 재료의 식별 정보와 관리 기준을 저장하는 엔티티
@Entity
@Table(name = "ingredients")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Ingredient {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 서비스 표시용 재료 이름
    @Column(name = "name", nullable = false, length = 100)
    private String name;

    // 재료 분류: 채소, 버섯, 육류, 수산, 기타, 기본 재료
    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 20)
    private IngredientCategory category;

    // 재료 수량의 계산 단위
    // DB에는 Enum 코드를 저장하고 외부 표기는 IngredientUnit의 symbol 사용
    @Enumerated(EnumType.STRING)
    @Column(name = "unit", nullable = false, length = 10)
    private IngredientUnit unit;

    // 수량의 허용 소수 자릿수: 0(정수), 1(소수점 한 자리)
    // DB의 SMALLINT에 대응하는 short 사용
    @Column(name = "decimal_places", nullable = false)
    private short decimalPlaces;

    // 관리 방식: QUANTITY(수량 관리), PRESENCE(보유 여부 관리)
    // Enum 코드를 DB 저장값과 API 응답값으로 사용
    @Enumerated(EnumType.STRING)
    @Column(name = "management_type", nullable = false, length = 16)
    private IngredientManagementType managementType;

    // 권장 사용일 안내용 기본 보관 방법, 기본 재료(보유 여부 관리 재료)는 null
    @Enumerated(EnumType.STRING)
    @Column(name = "storage_method", length = 24)
    private IngredientStorageMethod storageMethod;

    // 권장 사용일 기본값 계산과 안내에 사용할 보관 일수, 기본 재료는 null
    // null 저장을 위해 기본형 int 대신 Integer 사용
    @Column(name = "storage_days")
    private Integer storageDays;

    // 재료 ID와 독립적으로 관리하는 카테고리 안의 표시 순서
    // 같은 카테고리에서만 중복 금지, 다른 카테고리와 동일한 순서값 사용 가능
    @Column(name = "display_order", nullable = false)
    private short displayOrder;

    // 생성자: 전달받은 재료 기준 정보로 엔티티 생성
    // 분류와 관리 방식의 일치, 보관 정보의 필수값과 null 조합은 DB CHECK 제약으로 검증
    public Ingredient(
            String name,
            IngredientCategory category,
            IngredientUnit unit,
            short decimalPlaces,
            IngredientManagementType managementType,
            IngredientStorageMethod storageMethod,
            Integer storageDays,
            short displayOrder
    ) {
        this.name = name;
        this.category = category;
        this.unit = unit;
        this.decimalPlaces = decimalPlaces;
        this.managementType = managementType;
        this.storageMethod = storageMethod;
        this.storageDays = storageDays;
        this.displayOrder = displayOrder;
    }
}
