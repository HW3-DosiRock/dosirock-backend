package com.dosirock.recipe.domain;

import com.dosirock.ingredient.domain.IngredientCategory;
import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.mealplan.domain.MealPlanShortageCalculator;
import com.dosirock.recipe.domain.RecipeIngredientCalculator.Requirement;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// Spring과 DB 없이 메뉴별 재고 배분과 주간 부족량 계산의 일치 검증
class RecipeIngredientCalculatorTest {

    // 앞선 필요량을 배분한 뒤 선택 메뉴에 사용할 수 있는 양과 부족량 확인
    @ParameterizedTest
    @CsvSource({"0,0,120", "149,0,120", "150,0,120", "200,50,70", "270,120,0", "300,120,0"})
    @DisplayName("보유량 경계별 메뉴 사용 가능량과 부족량")
    void 보유량_경계별_메뉴_사용_가능량과_부족량(
            BigDecimal owned,
            BigDecimal available,
            BigDecimal shortage
    ) {
        var result = RecipeIngredientCalculator.calculate(
                List.of(quantity(1L, "150")),
                List.of(quantity(1L, "120")),
                Map.of(1L, owned),
                Set.of()
        );

        assertThat(result).singleElement().satisfies(item -> {
            assertThat(item.ingredientId()).isEqualTo(1L);
            assertThat(item.requiredQuantity()).isEqualByComparingTo("120");
            assertThat(item.availableQuantity()).isEqualByComparingTo(available);
            assertThat(item.shortageQuantity()).isEqualByComparingTo(shortage);
        });
    }

    // 앞선 여러 구성의 필요량 합계가 보유량을 넘더라도 음수 배분과 과도한 부족량 방지
    @Test
    @DisplayName("앞선 사용량 초과 시 사용 가능량의 0 하한")
    void 앞선_사용량_초과_시_사용_가능량의_0_하한() {
        var result = RecipeIngredientCalculator.calculate(
                List.of(quantity(1L, "150"), quantity(1L, "120")),
                List.of(quantity(1L, "100")),
                Map.of(1L, new BigDecimal("200")),
                Set.of()
        );

        assertThat(result).singleElement().satisfies(item -> {
            assertThat(item.availableQuantity()).isEqualByComparingTo("0");
            assertThat(item.shortageQuantity()).isEqualByComparingTo("100");
        });
    }

    // 등록하지 않은 재료는 보유량 0으로 취급하고 다른 재료의 재고는 사용하지 않는지 검증
    @Test
    @DisplayName("미등록 재료와 다른 재료 재고의 독립 처리")
    void 미등록_재료와_다른_재료_재고의_독립_처리() {
        var result = RecipeIngredientCalculator.calculate(
                List.of(quantity(2L, "30")),
                List.of(quantity(1L, "100")),
                Map.of(2L, new BigDecimal("200")),
                Set.of()
        );

        assertThat(result).singleElement().satisfies(item -> {
            assertThat(item.availableQuantity()).isEqualByComparingTo("0");
            assertThat(item.shortageQuantity()).isEqualByComparingTo("100");
        });
    }

    // 기본 재료는 앞선 사용량과 수량 Map 대신 보유 여부만 적용하는지 확인
    @ParameterizedTest
    @CsvSource({"true,15,0", "false,0,15"})
    @DisplayName("기본 재료의 반복 사용과 보유 여부별 부족량")
    void 기본_재료의_반복_사용과_보유_여부별_부족량(
            boolean present,
            BigDecimal available,
            BigDecimal shortage
    ) {
        var result = RecipeIngredientCalculator.calculate(
                List.of(presence(1L, "1000")),
                List.of(presence(1L, "15")),
                Map.of(1L, new BigDecimal("100")),
                present ? Set.of(1L) : Set.of()
        );

        assertThat(result).singleElement().satisfies(item -> {
            assertThat(item.requiredQuantity()).isEqualByComparingTo("15");
            assertThat(item.availableQuantity()).isEqualByComparingTo(available);
            assertThat(item.shortageQuantity()).isEqualByComparingTo(shortage);
        });
    }

    // 소수 수량을 반올림하지 않고 메뉴의 재료 순서와 필요량을 유지하는지 확인
    @Test
    @DisplayName("소수 수량의 정확한 배분과 메뉴 재료 순서 유지")
    void 소수_수량의_정확한_배분과_메뉴_재료_순서_유지() {
        var result = RecipeIngredientCalculator.calculate(
                List.of(quantity(1L, "0.2")),
                List.of(presence(2L, "5"), quantity(1L, "0.4")),
                Map.of(1L, new BigDecimal("0.5")),
                Set.of(2L)
        );

        assertThat(result).extracting(item -> item.ingredientId()).containsExactly(2L, 1L);
        assertThat(result.get(0).availableQuantity()).isEqualByComparingTo("5");
        assertThat(result.get(1).requiredQuantity()).isEqualByComparingTo("0.4");
        assertThat(result.get(1).availableQuantity()).isEqualByComparingTo("0.3");
        assertThat(result.get(1).shortageQuantity()).isEqualByComparingTo("0.1");
    }

    // 국과 조리 요리 및 상비 반찬을 차례로 배분한 부족량 합계가 주간 계산과 같은지 검증
    @ParameterizedTest
    @ValueSource(strings = {"0", "150", "250", "400", "500"})
    @DisplayName("상비 반찬을 포함한 배분 결과와 주간 부족량의 일치")
    void 상비_반찬을_포함한_배분_결과와_주간_부족량의_일치(BigDecimal owned) {
        // 월요일 국과 요리 및 상비 반찬, 이후 요일 구성의 표시 순서
        var portions = List.of(
                List.of(quantity(1L, "100"), presence(3L, "10")),
                List.of(quantity(1L, "100"), presence(4L, "3")),
                List.of(quantity(2L, "30")),
                List.of(quantity(1L, "120"), presence(3L, "5"), presence(4L, "2")),
                List.of(quantity(2L, "20")),
                List.of(quantity(1L, "80"), quantity(2L, "40"))
        );
        Map<Long, BigDecimal> inventory = Map.of(1L, owned, 2L, new BigDecimal("50"));
        Set<Long> present = Set.of(3L);
        List<Requirement> preceding = new ArrayList<>();
        List<MealPlanShortageCalculator.Requirement> weeklyRequirements = new ArrayList<>();
        Map<Long, BigDecimal> allocatedShortages = new HashMap<>();

        for (var portion : portions) {
            // 원래 재고에서 각 구성의 앞선 사용량을 반영하고 양수 부족분만 합산
            for (var item : RecipeIngredientCalculator.calculate(preceding, portion, inventory, present)) {
                if (item.shortageQuantity().signum() > 0) {
                    allocatedShortages.merge(item.ingredientId(), item.shortageQuantity(), BigDecimal::add);
                }
            }
            preceding.addAll(portion);
            // 부족량만 비교하므로 분류와 표시 순번은 테스트용 값 사용
            for (var requirement : portion) {
                weeklyRequirements.add(new MealPlanShortageCalculator.Requirement(
                        requirement.ingredientId(),
                        requirement.managementType() == IngredientManagementType.PRESENCE
                                ? IngredientCategory.BASIC : IngredientCategory.OTHER,
                        (short) requirement.ingredientId().longValue(),
                        requirement.managementType(),
                        requirement.requiredQuantity(),
                        "구성 " + weeklyRequirements.size()
                ));
            }
        }

        var weeklyShortages = MealPlanShortageCalculator.calculate(weeklyRequirements, inventory, present);
        assertThat(allocatedShortages.keySet()).containsExactlyInAnyOrderElementsOf(
                weeklyShortages.stream().map(item -> item.ingredientId()).toList()
        );
        for (var item : weeklyShortages) {
            assertThat(allocatedShortages.get(item.ingredientId())).isEqualByComparingTo(item.shortageQuantity());
        }
    }

    // 실제 재고와 입력 목록을 그대로 두고 결과 목록의 직접 변경을 막는지 확인
    @Test
    @DisplayName("입력 재고와 필요량 미변경 및 결과 목록 변경 거부")
    void 입력_재고와_필요량_미변경_및_결과_목록_변경_거부() {
        var preceding = new ArrayList<>(List.of(quantity(1L, "150")));
        var menu = new ArrayList<>(List.of(quantity(1L, "120"), presence(2L, "5")));
        var inventory = new HashMap<>(Map.of(1L, new BigDecimal("200")));
        var present = new HashSet<>(Set.of(2L));
        var originalPreceding = List.copyOf(preceding);
        var originalMenu = List.copyOf(menu);
        var originalInventory = Map.copyOf(inventory);
        var originalPresent = Set.copyOf(present);

        var result = RecipeIngredientCalculator.calculate(preceding, menu, inventory, present);

        assertThat(preceding).isEqualTo(originalPreceding);
        assertThat(menu).isEqualTo(originalMenu);
        assertThat(inventory).isEqualTo(originalInventory);
        assertThat(present).isEqualTo(originalPresent);
        assertThatThrownBy(() -> result.add(result.get(0))).isInstanceOf(UnsupportedOperationException.class);
    }

    // 선택 메뉴의 필요량이 없으면 빈 결과 반환
    @Test
    @DisplayName("빈 메뉴 필요량의 빈 결과 반환")
    void 빈_메뉴_필요량의_빈_결과_반환() {
        assertThat(RecipeIngredientCalculator.calculate(List.of(), List.of(), Map.of(), Set.of())).isEmpty();
    }

    // 0과 음수 필요량의 생성 거부 검증
    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "-0.1"})
    @DisplayName("양수가 아닌 재료 필요량 거부")
    void 양수가_아닌_재료_필요량_거부(BigDecimal quantity) {
        assertThatThrownBy(() -> new Requirement(1L, IngredientManagementType.QUANTITY, quantity))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 없는 ID와 양수가 아닌 ID로 재료를 배분하지 않도록 확인
    @ParameterizedTest
    @NullSource
    @ValueSource(longs = {0, -1})
    @DisplayName("누락되거나 양수가 아닌 재료 ID 거부")
    void 누락되거나_양수가_아닌_재료_ID_거부(Long ingredientId) {
        assertThatThrownBy(() -> quantity(ingredientId, "1")).isInstanceOf(IllegalArgumentException.class);
    }

    // 필수 관리 방식과 수량 누락은 계산 전에 거부
    @Test
    @DisplayName("재료 관리 방식과 필요량 누락 거부")
    void 재료_관리_방식과_필요량_누락_거부() {
        assertThatThrownBy(() -> new Requirement(1L, null, BigDecimal.ONE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Requirement(1L, IngredientManagementType.QUANTITY, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 빈 목록과 구분해 누락된 필수 입력은 거부
    @Test
    @DisplayName("필수 입력 목록과 재고 누락 거부")
    void 필수_입력_목록과_재고_누락_거부() {
        assertThatThrownBy(() -> RecipeIngredientCalculator.calculate(
                null,
                List.of(),
                Map.of(),
                Set.of()
        )).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> RecipeIngredientCalculator.calculate(
                List.of(),
                null,
                Map.of(),
                Set.of()
        )).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> RecipeIngredientCalculator.calculate(
                List.of(),
                List.of(),
                null,
                Set.of()
        )).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> RecipeIngredientCalculator.calculate(
                List.of(),
                List.of(),
                Map.of(),
                null
        )).isInstanceOf(NullPointerException.class);
    }

    // 목록 안의 null 항목과 선택 메뉴의 같은 재료 중복은 거부
    @Test
    @DisplayName("필요량 항목 누락과 메뉴 재료 중복 거부")
    void 필요량_항목_누락과_메뉴_재료_중복_거부() {
        assertThatThrownBy(() -> RecipeIngredientCalculator.calculate(
                Collections.singletonList(null),
                List.of(),
                Map.of(),
                Set.of()
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RecipeIngredientCalculator.calculate(
                List.of(),
                Collections.singletonList(null),
                Map.of(),
                Set.of()
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RecipeIngredientCalculator.calculate(
                List.of(),
                List.of(quantity(1L, "1"), quantity(1L, "2")),
                Map.of(),
                Set.of()
        )).isInstanceOf(IllegalArgumentException.class);
    }

    // 음수와 null 보유량, 누락되거나 양수가 아닌 재료 ID의 거부
    @Test
    @DisplayName("잘못된 수량 재고 항목 거부")
    void 잘못된_수량_재고_항목_거부() {
        List<Map<Long, BigDecimal>> invalidStocks = List.of(
                Map.of(1L, new BigDecimal("-1")),
                Collections.singletonMap(1L, null),
                Collections.singletonMap(null, BigDecimal.ONE),
                Map.of(0L, BigDecimal.ONE)
        );

        for (var inventory : invalidStocks) {
            assertThatThrownBy(() -> RecipeIngredientCalculator.calculate(
                    List.of(),
                    List.of(),
                    inventory,
                    Set.of()
            )).isInstanceOf(IllegalArgumentException.class);
        }
    }

    // 기본 재료 보유 목록의 null과 양수가 아닌 ID 거부
    @ParameterizedTest
    @NullSource
    @ValueSource(longs = {0, -1})
    @DisplayName("잘못된 보유 기본 재료 ID 거부")
    void 잘못된_보유_기본_재료_ID_거부(Long ingredientId) {
        assertThatThrownBy(() -> RecipeIngredientCalculator.calculate(
                List.of(),
                List.of(),
                Map.of(),
                Collections.singleton(ingredientId)
        )).isInstanceOf(IllegalArgumentException.class);
    }

    // 수량 관리 재료의 고정 필요량 생성
    private Requirement quantity(Long ingredientId, String quantity) {
        return new Requirement(ingredientId, IngredientManagementType.QUANTITY, new BigDecimal(quantity));
    }

    // 보유 여부 관리 재료의 고정 필요량 생성
    private Requirement presence(Long ingredientId, String quantity) {
        return new Requirement(ingredientId, IngredientManagementType.PRESENCE, new BigDecimal(quantity));
    }
}
