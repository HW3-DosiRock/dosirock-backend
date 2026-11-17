package com.dosirock.price;

import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.domain.IngredientUnit;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.price.domain.PriceHistory;
import com.dosirock.price.domain.PriceMapping;
import com.dosirock.price.domain.PriceSource;
import com.dosirock.price.repository.PriceHistoryRepository;
import com.dosirock.price.repository.PriceMappingRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

// Flyway로 등록한 서버 기준가격의 저장값과 재료 연결 및 외부 수집 제외 검증
@SpringBootTest
@Transactional // 테스트 중 변경은 롤백하고 등록된 기준가격 유지
class ReferencePriceSeedTest {

    private static final LocalDate CSV_SURVEY_DATE = LocalDate.of(2026, 7, 31);
    private static final String CSV_BASIS = "한국농수산식품유통공사_가공식품 소매가격 정보_20260731.csv";

    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private PriceMappingRepository priceMappingRepository;
    @Autowired
    private PriceHistoryRepository priceHistoryRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    // 확정한 CSV 기준값과 지정 조사일의 저장값, 재료 단위 및 미제공 필드의 null 유지 확인
    @ParameterizedTest
    @CsvSource(textBlock = """
            두부, 5035, 600, G, 풀무원 국산콩 300g×2
            간장, 16073.939, 1700, ML, 샘표 양조간장 501 1.7L
            고추장, 11635.484, 1000, G, 해찬들 우리쌀로만든 태양초고추장 1kg
            된장, 6269.697, 1000, G, 청정원 재래식 생된장 1kg
            김치, 30166.667, 2800, G, 대상 종가집 포기김치 2.8kg
            맛김, 8810, 100, G, 동원에프앤비 양반 들기름김 5g×20봉
            """)
    @DisplayName("CSV 기준가격 6종의 저장값과 재료 단위 일치")
    void CSV_기준가격_6종의_저장값과_재료_단위_일치(
            String name,
            BigDecimal price,
            BigDecimal baseQuantity,
            IngredientUnit unit,
            String productName
    ) {
        Ingredient ingredient = ingredientRepository.findAllByOrderByCategoryAscDisplayOrderAsc().stream()
                .filter(item -> item.getName().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("등록되지 않은 재료: " + name));
        PriceMapping mapping = priceMappingRepository.findByIngredientId(ingredient.getId())
                .orElseThrow(() -> new AssertionError("등록되지 않은 가격 매핑: " + name));
        PriceHistory history = priceHistoryRepository.findByMappingIdAndSurveyDate(mapping.getId(), CSV_SURVEY_DATE)
                .orElseThrow(() -> new AssertionError("등록되지 않은 CSV 가격 이력: " + name));

        assertThat(mapping.getSource()).isEqualTo(PriceSource.REFERENCE_CSV);
        assertThat(mapping.getAtSeCode()).isNull();
        assertThat(mapping.getAtCategoryCode()).isNull();
        assertThat(mapping.getAtItemCode()).isNull();
        assertThat(mapping.getAtVarietyCode()).isNull();
        assertThat(mapping.getAtGradeCode()).isNull();
        assertThat(mapping.getKapeJudgeKind()).isNull();
        assertThat(mapping.getKapeItemCode()).isNull();
        assertThat(mapping.getKapeGradeName()).isNull();

        assertThat(history.getMapping().getId()).isEqualTo(mapping.getId());
        assertThat(history.getPrice()).isEqualByComparingTo(price);
        assertThat(history.getBaseQuantity()).isEqualByComparingTo(baseQuantity);
        assertThat(history.getBaseUnit()).isEqualTo(unit).isEqualTo(ingredient.getUnit());
        assertThat(history.getSurveyDate()).isEqualTo(CSV_SURVEY_DATE);
        assertThat(history.getFetchedAt()).isNotNull();
        assertThat(history.getProductName()).isEqualTo(productName);
        assertThat(history.getBasis()).isEqualTo(CSV_BASIS);
        assertThat(history.getWeekAgoPrice()).isNull();
        assertThat(history.getSelectedItemCode()).isNull();
        assertThat(history.getSelectedItemName()).isNull();
        assertThat(history.getSelectedVarietyCode()).isNull();
        assertThat(history.getSelectedVarietyName()).isNull();
        assertThat(history.getSelectedGradeCode()).isNull();
        assertThat(history.getSelectedGradeName()).isNull();
        assertThat(history.getOriginLabel()).isNull();
        assertThat(history.getRawUnit()).isNull();
        assertThat(history.getRawUnitSize()).isNull();
    }

    // 다른 출처와 조사일의 자료가 추가돼도 CSV 출처의 재료 목록과 지정일 이력만 확인
    @Test
    @DisplayName("CSV 기준가격의 재료 목록과 조사일별 이력 구성")
    void CSV_기준가격의_재료_목록과_조사일별_이력_구성() {
        List<PriceMapping> mappings = priceMappingRepository.findAllBySourceIn(List.of(PriceSource.REFERENCE_CSV));

        assertThat(mappings).hasSize(6)
                .extracting(mapping -> mapping.getIngredient().getName())
                .containsExactlyInAnyOrder("두부", "간장", "고추장", "된장", "김치", "맛김");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM price_histories AS history
                JOIN price_mappings AS mapping ON mapping.id = history.mapping_id
                WHERE mapping.source = ? AND history.survey_date = ?
                """, Long.class, PriceSource.REFERENCE_CSV.name(), CSV_SURVEY_DATE)).isEqualTo(6L);
    }

    // 외부 수집 매핑이 존재해도 CSV 기준가격의 매핑 ID가 수집 대상에 포함되지 않는지 확인
    @Test
    @DisplayName("외부 수집 대상의 CSV 기준가격 제외")
    void 외부_수집_대상의_CSV_기준가격_제외() {
        List<Long> referenceIds = priceMappingRepository.findAllBySourceIn(List.of(PriceSource.REFERENCE_CSV)).stream()
                .map(PriceMapping::getId)
                .toList();

        assertThat(priceMappingRepository.findAllBySourceIn(List.of(PriceSource.AT, PriceSource.KAPE)))
                .extracting(PriceMapping::getId)
                .doesNotContainAnyElementsOf(referenceIds);
    }
}
