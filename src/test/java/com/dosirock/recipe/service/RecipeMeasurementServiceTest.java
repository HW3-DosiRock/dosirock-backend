package com.dosirock.recipe.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// 재료별 계량 안내와 기준 수량 유지 및 표시 경계 검증
class RecipeMeasurementServiceTest {

    private final RecipeMeasurementService service = new RecipeMeasurementService(JsonMapper.builder().build());

    // 양념 전체 목록과 단위를 한 파일에 두고 깨만 사유와 함께 환산에서 제외하는지 검증
    @Test
    @DisplayName("양념 14종의 단일 목록과 깨의 명시적 환산 제외")
    void 양념_14종의_단일_목록과_깨의_명시적_환산_제외() throws IOException {
        try (var stream = getClass().getResourceAsStream("/recipe/measurements.json")) {
            assertThat(stream).isNotNull();
            var entries = JsonMapper.builder().build()
                    .readTree(new String(stream.readAllBytes(), StandardCharsets.UTF_8))
                    .path("ingredients");
            var names = new ArrayList<String>();
            var volumeNames = new ArrayList<String>();
            for (var entry : entries) {
                String name = entry.path("name").asString();
                names.add(name);
                if (name.equals("깨")) {
                    assertThat(entry.path("quantityPerTablespoon").isNull()).isTrue();
                    assertThat(entry.path("unit").asString()).isEqualTo("g");
                    assertThat(entry.path("condition").asString()).contains("숟가락 환산 없이 g 기준 유지");
                } else if (entry.path("unit").asString().equals("ml")) {
                    volumeNames.add(name);
                    assertThat(entry.path("quantityPerTablespoon").decimalValue())
                            .isEqualByComparingTo("15");
                } else {
                    assertThat(entry.path("unit").asString()).isEqualTo("g");
                    assertThat(entry.path("quantityPerTablespoon").decimalValue()).isPositive();
                }
            }
            assertThat(names).containsExactlyInAnyOrder(
                    "다진 마늘",
                    "소금",
                    "설탕",
                    "조미료",
                    "굴소스",
                    "참치액젓",
                    "멸치액젓",
                    "고춧가루",
                    "고추장",
                    "된장",
                    "새우젓",
                    "간장",
                    "미림(맛술)",
                    "깨"
            );
            assertThat(volumeNames).containsExactlyInAnyOrder("간장", "미림(맛술)");
        }
    }

    // 큰술 기준 하나로 작은술을 계산하고 기존 수량을 함께 표시하는지 검증
    @ParameterizedTest
    @CsvSource({
            "다진 마늘, 13, g, 약 1큰술(13g)",
            "다진 마늘, 5, g, 약 1.2작은술(5g)",
            "소금, 18, g, 약 1큰술(18g)",
            "설탕, 13, g, 약 1큰술(13g)",
            "조미료, 13, g, 약 1큰술(13g)",
            "굴소스, 19, g, 약 1큰술(19g)",
            "참치액젓, 16, g, 약 1큰술(16g)",
            "멸치액젓, 17, g, 약 1큰술(17g)",
            "고춧가루, 8, g, 약 1큰술(8g)",
            "고추장, 21, g, 약 1큰술(21g)",
            "된장, 20, g, 약 1큰술(20g)",
            "새우젓, 19, g, 약 1큰술(19g)",
            "간장, 10.00, ml, 2작은술(10ml)",
            "미림(맛술), 15, ml, 1큰술(15ml)",
            "간장, 20, ml, 1큰술 + 1작은술(20ml)",
            "간장, 30, ml, 2큰술(30ml)",
            "간장, 14.74, ml, 약 2.9작은술(14.74ml)",
            "간장, 14.75, ml, 약 1큰술(14.75ml)",
            "간장, 0.25, ml, 약 0.1작은술(0.25ml)"
    })
    @DisplayName("단위별 숟가락 환산과 기준 수량 함께 표시")
    void 단위별_숟가락_환산과_기준_수량_함께_표시(
            String name,
            BigDecimal quantity,
            String unit,
            String expected
    ) {
        assertThat(service.measurementHint(name, quantity, unit)).isEqualTo(expected);
    }

    // 기준이 없는 재료와 0으로 반올림되는 양은 임의 숟가락 수 없이 기존 단위 유지
    @ParameterizedTest
    @CsvSource({
            "깨, 2, g",
            "건다시마, 5, g",
            "마른멸치, 10, g",
            "닭고기, 150, g",
            "달걀, 2, 개",
            "물, 300, ml",
            "간장, 18, g",
            "다진 마늘, 5, ml",
            "간장, 0.24, ml",
            "소금, 0.1, g"
    })
    @DisplayName("환산 기준 미등록과 표시 불가능한 소량의 안내 생략")
    void 환산_기준_미등록과_표시_불가능한_소량의_안내_생략(
            String name,
            BigDecimal quantity,
            String unit
    ) {
        assertThat(service.measurementHint(name, quantity, unit)).isNull();
    }

    // 양수가 아닌 수량과 누락된 필수값은 계산 전에 거부
    @ParameterizedTest
    @CsvSource(value = {
            "NULL, 1, g",
            "소금, NULL, g",
            "소금, 1, NULL",
            "' ', 1, g",
            "소금, 1, ' '",
            "소금, 0, g",
            "소금, -1, g"
    }, nullValues = "NULL")
    @DisplayName("계량 안내의 필수값과 양수 수량 검증")
    void 계량_안내의_필수값과_양수_수량_검증(String name, BigDecimal quantity, String unit) {
        assertThatThrownBy(() -> service.measurementHint(name, quantity, unit))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("계량할 재료 이름과 양수 수량 및 단위는 필수입니다.");
    }
}
