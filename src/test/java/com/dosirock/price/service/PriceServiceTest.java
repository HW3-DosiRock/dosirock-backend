package com.dosirock.price.service;

import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.domain.IngredientCategory;
import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.ingredient.domain.IngredientStorageMethod;
import com.dosirock.ingredient.domain.IngredientUnit;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.price.domain.CostEstimate;
import com.dosirock.price.domain.CostEstimationStatus;
import com.dosirock.price.domain.IngredientAmount;
import com.dosirock.price.domain.IngredientPrice;
import com.dosirock.price.domain.PriceChangeDirection;
import com.dosirock.price.domain.PriceHistory;
import com.dosirock.price.domain.PriceMapping;
import com.dosirock.price.domain.PriceSource;
import com.dosirock.price.domain.PriceStatus;
import com.dosirock.price.repository.PriceHistoryRepository;
import com.dosirock.price.repository.PriceMappingRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

// 실제 PostgreSQL과 고정한 Clock으로 가격 조회와 입력 검증, 비용 산정 연결 검증
@SpringBootTest
@Transactional // 기존 초기 데이터는 유지하고 테스트 재료와 가격 이력만 롤백
class PriceServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-17T00:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 17);

    @Autowired
    private PriceService priceService;
    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private PriceMappingRepository priceMappingRepository;
    @Autowired
    private PriceHistoryRepository priceHistoryRepository;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    // 조사일 경과 경계를 대기 없이 확인하기 위한 Clock
    @MockitoBean
    private Clock clock;

    // 초기 데이터의 카테고리별 표시 순서와 겹치지 않는 테스트용 값
    private short nextDisplayOrder = 900;

    // 시간대를 지정하지 않고 시각만 고정해 Service의 한국 날짜 변환 확인
    @BeforeEach
    void 현재_시각_고정() {
        when(clock.instant()).thenReturn(NOW);
    }

    // 정상과 오래된 자료, 사용할 수 없는 가격의 경계 및 조사일 유지 확인
    @ParameterizedTest
    @CsvSource(textBlock = """
            30, AVAILABLE, true
            31, STALE, true
            365, STALE, true
            366, UNAVAILABLE, false
            """)
    @DisplayName("조사일 경과 경계의 가격 상태와 비용 포함 여부")
    void 조사일_경과_경계의_가격_상태와_비용_포함_여부(
            int elapsedDays,
            PriceStatus expectedStatus,
            boolean usable
    ) {
        PriceMapping mapping = 매핑(IngredientUnit.G, (short) 0, PriceSource.AT);
        LocalDate surveyDate = TODAY.minusDays(elapsedDays);
        이력(mapping, surveyDate, "1000", "100", "800");
        entityManager.clear();

        IngredientPrice price = priceService.findPrices(List.of(mapping.getIngredient().getId()))
                .get(mapping.getIngredient().getId());
        CostEstimate cost = priceService.estimateRecipeCost(List.of(수량(mapping, "10")));

        assertThat(price.status()).isEqualTo(expectedStatus);
        assertThat(price.surveyDate()).isEqualTo(surveyDate);
        if (usable) {
            assertThat(price.price()).isEqualByComparingTo("1000");
            assertThat(cost.totalCost()).isEqualByComparingTo("100");
            assertThat(cost.status()).isEqualTo(CostEstimationStatus.COMPLETE);
        } else {
            assertThat(price.price()).isNull();
            assertThat(price.displayPrice()).isNull();
            assertThat(price.changeRate()).isNull();
            assertThat(price.changeDirection()).isNull();
            assertThat(cost.totalCost()).isEqualByComparingTo("0");
            assertThat(cost.status()).isEqualTo(CostEstimationStatus.UNAVAILABLE);
            assertThat(cost.missingPriceIngredientIds()).containsExactly(mapping.getIngredient().getId());
        }
    }

    // UTC 날짜가 같아도 한국 자정을 지난 뒤에는 조사일 경과가 하루 늘어나는지 확인
    @ParameterizedTest
    @CsvSource(textBlock = """
            2026-11-17T14:59:59Z, AVAILABLE
            2026-11-17T15:30:00Z, STALE
            """)
    @DisplayName("UTC와 한국 날짜가 다른 시각의 가격 상태 판정")
    void UTC와_한국_날짜가_다른_시각의_가격_상태_판정(String now, PriceStatus expected) {
        PriceMapping mapping = 매핑(IngredientUnit.G, (short) 0, PriceSource.AT);
        이력(mapping, TODAY.minusDays(30), "1000", "100", null);
        when(clock.instant()).thenReturn(Instant.parse(now));
        entityManager.clear();

        assertThat(priceService.findPrices(List.of(mapping.getIngredient().getId()))
                .get(mapping.getIngredient().getId()).status()).isEqualTo(expected);
    }

    // 등록된 재료의 대표 매핑 누락을 서버 데이터 오류로 거부하는지 확인
    @Test
    @DisplayName("등록된 재료의 대표 가격 매핑 부재 거부")
    void 등록된_재료의_대표_가격_매핑_부재_거부() {
        Ingredient withoutMapping = 재료(IngredientUnit.G, (short) 0);
        entityManager.clear();

        assertThatThrownBy(() -> priceService.findPrices(List.of(withoutMapping.getId())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("재료의 대표 가격 매핑이 없습니다. 재료 ID: " + withoutMapping.getId());
    }

    // 대표 매핑은 있지만 이력이 없는 재료의 출처와 가격 없음 결과 유지 확인
    @Test
    @DisplayName("이력 부재의 가격 없음 결과 유지")
    void 이력_부재의_가격_없음_결과_유지() {
        PriceMapping withoutHistory = 매핑(IngredientUnit.G, (short) 0, PriceSource.AT);
        Long mappedId = withoutHistory.getIngredient().getId();
        entityManager.clear();

        Map<Long, IngredientPrice> prices = priceService.findPrices(List.of(mappedId));

        assertThat(prices).containsOnlyKeys(mappedId);
        assertThat(prices.values()).allSatisfy(price -> {
            assertThat(price.status()).isEqualTo(PriceStatus.UNAVAILABLE);
            assertThat(price.price()).isNull();
            assertThat(price.surveyDate()).isNull();
        });
        assertThat(prices.get(mappedId).source()).isEqualTo(PriceSource.AT);
    }

    // 표시 가격과 계산 가격을 구분하고 서버 등록 기준가격의 선택 정보 부재 허용 확인
    @ParameterizedTest
    @EnumSource(value = PriceSource.class, names = {"REFERENCE_CSV", "REFERENCE_SURVEY"})
    @DisplayName("서버 등록 가격의 원본 계산과 표시 반올림 및 비교 정보 생략")
    void 서버_등록_가격의_원본_계산과_표시_반올림_및_비교_정보_생략(PriceSource source) {
        PriceMapping mapping = 매핑(IngredientUnit.G, (short) 0, source);
        이력(mapping, TODAY, "10.49", "10", null);
        entityManager.clear();

        IngredientPrice price = priceService.findPrices(List.of(mapping.getIngredient().getId()))
                .get(mapping.getIngredient().getId());

        assertThat(price.price()).isEqualByComparingTo("10.49");
        assertThat(price.displayPrice()).isEqualByComparingTo("10");
        assertThat(price.baseQuantity()).isEqualByComparingTo("10");
        assertThat(price.baseUnit()).isEqualTo(IngredientUnit.G);
        assertThat(price.source()).isEqualTo(source);
        assertThat(price.rawUnit()).isNull();
        assertThat(price.rawUnitSize()).isNull();
        assertThat(price.changeRate()).isNull();
        assertThat(price.changeDirection()).isNull();
        assertThat(priceService.estimateRecipeCost(List.of(수량(mapping, "20"))).totalCost())
                .isEqualByComparingTo("21");
        assertThat(priceHistoryRepository.findByMappingIdAndSurveyDate(mapping.getId(), TODAY)
                .orElseThrow().getPrice()).isEqualByComparingTo("10.49");
    }

    // aT의 같은 이력 비교값을 사용하고 반올림된 변동률과 방향이 일치하는지 확인
    @ParameterizedTest
    @CsvSource(textBlock = """
            1000.4, 1000, 0.0, UNCHANGED
            999.6, 1000, 0.0, UNCHANGED
            1000.5, 1000, 0.1, UP
            999.5, 1000, -0.1, DOWN
            1000, 800, 25.0, UP
            """)
    @DisplayName("aT 비교 가격과 반올림 후 변동 방향")
    void aT_비교_가격과_반올림_후_변동_방향(
            String current,
            String previous,
            BigDecimal expectedRate,
            PriceChangeDirection expectedDirection
    ) {
        PriceMapping mapping = 매핑(IngredientUnit.G, (short) 0, PriceSource.AT);
        이력(mapping, TODAY, current, "100", previous);
        entityManager.clear();

        IngredientPrice price = priceService.findPrices(List.of(mapping.getIngredient().getId()))
                .get(mapping.getIngredient().getId());

        assertThat(price.changeRate()).isEqualByComparingTo(expectedRate);
        assertThat(price.changeDirection()).isEqualTo(expectedDirection);
        assertThat(price.rawUnit()).isEqualTo("g");
        assertThat(price.rawUnitSize()).isEqualTo("100");
    }

    // 비교값이 없거나 양수가 아니면 가격 자체는 유지하고 변동 정보만 생략하는지 확인
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"0", "-1"})
    @DisplayName("aT 비교 자료 부재의 변동 정보 생략")
    void aT_비교_자료_부재의_변동_정보_생략(String previous) {
        PriceMapping mapping = 매핑(IngredientUnit.G, (short) 0, PriceSource.AT);
        이력(mapping, TODAY, "1000", "100", previous);
        entityManager.clear();

        IngredientPrice price = priceService.findPrices(List.of(mapping.getIngredient().getId()))
                .get(mapping.getIngredient().getId());

        assertThat(price.price()).isEqualByComparingTo("1000");
        assertThat(price.changeRate()).isNull();
        assertThat(price.changeDirection()).isNull();
    }

    // 오늘의 7일 전이나 다른 매핑 가격 대신 선택한 조사일의 7일 전 이력을 사용하는지 확인
    @Test
    @DisplayName("KAPE의 조사일 기준 정확한 비교 날짜 선택")
    void KAPE의_조사일_기준_정확한_비교_날짜_선택() {
        PriceMapping mapping = 매핑(IngredientUnit.G, (short) 0, PriceSource.KAPE);
        LocalDate surveyDate = TODAY.minusDays(2);
        이력(mapping, surveyDate, "1200", "100", null);
        이력(mapping, surveyDate.minusDays(7), "1000", "100.000", null);
        이력(mapping, TODAY.minusDays(7), "500", "100", null);
        이력(매핑(IngredientUnit.G, (short) 0, PriceSource.KAPE), surveyDate.minusDays(7), "200", "100", null);
        entityManager.clear();

        IngredientPrice price = priceService.findPrices(List.of(mapping.getIngredient().getId()))
                .get(mapping.getIngredient().getId());

        assertThat(price.surveyDate()).isEqualTo(surveyDate);
        assertThat(price.changeRate()).isEqualByComparingTo("20.0");
        assertThat(price.changeDirection()).isEqualTo(PriceChangeDirection.UP);
    }

    // 정확한 비교 날짜가 없으면 인접 날짜의 가격으로 대체하지 않는지 확인
    @Test
    @DisplayName("KAPE 비교 날짜 부재의 인접 날짜 대체 제외")
    void KAPE_비교_날짜_부재의_인접_날짜_대체_제외() {
        PriceMapping mapping = 매핑(IngredientUnit.G, (short) 0, PriceSource.KAPE);
        이력(mapping, TODAY, "1200", "100", null);
        이력(mapping, TODAY.minusDays(6), "1000", "100", null);
        이력(mapping, TODAY.minusDays(8), "900", "100", null);
        entityManager.clear();

        IngredientPrice price = priceService.findPrices(List.of(mapping.getIngredient().getId()))
                .get(mapping.getIngredient().getId());

        assertThat(price.changeRate()).isNull();
        assertThat(price.changeDirection()).isNull();
    }

    // 과거 이력의 규격이 현재와 다르면 같은 날짜여도 비교 가격에서 제외하는지 확인
    @ParameterizedTest
    @CsvSource({"50,G", "100,ML"})
    @DisplayName("KAPE 비교 가격의 다른 기준 수량과 단위 제외")
    void KAPE_비교_가격의_다른_기준_수량과_단위_제외(String quantity, IngredientUnit unit) {
        PriceMapping mapping = 매핑(IngredientUnit.G, (short) 0, PriceSource.KAPE);
        이력(mapping, TODAY, "1200", "100", null);
        PriceHistory comparison = 이력(mapping, TODAY.minusDays(7), "1000", quantity, null);
        // 단위가 다른 과거 자료는 테스트 행만 직접 구성하고 초기 데이터는 변경하지 않음
        jdbcTemplate.update("UPDATE price_histories SET base_unit = ? WHERE id = ?", unit.name(), comparison.getId());
        entityManager.clear();

        IngredientPrice price = priceService.findPrices(List.of(mapping.getIngredient().getId()))
                .get(mapping.getIngredient().getId());

        assertThat(price.changeRate()).isNull();
        assertThat(price.changeDirection()).isNull();
    }

    // 일부와 전체 가격 누락을 구분하고 누락 재료는 입력 순서로 반환하는지 확인
    @Test
    @DisplayName("전체 산정과 부분 산정 및 미산정의 계산 연결")
    void 전체_산정과_부분_산정_및_미산정의_계산_연결() {
        PriceMapping priced = 매핑(IngredientUnit.G, (short) 0, PriceSource.AT);
        PriceMapping expired = 매핑(IngredientUnit.G, (short) 0, PriceSource.AT);
        Ingredient missing = 매핑(IngredientUnit.G, (short) 0, PriceSource.AT).getIngredient();
        이력(priced, TODAY, "1000", "100", null);
        이력(expired, TODAY.minusDays(366), "1000", "100", null);
        IngredientAmount missingAmount = new IngredientAmount(missing.getId(), BigDecimal.TEN, IngredientUnit.G);
        entityManager.clear();

        CostEstimate complete = priceService.estimateRecipeCost(List.of(수량(priced, "10")));
        CostEstimate partial = priceService.estimateRecipeCost(List.of(
                수량(expired, "10"),
                missingAmount,
                수량(priced, "10")
        ));
        CostEstimate unavailable = priceService.estimateRecipeCost(List.of(missingAmount, 수량(expired, "10")));

        assertThat(complete.status()).isEqualTo(CostEstimationStatus.COMPLETE);
        assertThat(complete.totalCost()).isEqualByComparingTo("100");
        assertThat(partial.status()).isEqualTo(CostEstimationStatus.PARTIAL);
        assertThat(partial.totalCost()).isEqualByComparingTo("100");
        assertThat(partial.missingPriceIngredientIds())
                .containsExactly(expired.getIngredient().getId(), missing.getId());
        assertThat(unavailable.status()).isEqualTo(CostEstimationStatus.UNAVAILABLE);
        assertThat(unavailable.totalCost()).isEqualByComparingTo("0");
        assertThat(unavailable.missingPriceIngredientIds())
                .containsExactly(missing.getId(), expired.getIngredient().getId());
    }

    // 가격 없는 재료의 부족 수량 0은 누락에 포함하지 않고 양수 부족 수량만 계산하는지 확인
    @Test
    @DisplayName("부족 수량 0의 계산과 가격 누락 대상 제외")
    void 부족_수량_0의_계산과_가격_누락_대상_제외() {
        PriceMapping priced = 매핑(IngredientUnit.G, (short) 0, PriceSource.AT);
        Ingredient missing = 매핑(IngredientUnit.G, (short) 0, PriceSource.AT).getIngredient();
        이력(priced, TODAY, "1000", "100", null);
        IngredientAmount zero = new IngredientAmount(missing.getId(), BigDecimal.ZERO, IngredientUnit.G);
        entityManager.clear();

        CostEstimate allZero = priceService.estimateShortageCost(List.of(zero, 수량(priced, "0")));
        CostEstimate positive = priceService.estimateShortageCost(List.of(zero, 수량(priced, "10")));

        assertThat(allZero.status()).isEqualTo(CostEstimationStatus.COMPLETE);
        assertThat(allZero.totalCost()).isEqualByComparingTo("0");
        assertThat(allZero.missingPriceIngredientIds()).isEmpty();
        assertThat(positive.status()).isEqualTo(CostEstimationStatus.COMPLETE);
        assertThat(positive.totalCost()).isEqualByComparingTo("100");
        assertThat(positive.missingPriceIngredientIds()).isEmpty();
    }

    // 원본 목록이 비었을 때 가격 조회와 두 비용 계산의 정상 빈 결과 확인
    @Test
    @DisplayName("빈 입력의 가격 목록과 전체 산정된 0원")
    void 빈_입력의_가격_목록과_전체_산정된_0원() {
        assertThat(priceService.findPrices(List.of())).isEmpty();
        for (CostEstimate result : List.of(
                priceService.estimateRecipeCost(List.of()),
                priceService.estimateShortageCost(List.of())
        )) {
            assertThat(result.status()).isEqualTo(CostEstimationStatus.COMPLETE);
            assertThat(result.totalCost()).isEqualByComparingTo("0");
            assertThat(result.missingPriceIngredientIds()).isEmpty();
        }
    }

    // null 입력과 null 필드가 정상 빈 입력이나 가격 없음으로 처리되지 않는지 확인
    @Test
    @DisplayName("계산 입력과 필수 필드의 null 거부")
    void 계산_입력과_필수_필드의_null_거부() {
        assertThatThrownBy(() -> priceService.findPrices(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> priceService.findPrices(Arrays.asList(1L, null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> priceService.estimateRecipeCost(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> priceService.estimateShortageCost(null)).isInstanceOf(IllegalArgumentException.class);

        Ingredient ingredient = 재료(IngredientUnit.G, (short) 0);
        for (IngredientAmount amount : Arrays.asList(
                null,
                new IngredientAmount(null, BigDecimal.ONE, IngredientUnit.G),
                new IngredientAmount(ingredient.getId(), null, IngredientUnit.G),
                new IngredientAmount(ingredient.getId(), BigDecimal.ONE, null)
        )) {
            assertThatThrownBy(() -> priceService.estimateRecipeCost(Arrays.asList(amount)))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> priceService.estimateShortageCost(Arrays.asList(amount)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    // 존재하지 않는 재료를 유효한 재료의 가격 부재와 구분하는지 확인
    @Test
    @DisplayName("등록되지 않은 재료 ID의 조회와 계산 거부")
    void 등록되지_않은_재료_ID의_조회와_계산_거부() {
        IngredientAmount unknown = new IngredientAmount(Long.MAX_VALUE, BigDecimal.ONE, IngredientUnit.G);

        assertThatThrownBy(() -> priceService.findPrices(List.of(Long.MAX_VALUE)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> priceService.estimateRecipeCost(List.of(unknown)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> priceService.estimateShortageCost(List.of(unknown)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // Map에 비용을 담기 전에 중복 재료를 거부하며 수량 0도 중복 검사에서 제외하지 않는지 확인
    @Test
    @DisplayName("계산 입력의 중복 재료 ID 거부")
    void 계산_입력의_중복_재료_ID_거부() {
        Ingredient ingredient = 재료(IngredientUnit.G, (short) 0);
        IngredientAmount positive = new IngredientAmount(ingredient.getId(), BigDecimal.ONE, IngredientUnit.G);
        IngredientAmount zero = new IngredientAmount(ingredient.getId(), BigDecimal.ZERO, IngredientUnit.G);

        assertThatThrownBy(() -> priceService.estimateRecipeCost(List.of(positive, positive)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> priceService.estimateShortageCost(List.of(zero, positive)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 레시피 사용량 0과 음수, 부족 수량 음수의 거부 확인
    @Test
    @DisplayName("용도별 수량 범위 위반 거부")
    void 용도별_수량_범위_위반_거부() {
        PriceMapping mapping = 매핑(IngredientUnit.G, (short) 0, PriceSource.AT);

        assertThatThrownBy(() -> priceService.estimateRecipeCost(List.of(수량(mapping, "0"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> priceService.estimateRecipeCost(List.of(수량(mapping, "-1"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> priceService.estimateShortageCost(List.of(수량(mapping, "-1"))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 가격 이력이 없거나 부족 수량이 0이어도 재료와 다른 단위를 거부하는지 확인
    @Test
    @DisplayName("가격 이력 부재와 수량 0의 단위 불일치 거부")
    void 가격_이력_부재와_수량_0의_단위_불일치_거부() {
        Ingredient ingredient = 매핑(IngredientUnit.G, (short) 0, PriceSource.AT).getIngredient();

        assertThatThrownBy(() -> priceService.estimateRecipeCost(List.of(
                new IngredientAmount(ingredient.getId(), BigDecimal.ONE, IngredientUnit.ML)
        )))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> priceService.estimateShortageCost(List.of(
                new IngredientAmount(ingredient.getId(), BigDecimal.ZERO, IngredientUnit.ML)
        )))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 끝자리 0과 음수 scale은 허용하고 실제 소수 자릿수 초과만 거부하는지 확인
    @ParameterizedTest
    @CsvSource(textBlock = """
            0, 100.000, true
            0, 1.1, false
            1, 0.10, true
            1, 0.25, false
            """)
    @DisplayName("허용 소수 자릿수 검증과 끝자리 0 허용")
    void 허용_소수_자릿수_검증과_끝자리_0_허용(short decimalPlaces, String quantity, boolean allowed) {
        PriceMapping mapping = 매핑(IngredientUnit.PIECE, decimalPlaces, PriceSource.AT);
        이력(mapping, TODAY, "1000", "1", null);
        entityManager.clear();

        if (allowed) {
            assertThat(priceService.estimateRecipeCost(List.of(수량(mapping, quantity))).status())
                    .isEqualTo(CostEstimationStatus.COMPLETE);
            assertThat(priceService.estimateShortageCost(List.of(수량(mapping, quantity))).status())
                    .isEqualTo(CostEstimationStatus.COMPLETE);
        } else {
            assertThatThrownBy(() -> priceService.estimateRecipeCost(List.of(수량(mapping, quantity))))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> priceService.estimateShortageCost(List.of(수량(mapping, quantity))))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    // 기존 재료명과 표시 순서를 유지하는 독립된 테스트 재료 생성
    private Ingredient 재료(IngredientUnit unit, short decimalPlaces) {
        return ingredientRepository.saveAndFlush(new Ingredient(
                "가격조회테스트-" + UUID.randomUUID(),
                IngredientCategory.OTHER,
                unit,
                decimalPlaces,
                IngredientManagementType.QUANTITY,
                IngredientStorageMethod.REFRIGERATED,
                7,
                nextDisplayOrder++
        ));
    }

    // 초기 매핑과 구분되는 출처별 조건을 가진 테스트 매핑 생성
    private PriceMapping 매핑(IngredientUnit unit, short decimalPlaces, PriceSource source) {
        Ingredient ingredient = 재료(unit, decimalPlaces);
        PriceMapping mapping = switch (source) {
            case AT -> new PriceMapping(
                    ingredient,
                    source,
                    "01",
                    "200",
                    "242",
                    "04",
                    "04",
                    null,
                    null,
                    null
            );
            case KAPE -> new PriceMapping(
                    ingredient,
                    source,
                    null,
                    null,
                    null,
                    null,
                    null,
                    "4304",
                    "25",
                    "구분없음"
            );
            case REFERENCE_CSV, REFERENCE_SURVEY -> new PriceMapping(
                    ingredient,
                    source,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null
            );
        };
        return priceMappingRepository.saveAndFlush(mapping);
    }

    // 비교 날짜와 기준 수량을 직접 지정하는 테스트 가격 이력 저장
    private PriceHistory 이력(
            PriceMapping mapping,
            LocalDate surveyDate,
            String price,
            String baseQuantity,
            String weekAgoPrice
    ) {
        boolean reference = mapping.getSource() == PriceSource.REFERENCE_CSV
                || mapping.getSource() == PriceSource.REFERENCE_SURVEY;
        return priceHistoryRepository.saveAndFlush(
                new PriceHistory(
                        mapping,
                        surveyDate,
                        new BigDecimal(price),
                        new BigDecimal(baseQuantity),
                        mapping.getIngredient().getUnit(),
                        weekAgoPrice == null ? null : new BigDecimal(weekAgoPrice),
                        NOW,
                        "테스트 기준 제품",
                        reference ? "테스트 조사 자료" : null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        reference ? null : mapping.getIngredient().getUnit().getSymbol(),
                        reference ? null : baseQuantity
                )
        );
    }

    // 매핑의 재료 단위와 일치하는 계산 입력 생성
    private IngredientAmount 수량(PriceMapping mapping, String quantity) {
        return new IngredientAmount(
                mapping.getIngredient().getId(),
                new BigDecimal(quantity),
                mapping.getIngredient().getUnit()
        );
    }
}
