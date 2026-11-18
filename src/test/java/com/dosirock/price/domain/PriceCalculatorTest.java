package com.dosirock.price.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

// DB 없이 사용분 비용과 반올림, 산정 상태 및 가격 누락 입력 계약 검증
class PriceCalculatorTest {

    // 소수 원본 가격과 개 단위 소수 사용량의 비용 유지 확인
    @ParameterizedTest
    @CsvSource(textBlock = """
            11635.484, 1000, 100, 1163.5484
            8810, 100, 1, 88.1
            1690, 1, 0.5, 845
            """)
    @DisplayName("원본 소수 가격과 사용 수량의 비용 계산")
    void 원본_소수_가격과_사용_수량의_비용_계산(
            BigDecimal price,
            BigDecimal baseQuantity,
            BigDecimal quantity,
            BigDecimal expected
    ) {
        assertThat(PriceCalculator.calculateCost(price, baseQuantity, quantity))
                .isEqualByComparingTo(expected);
    }

    // 순환소수 나눗셈의 계산 정밀도와 최종 원 단위 반올림 확인
    @Test
    @DisplayName("순환소수 비용의 정밀도 유지와 최종 반올림")
    void 순환소수_비용의_정밀도_유지와_최종_반올림() {
        BigDecimal cost = PriceCalculator.calculateCost(
                new BigDecimal("5035"),
                new BigDecimal("600"),
                new BigDecimal("150")
        );

        assertThat(cost).isCloseTo(new BigDecimal("1258.75"), within(new BigDecimal("1E-28")));
        assertThat(PriceCalculator.estimate(Map.of(1L, cost), List.of()).totalCost())
                .isEqualByComparingTo("1259");
    }

    // 개별 비용을 반올림하지 않고 합산한 뒤 한 번만 반올림하는지 확인
    @Test
    @DisplayName("재료별 중간 반올림 방지와 전체 비용 산정")
    void 재료별_중간_반올림_방지와_전체_비용_산정() {
        BigDecimal cost = PriceCalculator.calculateCost(
                new BigDecimal("4"),
                new BigDecimal("10"),
                BigDecimal.ONE
        );
        CostEstimate result = PriceCalculator.estimate(Map.of(1L, cost, 2L, cost), List.of());

        assertThat(cost).isEqualByComparingTo("0.4");
        assertThat(result.totalCost()).isEqualByComparingTo("1").hasScaleOf(0);
        assertThat(result.status()).isEqualTo(CostEstimationStatus.COMPLETE);
        assertThat(result.missingPriceIngredientIds()).isEmpty();
    }

    // 원 단위 반올림의 경계 아래 값과 경계값 확인
    @ParameterizedTest
    @CsvSource({"12.49, 12", "12.50, 13"})
    @DisplayName("최종 비용의 HALF_UP 반올림 경계")
    void 최종_비용의_HALF_UP_반올림_경계(BigDecimal cost, BigDecimal expected) {
        assertThat(PriceCalculator.estimate(Map.of(1L, cost), List.of()).totalCost())
                .isEqualByComparingTo(expected);
    }

    // 알려진 비용만 합산하고 누락 목록은 전달한 순서로 유지하는지 확인
    @Test
    @DisplayName("가격 일부 누락의 부분 산정과 누락 순서 유지")
    void 가격_일부_누락의_부분_산정과_누락_순서_유지() {
        CostEstimate result = PriceCalculator.estimate(
                Map.of(1L, new BigDecimal("12.5")),
                List.of(9L, 3L)
        );

        assertThat(result.totalCost()).isEqualByComparingTo("13");
        assertThat(result.status()).isEqualTo(CostEstimationStatus.PARTIAL);
        assertThat(result.missingPriceIngredientIds()).containsExactly(9L, 3L);
    }

    // 모든 대상의 가격이 없는 경우 합계 0과 미산정 상태 확인
    @Test
    @DisplayName("가격 전체 누락의 미산정과 합계 0")
    void 가격_전체_누락의_미산정과_합계_0() {
        CostEstimate result = PriceCalculator.estimate(Map.of(), List.of(9L, 3L));

        assertThat(result.totalCost()).isEqualByComparingTo("0");
        assertThat(result.status()).isEqualTo(CostEstimationStatus.UNAVAILABLE);
        assertThat(result.missingPriceIngredientIds()).containsExactly(9L, 3L);
    }

    // 계산 대상이 없는 정상 0원을 가격 부재에 따른 미산정과 구분하는지 확인
    @Test
    @DisplayName("빈 계산 대상의 전체 산정된 0원")
    void 빈_계산_대상의_전체_산정된_0원() {
        CostEstimate result = PriceCalculator.estimate(Map.of(), List.of());

        assertThat(result.totalCost()).isEqualByComparingTo("0");
        assertThat(result.status()).isEqualTo(CostEstimationStatus.COMPLETE);
        assertThat(result.missingPriceIngredientIds()).isEmpty();
    }

    // 알려진 양수 비용이 0원으로 반올림돼도 미산정으로 바뀌지 않는지 확인
    @Test
    @DisplayName("0원으로 반올림된 비용의 전체 산정 유지")
    void 소액_비용의_0원_반올림과_전체_산정_유지() {
        CostEstimate result = PriceCalculator.estimate(Map.of(1L, new BigDecimal("0.4")), List.of());

        assertThat(result.totalCost()).isEqualByComparingTo("0");
        assertThat(result.status()).isEqualTo(CostEstimationStatus.COMPLETE);
    }

    // 원본 목록 변경 후 결과 유지와 결과 목록의 직접 변경 거부 확인
    @Test
    @DisplayName("가격 누락 결과 목록의 불변성")
    void 가격_누락_결과_목록의_불변성() {
        List<Long> missingIds = new ArrayList<>(List.of(9L, 3L));
        CostEstimate result = PriceCalculator.estimate(Map.of(), missingIds);
        missingIds.clear();

        assertThat(result.missingPriceIngredientIds()).containsExactly(9L, 3L);
        assertThatThrownBy(() -> result.missingPriceIngredientIds().add(7L))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    // 가격과 기준 수량, 사용 수량의 누락 및 양수가 아닌 입력 거부 확인
    @ParameterizedTest
    @CsvSource(nullValues = "NULL", textBlock = """
            NULL, 100, 1
            0, 100, 1
            -1, 100, 1
            1000, NULL, 1
            1000, 0, 1
            1000, -1, 1
            1000, 100, NULL
            1000, 100, 0
            1000, 100, -1
            """)
    @DisplayName("비용 계산의 필수값 누락과 양수 조건 위반 거부")
    void 비용_계산의_필수값_누락과_양수_조건_위반_거부(
            BigDecimal price,
            BigDecimal baseQuantity,
            BigDecimal quantity
    ) {
        assertThatThrownBy(() -> PriceCalculator.calculateCost(price, baseQuantity, quantity))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 합산 입력의 null 비용과 음수 비용 거부 확인
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "-0.1")
    @DisplayName("합산 대상의 null 비용과 음수 비용 거부")
    void 합산_대상의_null_비용과_음수_비용_거부(BigDecimal cost) {
        Map<Long, BigDecimal> costs = new HashMap<>();
        costs.put(1L, cost);

        assertThatThrownBy(() -> PriceCalculator.estimate(costs, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 비용 Map과 가격 누락 목록에 포함된 null 재료 ID 거부 확인
    @Test
    @DisplayName("합산 입력의 null 재료 ID 거부")
    void 합산_입력의_null_재료_ID_거부() {
        Map<Long, BigDecimal> costs = new HashMap<>();
        costs.put(null, BigDecimal.ONE);

        assertThatThrownBy(() -> PriceCalculator.estimate(costs, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PriceCalculator.estimate(Map.of(), Arrays.asList(1L, null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 중복 누락 ID와 양쪽 입력에 동시에 존재하는 ID 거부 확인
    @Test
    @DisplayName("가격 누락 재료의 중복과 계산된 재료와의 중첩 거부")
    void 가격_누락_재료의_중복과_계산된_재료와의_중첩_거부() {
        assertThatThrownBy(() -> PriceCalculator.estimate(Map.of(), List.of(1L, 1L)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PriceCalculator.estimate(Map.of(1L, BigDecimal.ONE), List.of(1L)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 변동률과 방향 판정에 사용할 값의 소수점 첫째 자리 반올림 확인
    @ParameterizedTest
    @CsvSource(textBlock = """
            1070, 1000, 7.0
            930, 1000, -7.0
            1000, 1000, 0.0
            1000.4, 1000, 0.0
            999.6, 1000, 0.0
            1000.5, 1000, 0.1
            999.5, 1000, -0.1
            """)
    @DisplayName("변동률의 소수점 첫째 자리 HALF_UP 반올림")
    void 변동률의_소수점_첫째_자리_HALF_UP_반올림(
            BigDecimal price,
            BigDecimal weekAgoPrice,
            BigDecimal expected
    ) {
        assertThat(PriceCalculator.calculateChangeRate(price, weekAgoPrice))
                .isEqualByComparingTo(expected)
                .hasScaleOf(1);
    }

    // 비교 가격이 없거나 양수가 아니면 변동률 미제공 확인
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"0", "-1"})
    @DisplayName("비교 가격 부재와 0 이하 가격의 변동률 미제공")
    void 비교_가격_부재와_0_이하_가격의_변동률_미제공(BigDecimal weekAgoPrice) {
        assertThat(PriceCalculator.calculateChangeRate(BigDecimal.TEN, weekAgoPrice)).isNull();
    }

    // 현재 가격 누락과 양수가 아닌 값의 변동률 계산 거부 확인
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"0", "-1"})
    @DisplayName("변동률 계산의 현재 가격 누락과 양수 조건 위반 거부")
    void 변동률_계산의_현재_가격_누락과_양수_조건_위반_거부(BigDecimal price) {
        assertThatThrownBy(() -> PriceCalculator.calculateChangeRate(price, BigDecimal.TEN))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
