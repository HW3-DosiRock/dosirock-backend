package com.dosirock.recipe.service;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

// 기준 수량을 유지한 양념의 큰술과 작은술 계량 안내 계산
@Service
public class RecipeMeasurementService {

    // 계량스푼 1큰술에 해당하는 작은술 수
    private static final BigDecimal TEASPOONS_PER_TABLESPOON = BigDecimal.valueOf(3);

    // 양념별 기준 단위와 큰술당 수량, 명시적으로 환산하지 않는 재료 포함
    private final Map<String, Measurement> measurements;

    // 생성자: 양념별 환산 기준과 제외 사유를 읽고 중복과 잘못된 기준값 거부
    public RecipeMeasurementService(ObjectMapper mapper) {
        Map<String, Measurement> entriesByName = new HashMap<>();
        try (var stream = new ClassPathResource("recipe/measurements.json").getInputStream()) {
            var entries = mapper.readTree(new String(stream.readAllBytes(), StandardCharsets.UTF_8))
                    .path("ingredients");
            if (!entries.isArray() || entries.isEmpty()) {
                throw new IllegalStateException("재료별 계량 기준이 없습니다.");
            }
            for (var entry : entries) {
                String name = entry.path("name").asString("");
                String unit = entry.path("unit").asString("");
                var quantity = entry.path("quantityPerTablespoon");
                // null은 제외 사유가 명시된 재료만 허용하고 기준값 누락과 구분
                boolean excluded = quantity.isNull();
                if (name.isBlank() || !Set.of("g", "ml").contains(unit)
                        || (excluded && entry.path("condition").asString("").isBlank())
                        || (!excluded && (!quantity.isNumber() || quantity.decimalValue().signum() <= 0))) {
                    throw new IllegalStateException("재료별 계량 기준의 이름과 단위 및 수량을 확인해 주세요.");
                }
                var measurement = new Measurement(unit, excluded ? null : quantity.decimalValue());
                if (entriesByName.putIfAbsent(name, measurement) != null) {
                    throw new IllegalStateException("재료별 계량 기준의 이름은 중복될 수 없습니다.");
                }
            }
        } catch (IOException exception) {
            throw new IllegalStateException("재료별 계량 기준 파일을 읽을 수 없습니다.", exception);
        }
        measurements = Map.copyOf(entriesByName);
    }

    // 숟가락 안내와 기준 수량 반환, 기준 미등록과 표시 불가능한 소량은 null
    public String measurementHint(String ingredientName, BigDecimal quantity, String unit) {
        if (ingredientName == null || ingredientName.isBlank()
                || quantity == null || quantity.signum() <= 0 || unit == null || unit.isBlank()) {
            throw new IllegalArgumentException("계량할 재료 이름과 양수 수량 및 단위는 필수입니다.");
        }

        // 무게와 부피를 섞지 않고 재료의 기존 단위에 맞는 큰술 기준 선택
        Measurement measurement = measurements.get(ingredientName);
        if (measurement == null
                || !measurement.unit().equals(unit)
                || measurement.quantityPerTablespoon() == null) {
            return null;
        }
        BigDecimal perTablespoon = measurement.quantityPerTablespoon();
        boolean approximate = "g".equals(unit);

        // 작은술 단위로 한 번 반올림한 뒤 3작은술을 1큰술로 묶어 표시
        BigDecimal teaspoons = quantity.multiply(TEASPOONS_PER_TABLESPOON)
                .divide(perTablespoon, 1, RoundingMode.HALF_UP);
        if (teaspoons.signum() == 0) {
            return null;
        }
        BigDecimal tablespoons = teaspoons.divideToIntegralValue(TEASPOONS_PER_TABLESPOON);
        BigDecimal remainder = teaspoons.remainder(TEASPOONS_PER_TABLESPOON);
        String spoons = tablespoons.signum() == 0 ? "" : number(tablespoons) + "큰술";
        if (remainder.signum() > 0) {
            spoons += (spoons.isEmpty() ? "" : " + ") + number(remainder) + "작은술";
        }

        // g 재료의 근사 환산이나 작은술 수 반올림이 적용된 경우 '약' 표시
        boolean rounded = teaspoons.multiply(perTablespoon)
                .compareTo(quantity.multiply(TEASPOONS_PER_TABLESPOON)) != 0;
        return (approximate || rounded ? "약 " : "") + spoons + "(" + number(quantity) + unit + ")";
    }

    // 불필요한 소수점과 지수 표기 없는 수량 문자열
    private String number(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    // 기준 단위와 큰술당 수량, 수량이 null이면 사유를 명시한 환산 제외 재료
    private record Measurement(String unit, BigDecimal quantityPerTablespoon) {
    }
}
