package com.dosirock.mealplan.domain;

import com.dosirock.ingredient.domain.IngredientCategory;
import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.mealplan.domain.MealPlanShortageCalculator.Requirement;
import com.dosirock.mealplan.domain.MealPlanShortageCalculator.Shortage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// Spring과 DB 없이 주간 필요량 합산과 보유 상태별 부족량 계산 검증
class MealPlanShortageCalculatorTest {

    // 여러 메뉴의 필요량에서 보유량을 한 번만 빼고 양수 부족분만 반환하는지 확인
    @ParameterizedTest
    @CsvSource({"0,270", "200,70", "270,0", "300,0"})
    @DisplayName("주간 필요량 합산과 보유량 경계별 부족량")
    void 주간_필요량_합산과_보유량_경계별_부족량(BigDecimal owned, BigDecimal expected) {
        var requirements = List.of(quantity(1L, "150", "닭고기볶음"), quantity(1L, "120", "닭고기조림"));

        var result = MealPlanShortageCalculator.calculate(requirements, Map.of(1L, owned), Set.of());

        if (expected.signum() == 0) {
            assertThat(result).isEmpty();
        } else {
            assertThat(result).singleElement().satisfies(shortage -> {
                assertThat(shortage.ingredientId()).isEqualTo(1L);
                assertThat(shortage.shortageQuantity()).isEqualByComparingTo(expected);
                assertThat(shortage.menuNames()).containsExactly("닭고기볶음", "닭고기조림");
            });
        }
    }

    // 재고 항목이 없으면 필요량 전체를 부족분으로 처리하는지 확인
    @Test
    @DisplayName("미등록 수량 재고의 전체 필요량 반환")
    void 미등록_수량_재고의_전체_필요량_반환() {
        var result = MealPlanShortageCalculator.calculate(List.of(quantity(1L, "150", "볶음")), Map.of(), Set.of());

        assertThat(result).singleElement()
                .satisfies(shortage -> assertThat(shortage.shortageQuantity()).isEqualByComparingTo("150"));
    }

    // 기본 재료의 필요량도 합산하되 보유 중이면 전량 충족으로 처리하는지 확인
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("기본 재료 보유 여부별 부족량")
    void 기본_재료_보유_여부별_부족량(boolean present) {
        var requirements = List.of(
                new Requirement(
                        1L,
                        IngredientCategory.BASIC,
                        (short) 1,
                        IngredientManagementType.PRESENCE,
                        new BigDecimal("3"),
                        "국"
                ),
                new Requirement(
                        1L,
                        IngredientCategory.BASIC,
                        (short) 1,
                        IngredientManagementType.PRESENCE,
                        new BigDecimal("2"),
                        "조림"
                )
        );

        var result = MealPlanShortageCalculator.calculate(
                requirements,
                Map.of(),
                present ? Set.of(1L) : Set.of()
        );

        if (present) {
            assertThat(result).isEmpty();
        } else {
            assertThat(result).singleElement()
                    .satisfies(shortage -> assertThat(shortage.shortageQuantity()).isEqualByComparingTo("5"));
        }
    }

    // 같은 재료가 국과 요리 및 상비 반찬에 쓰이면 모두 합산하고 이름만 중복 제거하는지 확인
    @Test
    @DisplayName("국과 요리 및 상비 반찬 사용량 합산과 메뉴 이름 중복 제거")
    void 국과_요리_및_상비_반찬_사용량_합산과_메뉴_이름_중복_제거() {
        var requirements = List.of(
                quantity(1L, "50", "김치찌개"),
                quantity(1L, "30", "김치볶음"),
                quantity(1L, "20", "김치"),
                quantity(1L, "10", "김치")
        );

        var result = MealPlanShortageCalculator.calculate(requirements, Map.of(1L, new BigDecimal("100")), Set.of());

        assertThat(result).singleElement().satisfies(shortage -> {
            assertThat(shortage.shortageQuantity()).isEqualByComparingTo("10");
            assertThat(shortage.menuNames()).containsExactly("김치찌개", "김치볶음", "김치");
        });
    }

    // 부동소수점 변환이나 원 단위 반올림 없이 소수 수량을 유지하는지 확인
    @Test
    @DisplayName("소수 필요량 합산과 보유량 차감의 정확도 유지")
    void 소수_필요량_합산과_보유량_차감의_정확도_유지() {
        var result = MealPlanShortageCalculator.calculate(
                List.of(quantity(1L, "0.1", "볶음"), quantity(1L, "0.2", "무침")),
                Map.of(1L, new BigDecimal("0.2")),
                Set.of()
        );

        assertThat(result).singleElement()
                .satisfies(shortage -> assertThat(shortage.shortageQuantity()).isEqualByComparingTo("0.1"));
    }

    // 정상적인 단건 필요량을 합산한 결과에는 단건 상한을 다시 적용하지 않는지 확인
    @Test
    @DisplayName("단건 상한을 넘는 주간 필요량 합계 허용")
    void 단건_상한을_넘는_주간_필요량_합계_허용() {
        var result = MealPlanShortageCalculator.calculate(
                List.of(quantity(1L, "60000", "볶음"), quantity(1L, "60000", "조림")),
                Map.of(),
                Set.of()
        );

        assertThat(result).singleElement()
                .satisfies(shortage -> assertThat(shortage.shortageQuantity()).isEqualByComparingTo("120000"));
    }

    // Enum 선언 순서와 입력 순서 대신 기존 Repository의 문자열순 및 표시 순서 적용 확인
    @Test
    @DisplayName("분류 코드 문자열순과 분류 안 표시 순서 정렬")
    void 분류_코드_문자열순과_분류_안_표시_순서_정렬() {
        var requirements = List.of(
                new Requirement(
                        3L,
                        IngredientCategory.VEGETABLE,
                        (short) 2,
                        IngredientManagementType.QUANTITY,
                        BigDecimal.ONE,
                        "볶음"
                ),
                new Requirement(
                        1L,
                        IngredientCategory.BASIC,
                        (short) 1,
                        IngredientManagementType.PRESENCE,
                        BigDecimal.ONE,
                        "국"
                ),
                new Requirement(
                        2L,
                        IngredientCategory.VEGETABLE,
                        (short) 1,
                        IngredientManagementType.QUANTITY,
                        BigDecimal.ONE,
                        "무침"
                )
        );
        var reversed = new ArrayList<>(requirements);
        Collections.reverse(reversed);

        var result = MealPlanShortageCalculator.calculate(requirements, Map.of(), Set.of());
        var reverseResult = MealPlanShortageCalculator.calculate(reversed, Map.of(), Set.of());

        assertThat(result).extracting(Shortage::ingredientId).containsExactly(1L, 2L, 3L);
        assertThat(reverseResult).isEqualTo(result);
    }

    // 보유 재고가 있어도 계획에 필요량이 없으면 부족 재료가 없는지 확인
    @Test
    @DisplayName("빈 필요량 목록의 빈 부족 재료 반환")
    void 빈_필요량_목록의_빈_부족_재료_반환() {
        assertThat(MealPlanShortageCalculator.calculate(List.of(), Map.of(1L, BigDecimal.ONE), Set.of(2L))).isEmpty();
    }

    // 계산이 원본 입력을 수정하지 않고 반환 목록도 변경할 수 없는지 확인
    @Test
    @DisplayName("원본 입력 유지와 계산 결과 목록 변경 방지")
    void 원본_입력_유지와_계산_결과_목록_변경_방지() {
        var requirements = new ArrayList<>(List.of(quantity(2L, "3", "조림"), quantity(1L, "2", "볶음")));
        var before = List.copyOf(requirements);
        Map<Long, BigDecimal> owned = new HashMap<>(Map.of(1L, BigDecimal.ONE));
        Set<Long> present = new HashSet<>(Set.of(3L));

        var result = MealPlanShortageCalculator.calculate(requirements, owned, present);

        assertThat(requirements).containsExactlyElementsOf(before);
        assertThat(owned).containsExactlyEntriesOf(Map.of(1L, BigDecimal.ONE));
        assertThat(present).containsExactly(3L);
        assertThatThrownBy(result::clear).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> result.get(0).menuNames().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    // 정상적인 빈 입력과 달리 필수 목록의 누락은 거부되는지 확인
    @Test
    @DisplayName("필수 계산 입력 누락 거부")
    void 필수_계산_입력_누락_거부() {
        assertThatThrownBy(() -> MealPlanShortageCalculator.calculate(null, Map.of(), Set.of()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> MealPlanShortageCalculator.calculate(List.of(), null, Set.of()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> MealPlanShortageCalculator.calculate(List.of(), Map.of(), null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> MealPlanShortageCalculator.calculate(Arrays.asList((Requirement) null), Map.of(), Set.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 잘못된 보유량을 0으로 바꾸지 않고 입력 오류로 거부하는지 확인
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"-1"})
    @DisplayName("보유량 누락과 음수 거부")
    void 보유량_누락과_음수_거부(BigDecimal quantity) {
        Map<Long, BigDecimal> owned = new HashMap<>();
        owned.put(1L, quantity);

        assertThatThrownBy(() -> MealPlanShortageCalculator.calculate(List.of(), owned, Set.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 수량 재고와 기본 재료 보유 목록 모두 재료 ID 누락을 거부하는지 확인
    @Test
    @DisplayName("보유 재료 ID 누락 거부")
    void 보유_재료_ID_누락_거부() {
        Map<Long, BigDecimal> owned = new HashMap<>();
        owned.put(null, BigDecimal.ONE);
        Set<Long> present = new HashSet<>();
        present.add(null);

        assertThatThrownBy(() -> MealPlanShortageCalculator.calculate(List.of(), owned, Set.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MealPlanShortageCalculator.calculate(List.of(), Map.of(), present))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 필요량이 없는 항목을 정상 사용량으로 합산하지 않도록 양수 입력 확인
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"0", "-1"})
    @DisplayName("필요량 누락과 0 및 음수 거부")
    void 필요량_누락과_0_및_음수_거부(BigDecimal quantity) {
        assertThatThrownBy(() -> new Requirement(
                1L,
                IngredientCategory.MEAT,
                (short) 1,
                IngredientManagementType.QUANTITY,
                quantity,
                "볶음"
        )).isInstanceOf(IllegalArgumentException.class);
    }

    // 부족 재료를 사용하는 메뉴 안내에 빈 이름이 포함되지 않는지 확인
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" "})
    @DisplayName("메뉴 이름 누락과 공백 거부")
    void 메뉴_이름_누락과_공백_거부(String name) {
        assertThatThrownBy(() -> quantity(1L, "1", name)).isInstanceOf(IllegalArgumentException.class);
    }

    // 수량 관리 재료의 필요량과 기본 정렬 기준 구성
    private Requirement quantity(Long ingredientId, String quantity, String name) {
        return new Requirement(
                ingredientId,
                IngredientCategory.MEAT,
                ingredientId.shortValue(),
                IngredientManagementType.QUANTITY,
                new BigDecimal(quantity),
                name
        );
    }
}
