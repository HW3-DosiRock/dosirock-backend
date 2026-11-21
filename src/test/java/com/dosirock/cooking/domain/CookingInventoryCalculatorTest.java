package com.dosirock.cooking.domain;

import com.dosirock.cooking.domain.CookingInventoryCalculator.Requirement;
import com.dosirock.ingredient.domain.IngredientManagementType;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// Spring과 PostgreSQL 없이 하루 필요량 합산과 재료별 차감량 및 부족량 검증
class CookingInventoryCalculatorTest {

    // 하루 전체 필요량을 현재 보유량까지만 차감하고 나머지를 부족량으로 반환하는지 검증
    @ParameterizedTest
    @CsvSource({"0, 0, 200", "120, 120, 80", "200, 200, 0", "300, 200, 0"})
    @DisplayName("보유량 경계별 하루 차감량과 부족량")
    void 보유량_경계별_하루_차감량과_부족량(
            BigDecimal owned,
            BigDecimal deducted,
            BigDecimal shortage
    ) {
        var result = CookingInventoryCalculator.calculate(
                List.of(quantity(1L, "50"), quantity(1L, "150")),
                Map.of(1L, owned),
                Set.of()
        );

        assertThat(result).singleElement().satisfies(item -> {
            assertThat(item.ingredientId()).isEqualTo(1L);
            assertThat(item.managementType()).isEqualTo(IngredientManagementType.QUANTITY);
            assertThat(item.requiredQuantity()).isEqualByComparingTo("200");
            assertThat(item.deductedQuantity()).isEqualByComparingTo(deducted);
            assertThat(item.shortageQuantity()).isEqualByComparingTo(shortage);
            assertThat(item.deductedQuantity().add(item.shortageQuantity()))
                    .isEqualByComparingTo(item.requiredQuantity());
        });
    }

    // 국과 요리의 김치, 상비 반찬 김치 사용량을 합산해 같은 재고를 중복 적용하지 않는지 검증
    @Test
    @DisplayName("국과 조리 요리 및 상비 반찬의 같은 재료 합산")
    void 국과_조리_요리_및_상비_반찬의_같은_재료_합산() {
        var result = CookingInventoryCalculator.calculate(
                List.of(
                        quantity(1L, "50"),
                        quantity(2L, "100"),
                        quantity(1L, "80"),
                        quantity(1L, "30")
                ),
                Map.of(1L, new BigDecimal("120"), 2L, new BigDecimal("100")),
                Set.of()
        );

        assertThat(result).hasSize(2);
        assertThat(result.get(0).requiredQuantity()).isEqualByComparingTo("160");
        assertThat(result.get(0).deductedQuantity()).isEqualByComparingTo("120");
        assertThat(result.get(0).shortageQuantity()).isEqualByComparingTo("40");
        assertThat(result.get(1).deductedQuantity()).isEqualByComparingTo("100");
        assertThat(result.get(1).shortageQuantity()).isZero();
    }

    // 필요량이 없는 재료의 재고를 사용하지 않고 미등록 재료의 부족량 전체 반환 검증
    @Test
    @DisplayName("미등록 재료와 다른 재료 재고의 독립 처리")
    void 미등록_재료와_다른_재료_재고의_독립_처리() {
        var result = CookingInventoryCalculator.calculate(
                List.of(quantity(1L, "150")),
                Map.of(2L, new BigDecimal("200")),
                Set.of()
        );

        assertThat(result).singleElement().satisfies(item -> {
            assertThat(item.ingredientId()).isEqualTo(1L);
            assertThat(item.deductedQuantity()).isZero();
            assertThat(item.shortageQuantity()).isEqualByComparingTo("150");
        });
    }

    // 기본 재료는 수량 Map과 무관하게 보유 여부만 적용하고 차감하지 않는지 검증
    @ParameterizedTest
    @CsvSource({"true, 0", "false, 5"})
    @DisplayName("기본 재료의 반복 사용과 보유 여부별 부족량")
    void 기본_재료의_반복_사용과_보유_여부별_부족량(boolean present, BigDecimal shortage) {
        var result = CookingInventoryCalculator.calculate(
                List.of(presence(1L, "2"), presence(1L, "3")),
                Map.of(1L, new BigDecimal("100")),
                present ? Set.of(1L) : Set.of()
        );

        assertThat(result).singleElement().satisfies(item -> {
            assertThat(item.managementType()).isEqualTo(IngredientManagementType.PRESENCE);
            assertThat(item.requiredQuantity()).isEqualByComparingTo("5");
            assertThat(item.deductedQuantity()).isZero();
            assertThat(item.shortageQuantity()).isEqualByComparingTo(shortage);
        });
    }

    // 소수 수량 합산과 차감에서 중간 반올림이나 정수 변환이 없는지 검증
    @Test
    @DisplayName("소수 필요량 합산과 차감량 및 부족량의 정밀도 유지")
    void 소수_필요량_합산과_차감량_및_부족량의_정밀도_유지() {
        var result = CookingInventoryCalculator.calculate(
                List.of(quantity(1L, "0.1"), quantity(1L, "0.2")),
                Map.of(1L, new BigDecimal("0.2")),
                Set.of()
        );

        assertThat(result).singleElement().satisfies(item -> {
            assertThat(item.requiredQuantity()).isEqualByComparingTo("0.3");
            assertThat(item.deductedQuantity()).isEqualByComparingTo("0.2");
            assertThat(item.shortageQuantity()).isEqualByComparingTo("0.1");
        });
    }

    // 개별 메뉴의 정상 필요량 합계에 단건 필요량 상한을 다시 적용하지 않는지 검증
    @Test
    @DisplayName("합산 필요량의 단건 상한 미적용")
    void 합산_필요량의_단건_상한_미적용() {
        var result = CookingInventoryCalculator.calculate(
                List.of(quantity(1L, "60000"), quantity(1L, "60000")),
                Map.of(1L, new BigDecimal("99999")),
                Set.of()
        );

        assertThat(result).singleElement().satisfies(item -> {
            assertThat(item.requiredQuantity()).isEqualByComparingTo("120000");
            assertThat(item.deductedQuantity()).isEqualByComparingTo("99999");
            assertThat(item.shortageQuantity()).isEqualByComparingTo("20001");
        });
    }

    // 섞여 전달된 재료는 첫 등장 순서를 유지하고 같은 재료의 결과는 한 건만 반환하는지 검증
    @Test
    @DisplayName("재료별 첫 등장 순서 유지와 단일 결과 반환")
    void 재료별_첫_등장_순서_유지와_단일_결과_반환() {
        var result = CookingInventoryCalculator.calculate(
                List.of(
                        quantity(3L, "10"),
                        presence(1L, "2"),
                        quantity(2L, "20"),
                        quantity(3L, "5")
                ),
                Map.of(),
                Set.of()
        );

        assertThat(result).extracting(CookingInventoryCalculator.Deduction::ingredientId)
                .containsExactly(3L, 1L, 2L);
        assertThat(result.get(0).requiredQuantity()).isEqualByComparingTo("15");
    }

    // 계산 중 입력을 변경하지 않고 결과 목록도 외부에서 변경할 수 없는지 검증
    @Test
    @DisplayName("필요량과 재고 및 보유 상태 유지와 결과 목록 변경 거부")
    void 필요량과_재고_및_보유_상태_유지와_결과_목록_변경_거부() {
        var requirements = new ArrayList<>(List.of(quantity(1L, "150"), presence(2L, "2")));
        var inventory = new HashMap<>(Map.of(1L, new BigDecimal("100")));
        var basic = new HashSet<>(Set.of(2L));
        var result = CookingInventoryCalculator.calculate(requirements, inventory, basic);

        assertThat(requirements).containsExactly(quantity(1L, "150"), presence(2L, "2"));
        assertThat(inventory).containsExactlyEntriesOf(Map.of(1L, new BigDecimal("100")));
        assertThat(basic).containsExactly(2L);
        assertThatThrownBy(result::clear).isInstanceOf(UnsupportedOperationException.class);

        requirements.clear();
        inventory.clear();
        basic.clear();
        assertThat(result).hasSize(2);
        assertThat(result.get(0).deductedQuantity()).isEqualByComparingTo("100");
        assertThat(result.get(1).shortageQuantity()).isZero();
    }

    // 하루 필요량이 없으면 재고를 사용하지 않고 빈 결과 반환 검증
    @Test
    @DisplayName("빈 하루 필요량의 빈 결과 반환")
    void 빈_하루_필요량의_빈_결과_반환() {
        assertThat(CookingInventoryCalculator.calculate(
                List.of(),
                Map.of(1L, BigDecimal.ONE),
                Set.of(2L)
        )).isEmpty();
    }

    // 같은 ID의 서로 다른 관리 방식이 어떤 순서로 들어와도 모호한 합산 거부 검증
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("동일 재료 ID의 관리 방식 불일치 거부")
    void 동일_재료_ID의_관리_방식_불일치_거부(boolean quantityFirst) {
        var requirements = quantityFirst
                ? List.of(quantity(1L, "1"), presence(1L, "2"))
                : List.of(presence(1L, "2"), quantity(1L, "1"));

        assertThatThrownBy(() -> CookingInventoryCalculator.calculate(requirements, Map.of(), Set.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("관리 방식");
    }

    // 합산 목록과 재고, 기본 재료 목록 자체의 누락 거부 검증
    @ParameterizedTest
    @ValueSource(strings = {"requirements", "inventory", "basic"})
    @DisplayName("필요량과 재고 및 보유 기본 재료 목록 누락 거부")
    void 필요량과_재고_및_보유_기본_재료_목록_누락_거부(String field) {
        assertThatThrownBy(() -> CookingInventoryCalculator.calculate(
                field.equals("requirements") ? null : List.of(),
                field.equals("inventory") ? null : Map.of(),
                field.equals("basic") ? null : Set.of()
        )).isInstanceOf(NullPointerException.class);
    }

    // 필요량 목록의 null 항목을 계산에서 조용히 제외하지 않는지 검증
    @Test
    @DisplayName("필요량 목록의 null 항목 거부")
    void 필요량_목록의_null_항목_거부() {
        assertThatThrownBy(() -> CookingInventoryCalculator.calculate(
                Arrays.asList(quantity(1L, "1"), null),
                Map.of(),
                Set.of()
        )).isInstanceOf(IllegalArgumentException.class);
    }

    // 필요량 record의 양수 식별자와 필수 관리 방식, 양수 수량 검증
    @ParameterizedTest
    @ValueSource(strings = {
            "nullId", "zeroId", "negativeId", "type",
            "nullQuantity", "zeroQuantity", "negativeQuantity"
    })
    @DisplayName("잘못된 필요량 식별자와 관리 방식 및 수량 거부")
    void 잘못된_필요량_식별자와_관리_방식_및_수량_거부(String field) {
        Long id = switch (field) {
            case "nullId" -> null;
            case "zeroId" -> 0L;
            case "negativeId" -> -1L;
            default -> 1L;
        };
        BigDecimal quantity = switch (field) {
            case "nullQuantity" -> null;
            case "zeroQuantity" -> BigDecimal.ZERO;
            case "negativeQuantity" -> BigDecimal.ONE.negate();
            default -> BigDecimal.ONE;
        };

        assertThatThrownBy(() -> new Requirement(
                id,
                field.equals("type") ? null : IngredientManagementType.QUANTITY,
                quantity
        )).isInstanceOf(IllegalArgumentException.class);
    }

    // 재고 Map의 누락 또는 음수 값을 계산 전에 거부하는지 검증
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"-1"})
    @DisplayName("수량 재고의 null과 음수 보유량 거부")
    void 수량_재고의_null과_음수_보유량_거부(BigDecimal quantity) {
        Map<Long, BigDecimal> inventory = new HashMap<>();
        inventory.put(1L, quantity);

        assertThatThrownBy(() -> CookingInventoryCalculator.calculate(List.of(), inventory, Set.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 재고와 기본 재료 입력 모두 양수 재료 식별자만 허용하는지 검증
    @ParameterizedTest
    @NullSource
    @ValueSource(longs = {0, -1})
    @DisplayName("재고와 보유 기본 재료의 잘못된 식별자 거부")
    void 재고와_보유_기본_재료의_잘못된_식별자_거부(Long id) {
        Map<Long, BigDecimal> inventory = new HashMap<>();
        inventory.put(id, BigDecimal.ONE);
        Set<Long> basic = new HashSet<>();
        basic.add(id);

        assertThatThrownBy(() -> CookingInventoryCalculator.calculate(List.of(), inventory, Set.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CookingInventoryCalculator.calculate(List.of(), Map.of(), basic))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 수량 관리 재료의 필요량 입력 생성
    private Requirement quantity(Long id, String quantity) {
        return new Requirement(id, IngredientManagementType.QUANTITY, new BigDecimal(quantity));
    }

    // 보유 여부로 관리하는 기본 재료의 필요량 입력 생성
    private Requirement presence(Long id, String quantity) {
        return new Requirement(id, IngredientManagementType.PRESENCE, new BigDecimal(quantity));
    }
}
