package com.dosirock.price.domain;

import com.dosirock.ingredient.domain.Ingredient;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

// 서비스 재료와 대표 가격 출처의 연결 정보 및 조회 조건을 저장하는 엔티티
@Entity
@Table(name = "price_mappings")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PriceMapping {

    // === 재료 연결과 가격 출처 ===

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 대표 가격을 연결할 재료, 재료별 매핑 최대 1개
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ingredient_id", nullable = false, unique = true, updatable = false)
    private Ingredient ingredient;

    // 출처 Enum 코드를 DB 저장값으로 사용, 생성 후 다른 출처로 변경 불가
    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, length = 20, updatable = false)
    private PriceSource source;

    // === aT 조회 조건 ===

    // aT 조회 조건은 다른 출처에서 모두 null, 코드 문자열의 선행 0 유지
    // aT 도소매 구분 코드
    @Column(name = "at_se_code", columnDefinition = "text")
    private String atSeCode;

    // aT 부류 코드
    @Column(name = "at_category_code", columnDefinition = "text")
    private String atCategoryCode;

    // aT 품목 코드
    @Column(name = "at_item_code", columnDefinition = "text")
    private String atItemCode;

    // aT 품종 코드, 품종 제한이 없거나 다른 출처이면 null
    @Column(name = "at_variety_code", columnDefinition = "text")
    private String atVarietyCode;

    // aT 등급 코드, 가격 후보를 해당 등급으로 제한
    @Column(name = "at_grade_code", columnDefinition = "text")
    private String atGradeCode;

    // === KAPE 조회 조건 ===

    // KAPE 조회 조건은 다른 출처에서 모두 null
    // KAPE 축종 코드
    @Column(name = "kape_judge_kind", columnDefinition = "text")
    private String kapeJudgeKind;

    // KAPE 품목 코드
    @Column(name = "kape_item_code", columnDefinition = "text")
    private String kapeItemCode;

    // KAPE 응답 grdNm의 가격 구분명, 예: 미국산, 일반란, 구분없음
    @Column(name = "kape_grade_name", columnDefinition = "text")
    private String kapeGradeName;

    // 생성자: 출처별 필수 조건과 사용하지 않는 조건의 null 확인 후 매핑 생성
    public PriceMapping(
            Ingredient ingredient, PriceSource source,
            String atSeCode, String atCategoryCode, String atItemCode, String atVarietyCode, String atGradeCode,
            String kapeJudgeKind, String kapeItemCode, String kapeGradeName
    ) {
        if (ingredient == null || source == null) {
            throw new IllegalArgumentException("가격 매핑의 재료와 출처는 필수입니다.");
        }
        // 미사용 출처의 조건은 빈 문자열도 허용하지 않으므로 null 여부로 입력 자체를 확인
        boolean hasAtCondition = atSeCode != null || atCategoryCode != null || atItemCode != null
                || atVarietyCode != null || atGradeCode != null;
        boolean hasKapeCondition = kapeJudgeKind != null || kapeItemCode != null || kapeGradeName != null;
        // API 출처는 해당 조회 조건을 요구하고, 서버 등록 기준가격은 외부 조회 조건 모두 null
        boolean valid = switch (source) {
            case AT -> hasText(atSeCode) && hasText(atCategoryCode) && hasText(atItemCode)
                    && (atVarietyCode == null || hasText(atVarietyCode)) && hasText(atGradeCode)
                    && !hasKapeCondition;
            case KAPE -> hasText(kapeJudgeKind) && hasText(kapeItemCode) && hasText(kapeGradeName)
                    && !hasAtCondition;
            case REFERENCE_CSV, REFERENCE_SURVEY -> !hasAtCondition && !hasKapeCondition;
        };
        if (!valid) {
            throw new IllegalArgumentException("가격 출처에 맞는 조회 조건이 필요합니다.");
        }
        this.ingredient = ingredient;
        this.source = source;
        this.atSeCode = atSeCode;
        this.atCategoryCode = atCategoryCode;
        this.atItemCode = atItemCode;
        this.atVarietyCode = atVarietyCode;
        this.atGradeCode = atGradeCode;
        this.kapeJudgeKind = kapeJudgeKind;
        this.kapeItemCode = kapeItemCode;
        this.kapeGradeName = kapeGradeName;
    }

    // null과 공백 문자열을 제외한 조회 조건의 값 존재 여부 확인
    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
