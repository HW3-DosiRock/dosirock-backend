package com.dosirock.price.domain;

import com.dosirock.ingredient.domain.IngredientUnit;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

// aT 소매가격 응답 행 중 재료별 매핑 조건에 맞는 가격 선택과 계산 단위 변환
// DB와 외부 응답 형식에 의존하지 않도록 응답 행을 Row로 받아 선택
public final class AtPriceSelector {

    // 포기 단위를 개로 다루는 배추와 양배추의 부류와 품목 코드
    private static final String VEGETABLE_CATEGORY = "200";
    private static final Set<String> HEAD_UNIT_ITEMS = Set.of("211", "212");
    // kg 원본 규격을 g 기준 수량으로 바꾸는 배수
    private static final BigDecimal GRAMS_PER_KILOGRAM = BigDecimal.valueOf(1000);
    // 조사일 원문 형식, STRICT: 20261131처럼 없는 날짜 거부
    private static final DateTimeFormatter SURVEY_DATE = DateTimeFormatter.ofPattern("uuuuMMdd")
            .withResolverStyle(ResolverStyle.STRICT);

    // 생성자: 정적 선택 메서드만 사용하는 클래스의 객체 생성 방지
    private AtPriceSelector() {
    }

    // 최신 조사일, 같은 날의 기존 품종과 규격, 같은 단위의 단가 순서로 한 행 선택, 후보가 없으면 빈 결과
    public static Optional<Selection> select(Condition condition, Previous previous, List<Row> rows) {
        if (condition == null || rows == null) {
            throw new IllegalArgumentException("aT 가격 선택의 매핑 조건과 응답 행 목록은 필수입니다.");
        }

        // 조건과 계산 단위가 맞고 해석 가능한 행만 응답 순서대로 후보에 포함
        List<Candidate> candidates = new ArrayList<>();
        for (Row row : rows) {
            if (row == null) {
                throw new IllegalArgumentException("aT 응답 행에는 null을 넣을 수 없습니다.");
            }
            candidate(condition, row).ifPresent(candidates::add);
        }
        if (candidates.isEmpty()) {
            return Optional.empty();
        }

        // 품목마다 최근 조사일이 달라 가장 최근 조사일의 후보만 비교
        LocalDate latestDate = candidates.stream()
                .map(Candidate::surveyDate)
                .max(LocalDate::compareTo)
                .orElseThrow();
        List<Candidate> latest = candidates.stream()
                .filter(candidate -> candidate.surveyDate().equals(latestDate))
                .toList();

        // 같은 조사일에 직전 이력과 품종 및 원본 규격이 같은 행이 있으면 기존 선택 유지
        if (previous != null) {
            for (Candidate candidate : latest) {
                if (previous.matches(candidate.row())) {
                    return Optional.of(candidate.toSelection());
                }
            }
        }

        // 같은 계산 단위 안에서 기준 수량당 가격이 가장 낮은 행 선택, 같은 단가면 응답 순서의 앞 행 유지
        Candidate cheapest = latest.get(0);
        for (Candidate candidate : latest) {
            if (candidate.unitPrice().compareTo(cheapest.unitPrice()) < 0) {
                cheapest = candidate;
            }
        }
        return Optional.of(cheapest.toSelection());
    }

    // 매핑 조건 일치와 조사일, 가격, 규격 해석 및 단위 변환을 모두 통과한 행의 후보 변환
    private static Optional<Candidate> candidate(Condition condition, Row row) {
        if (!condition.matches(row)) {
            return Optional.empty();
        }
        LocalDate surveyDate = surveyDate(row.surveyDate());
        BigDecimal price = positive(row.price());
        BigDecimal unitSize = positive(row.unitSize());
        if (surveyDate == null || price == null || unitSize == null) {
            return Optional.empty();
        }
        BigDecimal baseQuantity = baseQuantity(row, unitSize, condition.unit());
        if (baseQuantity == null) {
            return Optional.empty();
        }
        // DECIMAL128: 순환소수 나눗셈의 정밀도 지정, 단가는 후보 비교에만 사용
        BigDecimal unitPrice = price.divide(baseQuantity, MathContext.DECIMAL128);
        return Optional.of(new Candidate(
                row,
                surveyDate,
                price,
                baseQuantity,
                condition.unit(),
                unitPrice
        ));
    }

    // 원본 단위와 규격의 기준 수량 변환, 재료 계산 단위와 다르거나 지원하지 않는 단위는 null
    private static BigDecimal baseQuantity(Row row, BigDecimal unitSize, IngredientUnit unit) {
        if (row.unit() == null) {
            return null;
        }
        return switch (row.unit()) {
            case "g" -> unit == IngredientUnit.G ? unitSize : null;
            case "kg" -> unit == IngredientUnit.G ? unitSize.multiply(GRAMS_PER_KILOGRAM) : null;
            case "개" -> unit == IngredientUnit.PIECE ? unitSize : null;
            // 배추와 양배추는 통째 한 포기를 1개로 관리하고 그 밖의 포기 단위는 자동 변환하지 않음
            case "포기" -> unit == IngredientUnit.PIECE && VEGETABLE_CATEGORY.equals(row.categoryCode())
                    && HEAD_UNIT_ITEMS.contains(row.itemCode()) ? unitSize : null;
            default -> null;
        };
    }

    // YYYYMMDD 조사일 해석, 형식이 다르거나 없는 날짜는 null
    private static LocalDate surveyDate(String value) {
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value, SURVEY_DATE);
        } catch (DateTimeParseException exception) {
            return null;
        }
    }

    // 0보다 큰 숫자만 해석, 미제공과 숫자가 아닌 값 및 0 이하는 null
    private static BigDecimal positive(String value) {
        BigDecimal number = number(value);
        return number != null && number.signum() > 0 ? number : null;
    }

    // 숫자 원문 해석, 미제공과 숫자가 아닌 값은 null이며 0과 음수는 그대로 유지
    private static BigDecimal number(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(value);
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    // 가격 매핑의 aT 조회 조건과 재료 계산 단위, 품종 null은 품종 제한 없음
    public record Condition(
            String seCode,
            String categoryCode,
            String itemCode,
            String varietyCode,
            String gradeCode,
            IngredientUnit unit
    ) {

        // 생성자: 품종 외 조회 조건과 계산 단위의 필수값 검증
        public Condition {
            if (isBlank(seCode) || isBlank(categoryCode) || isBlank(itemCode)
                    || isBlank(gradeCode) || unit == null) {
                throw new IllegalArgumentException("aT 매핑의 구분, 부류, 품목, 등급 코드와 계산 단위는 필수입니다.");
            }
        }

        // 구분, 부류, 품목, 등급 일치와 품종 제한이 있을 때의 품종 일치 확인
        private boolean matches(Row row) {
            return seCode.equals(row.seCode())
                    && categoryCode.equals(row.categoryCode())
                    && itemCode.equals(row.itemCode())
                    && gradeCode.equals(row.gradeCode())
                    && (varietyCode == null || varietyCode.equals(row.varietyCode()));
        }

        // null과 공백뿐인 문자열 확인
        private static boolean isBlank(String value) {
            return value == null || value.isBlank();
        }
    }

    // 직전 가격 이력의 선택 품종과 원본 규격, 이력이 없으면 select에 null 전달
    public record Previous(String varietyCode, String rawUnit, String rawUnitSize) {

        // 품종 코드와 원본 단위 및 규격이 모두 같은 행인지 확인
        private boolean matches(Row row) {
            return Objects.equals(varietyCode, row.varietyCode())
                    && Objects.equals(rawUnit, row.unit())
                    && Objects.equals(rawUnitSize, row.unitSize());
        }
    }

    // aT 응답 한 행의 원문 값, 외부 응답 형식과 분리한 선택 입력
    public record Row(
            String surveyDate,
            String seCode,
            String categoryCode,
            String itemCode,
            String itemName,
            String varietyCode,
            String varietyName,
            String gradeCode,
            String gradeName,
            String unit,
            String unitSize,
            String price,
            String weekAgoPrice
    ) {
    }

    // 가격 이력에 저장할 선택 결과, 지난주 가격은 해석할 수 없으면 null
    public record Selection(
            LocalDate surveyDate,
            BigDecimal price,
            BigDecimal baseQuantity,
            IngredientUnit baseUnit,
            BigDecimal weekAgoPrice,
            String itemCode,
            String itemName,
            String varietyCode,
            String varietyName,
            String gradeCode,
            String gradeName,
            String rawUnit,
            String rawUnitSize
    ) {
    }

    // 해석을 마친 후보와 비교용 단가
    private record Candidate(
            Row row,
            LocalDate surveyDate,
            BigDecimal price,
            BigDecimal baseQuantity,
            IngredientUnit baseUnit,
            BigDecimal unitPrice
    ) {

        // 선택한 행의 원문 코드와 이름, 원본 규격을 보존한 선택 결과 생성
        private Selection toSelection() {
            return new Selection(
                    surveyDate,
                    price,
                    baseQuantity,
                    baseUnit,
                    number(row.weekAgoPrice()),
                    row.itemCode(),
                    row.itemName(),
                    row.varietyCode(),
                    row.varietyName(),
                    row.gradeCode(),
                    row.gradeName(),
                    row.unit(),
                    row.unitSize()
            );
        }
    }
}
