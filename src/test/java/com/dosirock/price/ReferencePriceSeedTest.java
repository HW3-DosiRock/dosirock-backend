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
    private static final LocalDate REFERENCE_SURVEY_DATE = LocalDate.of(2026, 11, 3);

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
        assertReferencePrice(
                name,
                price,
                baseQuantity,
                unit,
                productName,
                PriceSource.REFERENCE_CSV,
                CSV_SURVEY_DATE,
                CSV_BASIS
        );
    }

    // 재료별 확정 조사일의 가격과 상품 URL, 재료 단위 및 미제공 필드의 null 유지 확인
    @ParameterizedTest
    @CsvSource(textBlock = """
            다진 마늘, 8880, 260, G, 풀무원 다진마늘 용기 260g, https://www.coupang.com/vp/products/1821703987?itemId=3099827851&vendorItemId=71087614651, 2026-11-03
            설탕, 1780, 400, G, 백설 하얀설탕 400g, https://www.coupang.com/vp/products/6659187252?itemId=15281505774&vendorItemId=82501996902, 2026-11-03
            조미료, 2300, 72, G, 미원 사탕수수발효 감칠맛 72g, https://www.coupang.com/vp/products/7565161439?itemId=19939830929&vendorItemId=87039173101, 2026-11-20
            굴소스, 7250, 500, G, 청정원 프리미엄 굴소스 500g, https://www.coupang.com/vp/products/7778963710?itemId=10025065159&vendorItemId=3037177060, 2026-11-03
            참치액젓, 4540, 300, G, 사조 참치액 300g, https://www.coupang.com/vp/products/1463018080?itemId=25318971279&vendorItemId=94821002886, 2026-11-03
            미림(맛술), 5480, 830, ML, 청정원 맛술 830ml, https://www.coupang.com/vp/products/5760586837?itemId=22422717142&vendorItemId=3037177116, 2026-11-03
            소금, 4280, 500, G, 청정원 천일염 가는소금 500g, https://www.coupang.com/vp/products/5115961078?itemId=8166929407&vendorItemId=75455104060, 2026-11-03
            멸치액젓, 2780, 500, G, 청정원 대나무숙성 멸치액젓 500g, https://www.coupang.com/vp/products/7728625433?itemId=20772404426&vendorItemId=3000131259, 2026-11-03
            새우젓, 9260, 500, G, 외갓집곳간 국내산 싱싱 새우젓 500g, https://www.coupang.com/vp/products/7610925354?itemId=20156971129&vendorItemId=87249641044, 2026-11-03
            건다시마, 3460, 100, G, 주일 완도 명품 자른다시마 100g, https://www.coupang.com/vp/products/6592811276?itemId=24679853974&vendorItemId=91689888009, 2026-11-03
            마른미역, 2980, 50, G, 오뚜기 옛날 자른 미역 50g, https://www.coupang.com/vp/products/7973207616?itemId=22090539243, 2026-11-20
            양상추, 2480, 300, G, 양상추 300g 이상 1개입·1봉, https://www.coupang.com/vp/products/2320455474?itemId=16178878198&vendorItemId=83374283292, 2026-11-03
            콩나물, 2700, 340, G, 풀무원 특등급 국산콩 무농약 콩나물 340g, https://www.coupang.com/vp/products/5842439886?itemId=10143607855&vendorItemId=77426329061, 2026-11-03
            양송이버섯, 2980, 140, G, 국내산 구이용 양송이버섯 140g, https://www.coupang.com/vp/products/4917546752?itemId=19852973866&vendorItemId=86954124319, 2026-11-03
            표고버섯, 1780, 100, G, 국내산 표고버섯 100g, https://www.coupang.com/vp/products/5711855327?itemId=19852830424&vendorItemId=86953983082, 2026-11-03
            북어, 13900, 200, G, 해맑은푸드 황태채 200g, https://www.coupang.com/vp/products/6415548692?itemId=13777505696&vendorItemId=3274846674, 2026-11-03
            """)
    @DisplayName("직접 조사 기준가격 16종의 저장값과 재료 단위 일치")
    void 직접_조사_기준가격_16종의_저장값과_재료_단위_일치(
            String name,
            BigDecimal price,
            BigDecimal baseQuantity,
            IngredientUnit unit,
            String productName,
            String basis,
            LocalDate surveyDate
    ) {
        assertReferencePrice(
                name,
                price,
                baseQuantity,
                unit,
                productName,
                PriceSource.REFERENCE_SURVEY,
                surveyDate,
                basis
        );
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

    // 다른 출처와 조사일의 자료가 추가돼도 직접 조사 출처의 재료 목록과 지정일 이력만 확인
    @Test
    @DisplayName("직접 조사 기준가격의 재료 목록과 조사일별 이력 구성")
    void 직접_조사_기준가격의_재료_목록과_조사일별_이력_구성() {
        List<PriceMapping> mappings = priceMappingRepository.findAllBySourceIn(List.of(PriceSource.REFERENCE_SURVEY));

        assertThat(mappings).hasSize(16)
                .extracting(mapping -> mapping.getIngredient().getName())
                .containsExactlyInAnyOrder(
                        "다진 마늘",
                        "설탕",
                        "조미료",
                        "굴소스",
                        "참치액젓",
                        "미림(맛술)",
                        "소금",
                        "멸치액젓",
                        "새우젓",
                        "건다시마",
                        "마른미역",
                        "양상추",
                        "콩나물",
                        "양송이버섯",
                        "표고버섯",
                        "북어"
                );
        assertThat(jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM price_histories AS history
                JOIN price_mappings AS mapping ON mapping.id = history.mapping_id
                WHERE mapping.source = ? AND history.survey_date = ?
                """, Long.class, PriceSource.REFERENCE_SURVEY.name(), REFERENCE_SURVEY_DATE)).isEqualTo(16L);
    }

    // 외부 수집 매핑이 존재해도 서버 등록 기준가격의 매핑 ID가 수집 대상에 포함되지 않는지 확인
    @Test
    @DisplayName("외부 수집 대상의 서버 등록 기준가격 제외")
    void 외부_수집_대상의_서버_등록_기준가격_제외() {
        List<Long> referenceIds = priceMappingRepository
                .findAllBySourceIn(List.of(PriceSource.REFERENCE_CSV, PriceSource.REFERENCE_SURVEY)).stream()
                .map(PriceMapping::getId)
                .toList();

        assertThat(priceMappingRepository.findAllBySourceIn(List.of(PriceSource.AT, PriceSource.KAPE)))
                .extracting(PriceMapping::getId)
                .doesNotContainAnyElementsOf(referenceIds);
    }

    // 출처와 조사일에 맞는 기준가격의 공통 저장값 및 외부 응답 필드의 null 확인
    private void assertReferencePrice(
            String name,
            BigDecimal price,
            BigDecimal baseQuantity,
            IngredientUnit unit,
            String productName,
            PriceSource source,
            LocalDate surveyDate,
            String basis
    ) {
        Ingredient ingredient = ingredientRepository.findAllByOrderByCategoryAscDisplayOrderAsc().stream()
                .filter(item -> item.getName().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("등록되지 않은 재료: " + name));
        PriceMapping mapping = priceMappingRepository.findByIngredientId(ingredient.getId())
                .orElseThrow(() -> new AssertionError("등록되지 않은 가격 매핑: " + name));
        PriceHistory history = priceHistoryRepository.findByMappingIdAndSurveyDate(mapping.getId(), surveyDate)
                .orElseThrow(() -> new AssertionError("등록되지 않은 기준가격 이력: " + name));

        assertThat(mapping.getSource()).isEqualTo(source);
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
        assertThat(history.getSurveyDate()).isEqualTo(surveyDate);
        assertThat(history.getFetchedAt()).isNotNull();
        assertThat(history.getProductName()).isEqualTo(productName);
        assertThat(history.getBasis()).isEqualTo(basis);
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
}
