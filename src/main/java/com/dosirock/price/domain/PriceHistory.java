package com.dosirock.price.domain;

import com.dosirock.ingredient.domain.IngredientUnit;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

// 재료별 가격 조사 이력을 보관하는 엔티티
@Entity
@Table(name = "price_histories")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PriceHistory {

    // === 식별 정보와 조사일 및 수집 시각 ===

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 재료와 가격 출처를 연결한 매핑, 생성 후 변경 불가
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "mapping_id", nullable = false, updatable = false)
    private PriceMapping mapping;

    // 제공처의 실제 조사일 (수집 시각으로 대체 X)
    @Column(name = "survey_date", nullable = false, updatable = false)
    private LocalDate surveyDate;

    // 서버에서 가격 자료를 수집하거나 등록한 UTC 시각
    @Column(name = "fetched_at", nullable = false)
    private Instant fetchedAt;

    // === 가격과 계산 기준 ===

    // 조사한 원본 가격(원) - 표시용 반올림 미적용, 원본 소수 저장
    @Column(name = "price", nullable = false, columnDefinition = "numeric")
    private BigDecimal price;

    // 원본 가격에 대응하는 수량
    @Column(name = "base_quantity", nullable = false, columnDefinition = "numeric")
    private BigDecimal baseQuantity;

    // 가격의 기준 단위(기존 재료 단위 Enum IngredientUnit 재사용), 연결된 재료의 단위와 일치 필수
    @Enumerated(EnumType.STRING)
    @Column(name = "base_unit", nullable = false, length = 10)
    private IngredientUnit baseUnit;

    // aT 응답의 지난주 가격, 0과 음수도 보존하며 자료가 없으면 null
    @Column(name = "week_ago_price", columnDefinition = "numeric")
    private BigDecimal weekAgoPrice;

    // === 기준 제품과 조사 근거 ===

    // 가격 조사에 사용한 제품명, 제공되지 않으면 null
    // 원본 설명은 길이를 임의로 제한하지 않는 TEXT로 보존
    @Column(name = "product_name", columnDefinition = "text")
    private String productName;

    // 가격을 조사한 상품 URL 또는 사용한 자료의 식별 정보
    // 직접 조사와 CSV 기준가격은 필수, aT와 KAPE는 null 허용
    @Column(name = "basis", columnDefinition = "text")
    private String basis;

    // === 선택된 품목과 품종 및 등급 ===

    // 선택 당시의 코드와 명칭을 보관하여 매핑 조건이 달라져도 과거 자료 유지
    // 실제 선택된 품목 코드
    @Column(name = "selected_item_code", columnDefinition = "text")
    private String selectedItemCode;

    // 실제 선택된 품목명
    @Column(name = "selected_item_name", columnDefinition = "text")
    private String selectedItemName;

    // 실제 선택된 품종 코드
    @Column(name = "selected_variety_code", columnDefinition = "text")
    private String selectedVarietyCode;

    // 실제 선택된 품종명
    @Column(name = "selected_variety_name", columnDefinition = "text")
    private String selectedVarietyName;

    // 실제 선택된 등급 코드
    @Column(name = "selected_grade_code", columnDefinition = "text")
    private String selectedGradeCode;

    // 실제 선택된 등급 또는 가격 구분명
    @Column(name = "selected_grade_name", columnDefinition = "text")
    private String selectedGradeName;

    // === 원산지와 원본 규격 ===

    // 확인된 원산지 설명 원문, 제공되지 않으면 null
    @Column(name = "origin_label", columnDefinition = "text")
    private String originLabel;

    // 계산 단위로 정규화하기 전의 단위 원문
    @Column(name = "raw_unit", columnDefinition = "text")
    private String rawUnit;

    // 출처가 제공한 수량과 규격 원문
    @Column(name = "raw_unit_size", columnDefinition = "text")
    private String rawUnitSize;

    // === 생성과 갱신 ===

    // 생성자: 매핑과 조사일을 고정하고 검증된 가격 자료로 이력 생성
    public PriceHistory(
            PriceMapping mapping,
            LocalDate surveyDate,
            BigDecimal price,
            BigDecimal baseQuantity,
            IngredientUnit baseUnit,
            BigDecimal weekAgoPrice,
            Instant fetchedAt,
            String productName,
            String basis,
            String selectedItemCode,
            String selectedItemName,
            String selectedVarietyCode,
            String selectedVarietyName,
            String selectedGradeCode,
            String selectedGradeName,
            String originLabel,
            String rawUnit,
            String rawUnitSize
    ) {
        if (mapping == null || surveyDate == null) {
            throw new IllegalArgumentException("가격 이력의 매핑과 조사일은 필수입니다.");
        }
        this.mapping = mapping;
        this.surveyDate = surveyDate;
        // 가격 이력을 만들거나 수정할 때 같은 검증 규칙 적용
        updateObservation(price, baseQuantity, baseUnit, weekAgoPrice, fetchedAt, productName, basis,
                selectedItemCode, selectedItemName, selectedVarietyCode, selectedVarietyName,
                selectedGradeCode, selectedGradeName, originLabel, rawUnit, rawUnitSize);
    }

    // 같은 매핑과 조사일의 가격, 규격과 조사 근거를 함께 교체, 제공되지 않은 선택 항목도 null 반영
    public void updateObservation(
            BigDecimal price,
            BigDecimal baseQuantity,
            IngredientUnit baseUnit,
            BigDecimal weekAgoPrice,
            Instant fetchedAt,
            String productName,
            String basis,
            String selectedItemCode,
            String selectedItemName,
            String selectedVarietyCode,
            String selectedVarietyName,
            String selectedGradeCode,
            String selectedGradeName,
            String originLabel,
            String rawUnit,
            String rawUnitSize
    ) {
        // 모든 필수값과 단위 검증을 마친 뒤 대입하여 잘못된 가격 자료의 부분 반영 방지
        validateObservation(price, baseQuantity, baseUnit, weekAgoPrice, fetchedAt, basis);
        this.price = price;
        this.baseQuantity = baseQuantity;
        this.baseUnit = baseUnit;
        this.weekAgoPrice = weekAgoPrice;
        this.fetchedAt = fetchedAt;
        this.productName = productName;
        this.basis = basis;
        this.selectedItemCode = selectedItemCode;
        this.selectedItemName = selectedItemName;
        this.selectedVarietyCode = selectedVarietyCode;
        this.selectedVarietyName = selectedVarietyName;
        this.selectedGradeCode = selectedGradeCode;
        this.selectedGradeName = selectedGradeName;
        this.originLabel = originLabel;
        this.rawUnit = rawUnit;
        this.rawUnitSize = rawUnitSize;
    }

    // 가격 자료의 필수값, 양수와 단위 및 출처별 조건 검증
    private void validateObservation(
            BigDecimal price, BigDecimal baseQuantity, IngredientUnit baseUnit, BigDecimal weekAgoPrice,
            Instant fetchedAt, String basis
    ) {
        if (price == null || price.signum() <= 0 || baseQuantity == null || baseQuantity.signum() <= 0) {
            throw new IllegalArgumentException("가격과 기준 수량은 양수여야 합니다.");
        }
        // 서로 다른 단위의 수량으로 계산하지 않도록 재료 단위와 일치 검증
        if (baseUnit == null || baseUnit != mapping.getIngredient().getUnit()) {
            throw new IllegalArgumentException("가격 기준 단위는 재료 단위와 같아야 합니다.");
        }
        if (fetchedAt == null) {
            throw new IllegalArgumentException("가격 수집 시각은 필수입니다.");
        }
        // 근거 생략이 가능한 출처도 값을 전달했다면 빈 문자열과 공백 문자열은 거부
        if (basis != null && basis.isBlank()) {
            throw new IllegalArgumentException("가격 조사 근거는 빈 값으로 저장할 수 없습니다.");
        }
        // API 자료는 근거 생략 가능, 서버 등록 기준가격은 사용한 CSV나 조사 상품 URL이 필수
        PriceSource source = mapping.getSource();
        if ((source == PriceSource.REFERENCE_CSV || source == PriceSource.REFERENCE_SURVEY) && basis == null) {
            throw new IllegalArgumentException("서버 등록 기준가격의 조사 근거는 필수입니다.");
        }
        // KAPE 비교 가격은 정확한 비교 날짜의 별도 이력에서 조회하므로 이 컬럼에 중복 저장하지 않음
        if (source != PriceSource.AT && weekAgoPrice != null) {
            throw new IllegalArgumentException("지난주 원본 가격은 aT 자료에만 저장합니다.");
        }
    }
}
