package com.dosirock.price.domain;

import com.dosirock.ingredient.domain.IngredientUnit;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

// KAPE 소비자가격 응답 행 중 요청 날짜와 매핑 조건에 맞는 가격 선택과 계산 단위 변환
// DB와 외부 응답 형식에 의존하지 않도록 응답 행을 Row로 받아 선택
public final class KapePriceSelector {

    // 생성자: 정적 선택 메서드만 사용하는 클래스의 객체 생성 방지
    private KapePriceSelector() {
    }

    // 요청 날짜와 조건이 같은 한 행 선택, 후보가 없거나 가격과 단위를 쓸 수 없으면 빈 결과
    public static Optional<Selection> select(Condition condition, LocalDate requestDate, List<Row> rows) {
        if (condition == null || requestDate == null || rows == null) {
            throw new IllegalArgumentException("KAPE 가격 선택의 매핑 조건과 요청 날짜, 응답 행 목록은 필수입니다.");
        }

        // 평년 행과 다른 날짜 행은 조사일 원문이 요청 날짜와 달라 제외
        String date = requestDate.format(DateTimeFormatter.BASIC_ISO_DATE);
        List<Row> matched = new ArrayList<>();
        for (Row row : rows) {
            if (row == null) {
                throw new IllegalArgumentException("KAPE 응답 행에는 null을 넣을 수 없습니다.");
            }
            if (date.equals(row.surveyDate()) && condition.matches(row)) {
                matched.add(row);
            }
        }
        if (matched.isEmpty()) {
            return Optional.empty();
        }
        // 같은 조건의 행이 여러 개면 임의로 고르지 않고 가격과 단위 확인 전에 거부
        if (matched.size() > 1) {
            throw new IllegalStateException("KAPE 응답에 같은 날짜와 조건의 가격이 여러 개입니다.");
        }

        Row row = matched.get(0);
        BigDecimal price = positive(row.price());
        BigDecimal baseQuantity = baseQuantity(row.unit(), condition.unit());
        if (price == null || baseQuantity == null) {
            return Optional.empty();
        }
        return Optional.of(new Selection(
                requestDate,
                price,
                baseQuantity,
                condition.unit(),
                row.itemCode(),
                row.itemName(),
                row.gradeName(),
                row.unit()
        ));
    }

    // 원본 단위의 기준 수량 변환, 재료 계산 단위와 다르거나 지원하지 않는 단위는 null
    private static BigDecimal baseQuantity(String rawUnit, IngredientUnit unit) {
        if (rawUnit == null) {
            return null;
        }
        return switch (rawUnit) {
            case "원/100g" -> unit == IngredientUnit.G ? BigDecimal.valueOf(100) : null;
            case "원/Kg" -> unit == IngredientUnit.G ? BigDecimal.valueOf(1000) : null;
            case "원/30구" -> unit == IngredientUnit.PIECE ? BigDecimal.valueOf(30) : null;
            case "원/1L" -> unit == IngredientUnit.ML ? BigDecimal.valueOf(1000) : null;
            default -> null;
        };
    }

    // 0보다 큰 숫자만 해석, 미제공과 숫자가 아닌 값 및 0 이하는 null
    private static BigDecimal positive(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            BigDecimal number = new BigDecimal(value);
            return number.signum() > 0 ? number : null;
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    // 가격 매핑의 KAPE 조회 조건과 재료 계산 단위
    public record Condition(
            String judgeKind,
            String itemCode,
            String gradeName,
            IngredientUnit unit
    ) {

        // 생성자: 축종, 품목, 가격 구분명과 계산 단위의 필수값 검증
        public Condition {
            if (isBlank(judgeKind) || isBlank(itemCode) || isBlank(gradeName) || unit == null) {
                throw new IllegalArgumentException("KAPE 매핑의 축종, 품목 코드와 가격 구분명, 계산 단위는 필수입니다.");
            }
        }

        // 축종, 품목, 가격 구분명 일치 확인
        private boolean matches(Row row) {
            return judgeKind.equals(row.judgeKind())
                    && itemCode.equals(row.itemCode())
                    && gradeName.equals(row.gradeName());
        }

        // null과 공백뿐인 문자열 확인
        private static boolean isBlank(String value) {
            return value == null || value.isBlank();
        }
    }

    // KAPE 응답 한 행의 원문 값, 외부 응답 형식과 분리한 선택 입력
    public record Row(
            String surveyDate,
            String judgeKind,
            String itemCode,
            String itemName,
            String gradeName,
            String unit,
            String price
    ) {
    }

    // 가격 이력에 저장할 선택 결과
    public record Selection(
            LocalDate surveyDate,
            BigDecimal price,
            BigDecimal baseQuantity,
            IngredientUnit baseUnit,
            String itemCode,
            String itemName,
            String gradeName,
            String rawUnit
    ) {
    }
}
