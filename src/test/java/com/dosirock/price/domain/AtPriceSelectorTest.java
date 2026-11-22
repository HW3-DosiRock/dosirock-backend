package com.dosirock.price.domain;

import com.dosirock.ingredient.domain.IngredientUnit;
import com.dosirock.price.domain.AtPriceSelector.Condition;
import com.dosirock.price.domain.AtPriceSelector.Previous;
import com.dosirock.price.domain.AtPriceSelector.Row;
import com.dosirock.price.domain.AtPriceSelector.Selection;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// DB 없이 aT 응답 행의 조건 일치와 해석, 단위 변환 및 후보 선택 순서 검증
class AtPriceSelectorTest {

    private static final String TODAY = "20261103";
    private static final String YESTERDAY = "20261102";
    // 품종과 등급이 고정된 g 단위 재료와 품종 제한이 없는 개 단위 재료의 매핑 조건
    private static final Condition ONION = new Condition(
            "01",
            "200",
            "245",
            "00",
            "04",
            IngredientUnit.G
    );
    private static final Condition RADISH = new Condition(
            "01",
            "200",
            "231",
            null,
            "04",
            IngredientUnit.PIECE
    );

    // 원본 단위와 규격을 재료 계산 단위의 기준 수량으로 변환하는지 확인
    @ParameterizedTest
    @CsvSource({
            "g, 100, 100, G",
            "kg, 1, 1000, G",
            "kg, 0.5, 500.0, G",
            "개, 10, 10, PIECE"
    })
    @DisplayName("단위별 기준 수량과 계산 단위 변환")
    void 단위별_기준_수량과_계산_단위_변환(
            String unit,
            String unitSize,
            String expected,
            IngredientUnit baseUnit
    ) {
        Condition condition = baseUnit == IngredientUnit.G ? ONION : RADISH;
        Row row = baseUnit == IngredientUnit.G
                ? 양파(TODAY, "00", unit, unitSize, "3580", "3620")
                : 무(TODAY, "03", unit, unitSize, "1995");

        Selection selection = AtPriceSelector.select(
                condition,
                null,
                List.of(row)
        ).orElseThrow();

        assertThat(selection.baseQuantity()).isEqualByComparingTo(expected);
        assertThat(selection.baseUnit()).isEqualTo(baseUnit);
    }

    // 배추와 양배추의 포기는 1개로 변환하고 그 밖의 품목의 포기는 후보에서 제외하는지 확인
    @Test
    @DisplayName("배추와 양배추의 포기 변환과 그 밖의 포기 제외")
    void 배추와_양배추의_포기_변환과_그_밖의_포기_제외() {
        Condition cabbage = new Condition(
                "01",
                "200",
                "211",
                null,
                "04",
                IngredientUnit.PIECE
        );
        Condition headCabbage = new Condition(
                "01",
                "200",
                "212",
                "00",
                "04",
                IngredientUnit.PIECE
        );

        Selection cabbageSelection = AtPriceSelector.select(
                cabbage,
                null,
                List.of(행("211", "03", "포기", "1", "3723"))
        ).orElseThrow();
        Selection headCabbageSelection = AtPriceSelector.select(
                headCabbage,
                null,
                List.of(행("212", "00", "포기", "1", "4500"))
        ).orElseThrow();

        assertThat(cabbageSelection.baseQuantity()).isEqualByComparingTo("1");
        assertThat(headCabbageSelection.baseUnit()).isEqualTo(IngredientUnit.PIECE);
        assertThat(AtPriceSelector.select(
                RADISH,
                null,
                List.of(무(TODAY, "03", "포기", "1", "1995")))
        ).isEmpty();
    }

    // 재료 계산 단위와 다른 행, 지원하지 않는 단위와 단위 누락을 후보에서 제외하는지 확인
    @ParameterizedTest
    @ValueSource(strings = {"kg", "g", "마리", "손", "봉"})
    @NullAndEmptySource
    @DisplayName("재료 단위와 다른 행과 미지원 단위의 제외")
    void 재료_단위와_다른_행과_미지원_단위의_제외(String unit) {
        assertThat(AtPriceSelector.select(
                RADISH,
                null,
                List.of(무(TODAY, "03", unit, "1", "1995")))
        ).isEmpty();
    }

    // 단가가 더 높아도 가장 최근 조사일의 후보를 선택하는지 확인
    @Test
    @DisplayName("최신 조사일 후보의 우선 선택")
    void 최신_조사일_후보의_우선_선택() {
        Selection selection = AtPriceSelector.select(
                RADISH,
                null,
                List.of(
                        무(YESTERDAY, "02", "개", "1", "1000"),
                        무(TODAY, "03", "개", "1", "1995")
                )
        ).orElseThrow();

        assertThat(selection.surveyDate()).isEqualTo(LocalDate.of(2026, 11, 3));
        assertThat(selection.varietyCode()).isEqualTo("03");
    }

    // 같은 조사일에 직전 이력과 품종 및 원본 규격이 같은 행이 있으면 더 비싸도 유지하는지 확인
    @Test
    @DisplayName("같은 조사일의 기존 품종과 규격 우선")
    void 같은_조사일의_기존_품종과_규격_우선() {
        Previous previous = new Previous("02", "개", "1");

        Selection selection = AtPriceSelector.select(
                RADISH,
                previous,
                List.of(
                        무(TODAY, "03", "개", "1", "1995"),
                        무(TODAY, "02", "개", "1", "2044")
                )
        ).orElseThrow();

        assertThat(selection.varietyCode()).isEqualTo("02");
        assertThat(selection.price()).isEqualByComparingTo("2044");
    }

    // 직전 품종이나 규격이 다르면 원본 전체 가격이 아닌 기준 수량당 가격으로 비교하는지 확인
    @Test
    @DisplayName("기존 품종이 없으면 같은 단위의 단가 비교")
    void 기존_품종이_없으면_같은_단위의_단가_비교() {
        Previous otherSize = new Previous("00", "kg", "2");

        Selection selection = AtPriceSelector.select(
                ONION,
                otherSize,
                List.of(
                        양파(TODAY, "00", "kg", "1", "3580", null),
                        양파(TODAY, "00", "g", "500", "1700", null)
                )
        ).orElseThrow();

        assertThat(selection.rawUnit()).isEqualTo("g");
        assertThat(selection.baseQuantity()).isEqualByComparingTo("500");

        Selection radish = AtPriceSelector.select(
                RADISH,
                null,
                List.of(
                        무(TODAY, "02", "개", "1", "2044"),
                        무(TODAY, "03", "개", "1", "1995")
                )
        ).orElseThrow();

        assertThat(radish.varietyCode()).isEqualTo("03");
    }

    // 같은 조사일과 같은 단가의 후보 중 응답 순서상 앞의 행을 선택하는지 확인
    @Test
    @DisplayName("같은 단가의 응답 순서 앞 행 선택")
    void 같은_단가의_응답_순서_앞_행_선택() {
        Selection first = AtPriceSelector.select(
                RADISH,
                null,
                List.of(
                        무(TODAY, "02", "개", "1", "2000"),
                        무(TODAY, "03", "개", "1", "2000")
                )
        ).orElseThrow();
        Selection reversed = AtPriceSelector.select(
                RADISH,
                null,
                List.of(
                        무(TODAY, "03", "개", "1", "2000"),
                        무(TODAY, "02", "개", "1", "2000")
                )
        ).orElseThrow();

        assertThat(first.varietyCode()).isEqualTo("02");
        assertThat(reversed.varietyCode()).isEqualTo("03");
    }

    // 구분, 부류, 품목, 등급 중 하나라도 다르면 후보가 아니며 다른 등급으로 대체하지 않는지 확인
    @ParameterizedTest
    @CsvSource({
            "02, 200, 245, 04",
            "01, 100, 245, 04",
            "01, 200, 246, 04",
            "01, 200, 245, 05"
    })
    @DisplayName("다른 구분과 부류 및 품목, 등급의 제외")
    void 다른_구분과_부류_및_품목_등급의_제외(
            String seCode,
            String categoryCode,
            String itemCode,
            String gradeCode
    ) {
        Row row = new Row(
                TODAY,
                seCode,
                categoryCode,
                itemCode,
                "양파",
                "00",
                "양파",
                gradeCode,
                "상품",
                "kg",
                "1",
                "3580",
                null
        );

        assertThat(AtPriceSelector.select(
                ONION,
                null,
                List.of(row))
        ).isEmpty();
    }

    // 조건 품종이 있으면 같은 품종만, 품종 제한이 없으면 품종과 무관하게 후보로 보는지 확인
    @Test
    @DisplayName("품종 제한 유무에 따른 후보 범위")
    void 품종_제한_유무에_따른_후보_범위() {
        assertThat(AtPriceSelector.select(
                ONION,
                null,
                List.of(양파(TODAY, "01", "kg", "1", "3580", null)))
        ).isEmpty();
        assertThat(AtPriceSelector.select(
                RADISH,
                null,
                List.of(무(TODAY, "06", "개", "1", "2429")))
        ).isPresent();
    }

    // 가격과 규격 및 조사일을 해석할 수 없는 행만 제외하고 같은 목록의 정상 행은 선택하는지 확인
    @ParameterizedTest
    @CsvSource(value = {
            "20261103, 1, 0",
            "20261103, 1, -100",
            "20261103, 1, 가격",
            "20261103, 1, NULL",
            "20261103, 0, 1995",
            "20261103, 한개, 1995",
            "2026-11-03, 1, 1995",
            "20261131, 1, 1995",
            "NULL, 1, 1995"
    }, nullValues = "NULL")
    @DisplayName("해석할 수 없는 가격과 규격 및 조사일의 제외")
    void 해석할_수_없는_가격과_규격_및_조사일의_제외(String surveyDate, String unitSize, String price) {
        Row invalid = 무(surveyDate, "02", "개", unitSize, price);
        Row valid = 무(YESTERDAY, "03", "개", "1", "1995");

        Selection selected = AtPriceSelector.select(
                RADISH,
                null,
                List.of(invalid, valid)
        ).orElseThrow();

        assertThat(AtPriceSelector.select(
                RADISH,
                null,
                List.of(invalid))
        ).isEmpty();
        assertThat(selected.varietyCode()).isEqualTo("03");
    }

    // 지난주 가격의 양수, 0, 음수는 그대로 두고 미제공과 숫자가 아닌 값은 null로 처리하는지 확인
    @ParameterizedTest
    @CsvSource(value = {
            "3620, 3620",
            "0, 0",
            "-15, -15",
            "NULL, NULL",
            "'', NULL",
            "가격없음, NULL"
    }, nullValues = "NULL")
    @DisplayName("지난주 가격의 원문 유지와 해석 불가 시 null")
    void 지난주_가격의_원문_유지와_해석_불가_시_null(String weekAgoPrice, BigDecimal expected) {
        Selection selection = AtPriceSelector.select(
                ONION,
                null,
                List.of(양파(TODAY, "00", "kg", "1", "3580", weekAgoPrice))
        ).orElseThrow();

        if (expected == null) {
            assertThat(selection.weekAgoPrice()).isNull();
        } else {
            assertThat(selection.weekAgoPrice()).isEqualByComparingTo(expected);
        }
        assertThat(selection.price()).isEqualByComparingTo("3580");
    }

    // 선택한 행의 코드와 이름, 원본 단위와 규격을 그대로 담는지 확인
    @Test
    @DisplayName("선택 결과의 원본 규격과 선택값 보존")
    void 선택_결과의_원본_규격과_선택값_보존() {
        Selection selection = AtPriceSelector.select(
                ONION,
                null,
                List.of(양파(TODAY, "00", "kg", "1", "3580", "3620"))
        ).orElseThrow();

        assertThat(selection).isEqualTo(new Selection(
                LocalDate.of(2026, 11, 3),
                new BigDecimal("3580"),
                new BigDecimal("1000"),
                IngredientUnit.G,
                new BigDecimal("3620"),
                "245",
                "양파",
                "00",
                "양파",
                "04",
                "상품",
                "kg",
                "1"
        ));
    }

    // 빈 목록과 모든 행이 후보가 아닌 목록의 빈 결과 확인
    @Test
    @DisplayName("유효 후보가 없으면 빈 결과")
    void 유효_후보가_없으면_빈_결과() {
        assertThat(AtPriceSelector.select(
                RADISH,
                null,
                List.of())
        ).isEmpty();
        assertThat(AtPriceSelector.select(
                RADISH,
                null,
                List.of(
                        무(TODAY, "03", "kg", "1", "1995"),
                        무(TODAY, "03", "개", "1", "0")
                ))
        ).isEmpty();
    }

    // 조건의 필수값 누락과 조건, 목록 및 행의 null 거부 확인
    @Test
    @DisplayName("조건과 목록의 필수값 검증")
    void 조건과_목록의_필수값_검증() {
        assertThatThrownBy(() -> new Condition(
                "01",
                "200",
                "245",
                "00",
                " ",
                IngredientUnit.G
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Condition(
                "01",
                "200",
                "245",
                "00",
                "04",
                null
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AtPriceSelector.select(
                null,
                null,
                List.of()
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AtPriceSelector.select(
                RADISH,
                null,
                null
        )).isInstanceOf(IllegalArgumentException.class);
        List<Row> rows = new ArrayList<>();
        rows.add(null);
        assertThatThrownBy(() -> AtPriceSelector.select(
                RADISH,
                null,
                rows
        )).isInstanceOf(IllegalArgumentException.class);
    }

    // 매핑 조건과 같은 양파 소매 상품 행 생성
    private Row 양파(
            String surveyDate,
            String varietyCode,
            String unit,
            String unitSize,
            String price,
            String weekAgo
    ) {
        return new Row(
                surveyDate,
                "01",
                "200",
                "245",
                "양파",
                varietyCode,
                "양파",
                "04",
                "상품",
                unit,
                unitSize,
                price,
                weekAgo
        );
    }

    // 매핑 조건과 같은 무 소매 상품 행 생성, 지난주 가격은 미제공
    private Row 무(
            String surveyDate,
            String varietyCode,
            String unit,
            String unitSize,
            String price
    ) {
        return new Row(
                surveyDate,
                "01",
                "200",
                "231",
                "무",
                varietyCode,
                "무",
                "04",
                "상품",
                unit,
                unitSize,
                price,
                null
        );
    }

    // 배추와 양배추처럼 품목만 다른 오늘 날짜의 소매 상품 행 생성
    private Row 행(
            String itemCode,
            String varietyCode,
            String unit,
            String unitSize,
            String price
    ) {
        return new Row(
                TODAY,
                "01",
                "200",
                itemCode,
                "품목",
                varietyCode,
                "품종",
                "04",
                "상품",
                unit,
                unitSize,
                price,
                null
        );
    }
}
