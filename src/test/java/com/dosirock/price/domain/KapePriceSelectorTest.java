package com.dosirock.price.domain;

import com.dosirock.ingredient.domain.IngredientUnit;
import com.dosirock.price.domain.KapePriceSelector.Condition;
import com.dosirock.price.domain.KapePriceSelector.Row;
import com.dosirock.price.domain.KapePriceSelector.Selection;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// DB 없이 KAPE 응답 행의 날짜와 조건 일치, 가격 해석, 단위 변환 및 중복 거부 검증
class KapePriceSelectorTest {

    private static final LocalDate DATE = LocalDate.of(2026, 11, 3);
    private static final String TODAY = "20261103";
    // 실제 매핑과 같은 소고기(수입)와 우유의 조건
    private static final Condition BEEF = new Condition(
            "4401",
            "62",
            "미국산",
            IngredientUnit.G
    );
    private static final Condition MILK = new Condition(
            "9908",
            "01",
            "구분없음",
            IngredientUnit.ML
    );

    // 원본 단위를 재료 계산 단위의 기준 수량으로 변환하는지 확인
    @ParameterizedTest
    @CsvSource({
            "4304, 25, 구분없음, 원/100g, G, 100",
            "9901, 99, 구분없음, 원/Kg, G, 1000",
            "9903, 23, 일반란, 원/30구, PIECE, 30",
            "9908, 01, 구분없음, 원/1L, ML, 1000"
    })
    @DisplayName("단위별 기준 수량과 계산 단위 변환")
    void 단위별_기준_수량과_계산_단위_변환(
            String judgeKind,
            String itemCode,
            String gradeName,
            String unit,
            IngredientUnit baseUnit,
            String expected
    ) {
        Condition condition = new Condition(
                judgeKind,
                itemCode,
                gradeName,
                baseUnit
        );

        Selection selection = KapePriceSelector.select(
                condition,
                DATE,
                List.of(행(TODAY, judgeKind, itemCode, gradeName, unit, "1000"))
        ).orElseThrow();

        assertThat(selection.baseQuantity()).isEqualByComparingTo(expected);
        assertThat(selection.baseUnit()).isEqualTo(baseUnit);
    }

    // 재료 계산 단위와 다른 단위, 대소문자가 다른 단위, 변환표에 없는 단위와 단위 누락을 제외하는지 확인
    @ParameterizedTest
    @ValueSource(strings = {"원/1L", "원/kg", "원/500g", "원/30구"})
    @NullAndEmptySource
    @DisplayName("재료 단위와 다른 행과 미지원 단위의 제외")
    void 재료_단위와_다른_행과_미지원_단위의_제외(String unit) {
        assertThat(KapePriceSelector.select(
                BEEF,
                DATE,
                List.of(소고기(TODAY, "미국산", unit, "4051")))
        ).isEmpty();
    }

    // 요청 날짜와 다른 조사일, 평년 행과 형식이 다른 날짜를 제외하는지 확인
    @ParameterizedTest
    @ValueSource(strings = {"20261102", "평년", "2026-11-03"})
    @NullAndEmptySource
    @DisplayName("요청 날짜와 다른 행과 평년 행의 제외")
    void 요청_날짜와_다른_행과_평년_행의_제외(String surveyDate) {
        assertThat(KapePriceSelector.select(
                BEEF,
                DATE,
                List.of(소고기(surveyDate, "미국산", "원/100g", "4051")))
        ).isEmpty();
    }

    // 축종이나 품목이 다른 행과 같은 품목의 호주산 행을 제외하고 미국산 행만 선택하는지 확인
    @Test
    @DisplayName("다른 축종과 품목, 가격 구분명의 제외")
    void 다른_축종과_품목_가격_구분명의_제외() {
        Selection selection = KapePriceSelector.select(
                BEEF,
                DATE,
                List.of(
                        행(TODAY, "4301", "62", "미국산", "원/100g", "9000"),
                        행(TODAY, "4401", "63", "미국산", "원/100g", "8000"),
                        소고기(TODAY, "호주산", "원/100g", "4007"),
                        소고기(TODAY, "미국산", "원/100g", "4051")
                )
        ).orElseThrow();

        assertThat(selection.price()).isEqualByComparingTo("4051");
        assertThat(selection.gradeName()).isEqualTo("미국산");
        assertThat(KapePriceSelector.select(
                BEEF,
                DATE,
                List.of(소고기(TODAY, "호주산", "원/100g", "4007")))
        ).isEmpty();
    }

    // 미제공, 숫자가 아닌 값, 0 이하와 쉼표가 들어간 가격을 제외하는지 확인
    @ParameterizedTest
    @ValueSource(strings = {" ", "가격", "0", "-1", "1,643"})
    @NullAndEmptySource
    @DisplayName("해석할 수 없는 가격의 제외")
    void 해석할_수_없는_가격의_제외(String price) {
        assertThat(KapePriceSelector.select(
                BEEF,
                DATE,
                List.of(소고기(TODAY, "미국산", "원/100g", price)))
        ).isEmpty();
    }

    // 같은 날짜와 조건의 행이 둘 이상이면 가격이 잘못된 행이 섞여 있어도 오류로 처리하는지 확인
    @Test
    @DisplayName("같은 조건 중복 행의 검증 오류")
    void 같은_조건_중복_행의_검증_오류() {
        assertThatThrownBy(() -> KapePriceSelector.select(
                BEEF,
                DATE,
                List.of(
                        소고기(TODAY, "미국산", "원/100g", "4051"),
                        소고기(TODAY, "미국산", "원/100g", "4100")
                )
        )).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> KapePriceSelector.select(
                BEEF,
                DATE,
                List.of(
                        소고기(TODAY, "미국산", "원/100g", "4051"),
                        소고기(TODAY, "미국산", "원/100g", "가격")
                )
        )).isInstanceOf(IllegalStateException.class);
    }

    // 선택 결과에 요청 날짜와 응답의 품목, 가격 구분명, 단위 원문을 그대로 담는지 확인
    @Test
    @DisplayName("선택 결과의 원본 단위와 선택값 보존")
    void 선택_결과의_원본_단위와_선택값_보존() {
        Selection selection = KapePriceSelector.select(
                MILK,
                DATE,
                List.of(
                        행("평년", "9908", "01", "구분없음", "원/1L", "2890"),
                        new Row(
                                TODAY,
                                "9908",
                                "01",
                                "흰우유",
                                "구분없음",
                                "원/1L",
                                "2987.5"
                        )
                )
        ).orElseThrow();

        assertThat(selection.surveyDate()).isEqualTo(DATE);
        assertThat(selection.price()).isEqualByComparingTo("2987.5");
        assertThat(selection.itemCode()).isEqualTo("01");
        assertThat(selection.itemName()).isEqualTo("흰우유");
        assertThat(selection.gradeName()).isEqualTo("구분없음");
        assertThat(selection.rawUnit()).isEqualTo("원/1L");
    }

    // 빈 목록과 조건에 맞는 행이 없는 목록의 빈 결과 확인
    @Test
    @DisplayName("유효 후보가 없으면 빈 결과")
    void 유효_후보가_없으면_빈_결과() {
        assertThat(KapePriceSelector.select(
                MILK,
                DATE,
                List.of())
        ).isEmpty();
        assertThat(KapePriceSelector.select(
                MILK,
                DATE,
                List.of(소고기(TODAY, "미국산", "원/100g", "4051")))
        ).isEmpty();
    }

    // 조건의 필수값 누락과 조건, 요청 날짜, 목록 및 행의 null 거부 확인
    @Test
    @DisplayName("조건과 목록의 필수값 검증")
    void 조건과_목록의_필수값_검증() {
        assertThatThrownBy(() -> new Condition(
                "4401",
                "62",
                " ",
                IngredientUnit.G
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Condition(
                null,
                "62",
                "미국산",
                IngredientUnit.G
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Condition(
                "4401",
                "62",
                "미국산",
                null
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> KapePriceSelector.select(
                null,
                DATE,
                List.of()
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> KapePriceSelector.select(
                BEEF,
                null,
                List.of()
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> KapePriceSelector.select(
                BEEF,
                DATE,
                null
        )).isInstanceOf(IllegalArgumentException.class);
        List<Row> rows = new ArrayList<>();
        rows.add(null);
        assertThatThrownBy(() -> KapePriceSelector.select(
                BEEF,
                DATE,
                rows
        )).isInstanceOf(IllegalArgumentException.class);
    }

    // 매핑 조건과 같은 축종과 품목의 소고기(수입) 행 생성
    private Row 소고기(String surveyDate, String gradeName, String unit, String price) {
        return 행(surveyDate, "4401", "62", gradeName, unit, price);
    }

    // 지정한 날짜와 코드, 가격 구분명과 단위의 응답 행 생성
    private Row 행(
            String surveyDate,
            String judgeKind,
            String itemCode,
            String gradeName,
            String unit,
            String price
    ) {
        return new Row(
                surveyDate,
                judgeKind,
                itemCode,
                "품목",
                gradeName,
                unit,
                price
        );
    }
}
