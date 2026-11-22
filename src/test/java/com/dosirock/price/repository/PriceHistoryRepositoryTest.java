package com.dosirock.price.repository;

import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.domain.IngredientCategory;
import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.ingredient.domain.IngredientStorageMethod;
import com.dosirock.ingredient.domain.IngredientUnit;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.price.domain.PriceHistory;
import com.dosirock.price.domain.PriceMapping;
import com.dosirock.price.domain.PriceSource;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

// 실제 PostgreSQL의 가격 이력 조회와 원본 보존, 갱신과 단위 및 저장 제약 검증
@SpringBootTest
@Transactional
class PriceHistoryRepositoryTest {

    private static final LocalDate SURVEY_DATE = LocalDate.of(2026, 11, 3);
    private static final Instant FETCHED_AT = Instant.parse("2026-11-16T06:00:00.123456Z");
    private static final BigDecimal PRICE = new BigDecimal("123456789012345678901234567890.123456789");
    private static final BigDecimal QUANTITY = new BigDecimal("100.123456789");

    @Autowired
    private PriceHistoryRepository priceHistoryRepository;
    @Autowired
    private PriceMappingRepository priceMappingRepository;
    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private short nextDisplayOrder = 900;

    // 고정 소수 자릿수나 문자열 길이에 따른 원본 손실 없이 실제 DB에서 복원되는지 확인
    @ParameterizedTest
    @EnumSource(IngredientUnit.class)
    @DisplayName("가격 이력의 소수와 조사일 및 원본 선택 정보 보존")
    void 가격_이력의_소수와_조사일_및_원본_선택_정보_보존(IngredientUnit unit) {
        PriceMapping mapping = 매핑(unit, PriceSource.AT);
        String longText = "외부자료".repeat(100);
        PriceHistory saved = priceHistoryRepository.saveAndFlush(
                new PriceHistory(
                        mapping,
                        SURVEY_DATE,
                        PRICE, QUANTITY,
                        unit,
                        new BigDecimal("-12.34567"),
                        FETCHED_AT,
                        longText,
                        "https://example.com/" + longText,
                        "001",
                        "선택품목",
                        "00",
                        "선택품종",
                        "01",
                        "선택등급",
                        longText,
                        "000100.123456789"
                )
        );
        entityManager.clear();

        PriceHistory found = priceHistoryRepository.findById(saved.getId()).orElseThrow();

        assertThat(found.getMapping().getId()).isEqualTo(mapping.getId());
        assertThat(found.getSurveyDate()).isEqualTo(SURVEY_DATE);
        assertThat(found.getFetchedAt()).isEqualTo(FETCHED_AT);
        assertThat(found.getPrice()).isEqualByComparingTo(PRICE);
        assertThat(found.getBaseQuantity()).isEqualByComparingTo(QUANTITY);
        assertThat(found.getBaseUnit()).isEqualTo(unit);
        assertThat(found.getWeekAgoPrice()).isEqualByComparingTo("-12.34567");
        assertThat(found.getProductName()).isEqualTo(longText);
        assertThat(found.getBasis()).isEqualTo("https://example.com/" + longText);
        assertThat(found.getSelectedItemCode()).isEqualTo("001");
        assertThat(found.getSelectedItemName()).isEqualTo("선택품목");
        assertThat(found.getSelectedVarietyCode()).isEqualTo("00");
        assertThat(found.getSelectedVarietyName()).isEqualTo("선택품종");
        assertThat(found.getSelectedGradeCode()).isEqualTo("01");
        assertThat(found.getSelectedGradeName()).isEqualTo("선택등급");
        assertThat(found.getRawUnit()).isEqualTo(longText);
        assertThat(found.getRawUnitSize()).isEqualTo("000100.123456789");
    }

    // 같은 조사일의 가격 자료 갱신과 다른 조사일의 이력 유지 확인
    @Test
    @DisplayName("동일 조사일 관측값 갱신과 다른 조사일 이력 유지")
    void 동일_조사일_관측값_갱신과_다른_조사일_이력_유지() {
        PriceMapping mapping = 매핑(IngredientUnit.G, PriceSource.AT);
        PriceHistory previous = priceHistoryRepository.saveAndFlush(이력(mapping, SURVEY_DATE.minusDays(1)));
        PriceHistory current = priceHistoryRepository.saveAndFlush(이력(mapping, SURVEY_DATE));

        current.updateObservation(
                new BigDecimal("2345.6789"),
                new BigDecimal("200.5"),
                IngredientUnit.G,
                new BigDecimal("2200.1234"),
                FETCHED_AT.plusSeconds(60),
                "새 제품",
                "새 조사 URL",
                "002",
                "새 품목", "01",
                "새 품종",
                "02",
                "새 등급",
                "kg",
                "0.2005"
        );
        priceHistoryRepository.flush();
        entityManager.clear();

        PriceHistory updated = priceHistoryRepository.findById(current.getId()).orElseThrow();
        PriceHistory kept = priceHistoryRepository.findById(previous.getId()).orElseThrow();
        assertThat(updated.getMapping().getId()).isEqualTo(mapping.getId());
        assertThat(updated.getSurveyDate()).isEqualTo(SURVEY_DATE);
        assertThat(updated.getFetchedAt()).isEqualTo(FETCHED_AT.plusSeconds(60));
        assertThat(updated.getPrice()).isEqualByComparingTo("2345.6789");
        assertThat(updated.getBaseQuantity()).isEqualByComparingTo("200.5");
        assertThat(updated.getWeekAgoPrice()).isEqualByComparingTo("2200.1234");
        assertThat(updated.getProductName()).isEqualTo("새 제품");
        assertThat(updated.getBasis()).isEqualTo("새 조사 URL");
        assertThat(updated.getSelectedItemCode()).isEqualTo("002");
        assertThat(updated.getSelectedItemName()).isEqualTo("새 품목");
        assertThat(updated.getSelectedVarietyCode()).isEqualTo("01");
        assertThat(updated.getSelectedVarietyName()).isEqualTo("새 품종");
        assertThat(updated.getSelectedGradeCode()).isEqualTo("02");
        assertThat(updated.getSelectedGradeName()).isEqualTo("새 등급");
        assertThat(updated.getRawUnit()).isEqualTo("kg");
        assertThat(updated.getRawUnitSize()).isEqualTo("0.2005");
        assertThat(kept.getSurveyDate()).isEqualTo(SURVEY_DATE.minusDays(1));
        assertThat(kept.getPrice()).isEqualByComparingTo(PRICE);
        assertThat(kept.getBaseQuantity()).isEqualByComparingTo(QUANTITY);
        assertThat(kept.getBasis()).isEqualTo("기존 조사 근거");
    }

    // 갱신 자료에 없는 제품명, 품목 정보와 규격의 null 반영 확인
    @Test
    @DisplayName("관측값 갱신 시 미제공 선택 정보의 null 반영")
    void 관측값_갱신_시_미제공_선택_정보의_null_반영() {
        PriceHistory saved = priceHistoryRepository.saveAndFlush(이력(매핑(IngredientUnit.G, PriceSource.AT), SURVEY_DATE));

        saved.updateObservation(
                PRICE,
                QUANTITY,
                IngredientUnit.G,
                null,
                FETCHED_AT,
                null,
                "새 근거",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
        priceHistoryRepository.flush();
        entityManager.clear();

        PriceHistory found = priceHistoryRepository.findById(saved.getId()).orElseThrow();
        assertThat(found.getProductName()).isNull();
        assertThat(found.getWeekAgoPrice()).isNull();
        assertThat(found.getSelectedItemCode()).isNull();
        assertThat(found.getSelectedItemName()).isNull();
        assertThat(found.getSelectedVarietyCode()).isNull();
        assertThat(found.getSelectedVarietyName()).isNull();
        assertThat(found.getSelectedGradeCode()).isNull();
        assertThat(found.getSelectedGradeName()).isNull();
        assertThat(found.getRawUnit()).isNull();
        assertThat(found.getRawUnitSize()).isNull();
    }

    // 현재 가격과 다른 규칙으로 지난주 원본의 0과 음수 및 null 보존 확인
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"0", "-12.3456", "12.3456"})
    @DisplayName("지난주 원본 가격의 부호와 null 유지")
    void 지난주_원본_가격의_부호와_null_유지(String value) {
        PriceHistory history = 이력(매핑(IngredientUnit.G, PriceSource.AT), SURVEY_DATE);
        BigDecimal weekAgoPrice = value == null ? null : new BigDecimal(value);
        history.updateObservation(
                PRICE,
                QUANTITY,
                IngredientUnit.G,
                weekAgoPrice,
                FETCHED_AT,
                null,
                "조사 근거",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
        PriceHistory saved = priceHistoryRepository.saveAndFlush(history);
        entityManager.clear();

        BigDecimal found = priceHistoryRepository.findById(saved.getId()).orElseThrow().getWeekAgoPrice();
        if (value == null) {
            assertThat(found).isNull();
        } else {
            assertThat(found).isEqualByComparingTo(weekAgoPrice);
        }
    }

    // 같은 매핑과 조사일의 별도 행 삽입 거부 확인
    @Test
    @DisplayName("동일 매핑과 조사일의 중복 이력 저장 거부")
    void 동일_매핑과_조사일의_중복_이력_저장_거부() {
        PriceMapping mapping = 매핑(IngredientUnit.G, PriceSource.AT);
        priceHistoryRepository.saveAndFlush(이력(mapping, SURVEY_DATE));

        DataIntegrityViolationException exception = assertThrows(DataIntegrityViolationException.class,
                () -> priceHistoryRepository.saveAndFlush(이력(mapping, SURVEY_DATE)));

        assertThat(exception.getMostSpecificCause().getMessage()).contains("uq_price_histories_mapping_survey_date");
    }

    // SQL 직접 입력에도 양수와 유한성 제약이 적용되는지 확인
    @ParameterizedTest
    @CsvSource({
            "price,0", "price,-1", "base_quantity,0", "base_quantity,-1",
            "price,NaN", "price,Infinity", "price,-Infinity",
            "base_quantity,NaN", "base_quantity,Infinity", "base_quantity,-Infinity",
            "week_ago_price,NaN", "week_ago_price,Infinity", "week_ago_price,-Infinity"
    })
    @DisplayName("양수가 아닌 가격과 수량 및 특수 숫자의 DB 저장 거부")
    void 양수가_아닌_가격과_수량_및_특수_숫자의_DB_저장_거부(String column, String value) {
        PriceHistory saved = priceHistoryRepository.saveAndFlush(이력(매핑(IngredientUnit.G, PriceSource.AT), SURVEY_DATE));

        DataIntegrityViolationException exception = assertThrows(DataIntegrityViolationException.class,
                () -> jdbcTemplate.update("UPDATE price_histories SET " + column + " = CAST(? AS NUMERIC) WHERE id = ?",
                        value, saved.getId()));

        assertThat(exception.getMostSpecificCause().getMessage()).contains("chk_price_histories_" + column);
    }

    // 엔티티 검증을 우회한 SQL의 필수값과 단위 코드 및 조사 근거 제약 확인
    @ParameterizedTest
    // SQL 문자열 리터럴의 작은따옴표 보존을 위한 CSV 인용 문자 설정
    @CsvSource(value = {
            "mapping_id,NULL", "survey_date,NULL", "fetched_at,NULL", "price,NULL",
            "base_quantity,NULL", "base_unit,NULL",
            "base_unit,'UNKNOWN'", "basis,''", "basis,'   '"
    }, quoteCharacter = '"')
    @DisplayName("가격 이력의 필수값과 단위 코드 및 조사 근거 위반 거부")
    void 가격_이력의_필수값과_단위_코드_및_조사_근거_위반_거부(String column, String sqlValue) {
        PriceHistory saved = priceHistoryRepository.saveAndFlush(이력(매핑(IngredientUnit.G, PriceSource.AT), SURVEY_DATE));

        DataIntegrityViolationException exception = assertThrows(DataIntegrityViolationException.class,
                () -> jdbcTemplate.update("UPDATE price_histories SET " + column + " = " + sqlValue + " WHERE id = ?",
                        saved.getId()));

        assertThat(exception.getMostSpecificCause().getMessage()).contains(column);
    }

    // 잘못된 수치와 단위의 생성 및 갱신 거부와 기존 가격 자료 유지 확인
    @ParameterizedTest
    @CsvSource(value = {"0,100,G", "-1,100,G", "10,0,G", "10,-1,G", "10,100,ML",
            "NULL,100,G", "10,NULL,G", "10,100,NULL"}, nullValues = "NULL")
    @DisplayName("잘못된 가격 관측값의 생성과 갱신 거부 및 기존 값 유지")
    void 잘못된_가격_관측값의_생성과_갱신_거부_및_기존_값_유지(
            BigDecimal price, BigDecimal quantity, IngredientUnit unit
    ) {
        PriceMapping mapping = 매핑(IngredientUnit.G, PriceSource.AT);
        PriceHistory saved = priceHistoryRepository.saveAndFlush(이력(mapping, SURVEY_DATE));

        assertThrows(IllegalArgumentException.class, () ->
                new PriceHistory(
                        mapping,
                        SURVEY_DATE,
                        price,
                        quantity,
                        unit,
                        null,
                        FETCHED_AT,
                        null,
                        "새 근거",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null));
        assertThrows(IllegalArgumentException.class, () ->
                saved.updateObservation(
                        price,
                        quantity,
                        unit,
                        null,
                        FETCHED_AT.plusSeconds(60),
                        "새 제품",
                        "새 근거",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null));
        priceHistoryRepository.flush();
        entityManager.clear();

        PriceHistory kept = priceHistoryRepository.findById(saved.getId()).orElseThrow();
        assertThat(kept.getPrice()).isEqualByComparingTo(PRICE);
        assertThat(kept.getBaseQuantity()).isEqualByComparingTo(QUANTITY);
        assertThat(kept.getBaseUnit()).isEqualTo(IngredientUnit.G);
        assertThat(kept.getFetchedAt()).isEqualTo(FETCHED_AT);
        assertThat(kept.getBasis()).isEqualTo("기존 조사 근거");
        assertThat(kept.getSelectedItemCode()).isEqualTo("001");
    }

    // API 자료의 근거 생략과 실제 근거 보존 및 갱신 시 null 반영 확인
    @ParameterizedTest
    @CsvSource(value = {
            "AT,NULL", "AT,https://example.com/source",
            "KAPE,NULL", "KAPE,https://example.com/source"
    }, nullValues = "NULL")
    @DisplayName("API 가격의 선택적 조사 근거 저장과 갱신")
    void API_가격의_선택적_조사_근거_저장과_갱신(PriceSource source, String basis) {
        PriceHistory saved = priceHistoryRepository.saveAndFlush(
                new PriceHistory(
                        매핑(IngredientUnit.G, source),
                        SURVEY_DATE,
                        PRICE,
                        QUANTITY,
                        IngredientUnit.G,
                        null,
                        FETCHED_AT,
                        null, basis,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null
                )
        );
        entityManager.clear();

        PriceHistory found = priceHistoryRepository.findById(saved.getId()).orElseThrow();
        assertThat(found.getBasis()).isEqualTo(basis);

        found.updateObservation(
                PRICE, QUANTITY, IngredientUnit.G, null, FETCHED_AT.plusSeconds(60), null, null,
                null, null, null, null, null, null, null, null);
        priceHistoryRepository.flush();
        entityManager.clear();

        PriceHistory updated = priceHistoryRepository.findById(saved.getId()).orElseThrow();
        assertThat(updated.getBasis()).isNull();
        assertThat(updated.getFetchedAt()).isEqualTo(FETCHED_AT.plusSeconds(60));
    }

    // 모든 출처에서 공백 근거의 저장 거부와 기존 가격 자료 유지 확인
    @ParameterizedTest
    @CsvSource({"AT,''", "AT,'   '", "KAPE,''", "KAPE,'   '",
            "REFERENCE_CSV,''", "REFERENCE_CSV,'   '", "REFERENCE_SURVEY,''", "REFERENCE_SURVEY,'   '"})
    @DisplayName("모든 가격 출처의 빈 조사 근거 생성과 갱신 거부")
    void 모든_가격_출처의_빈_조사_근거_생성과_갱신_거부(PriceSource source, String basis) {
        PriceMapping mapping = 매핑(IngredientUnit.G, source);
        PriceHistory saved = priceHistoryRepository.saveAndFlush(이력(mapping, SURVEY_DATE));

        assertThrows(IllegalArgumentException.class, () -> new PriceHistory(
                mapping, SURVEY_DATE, BigDecimal.ONE, BigDecimal.ONE, IngredientUnit.G, null, FETCHED_AT, null, basis,
                null, null, null, null, null, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> saved.updateObservation(
                BigDecimal.ONE, BigDecimal.ONE, IngredientUnit.G, null, FETCHED_AT.plusSeconds(60), null, basis,
                null, null, null, null, null, null, null, null));
        priceHistoryRepository.flush();
        entityManager.clear();

        PriceHistory kept = priceHistoryRepository.findById(saved.getId()).orElseThrow();
        assertThat(kept.getPrice()).isEqualByComparingTo(PRICE);
        assertThat(kept.getFetchedAt()).isEqualTo(FETCHED_AT);
        assertThat(kept.getBasis()).isEqualTo("기존 조사 근거");
    }

    // 모든 출처의 수집 시각과 서버 등록 가격의 조사 근거 누락 시 기존 가격 자료 유지 확인
    @ParameterizedTest
    @CsvSource({
            "AT,fetchedAt", "KAPE,fetchedAt", "REFERENCE_CSV,fetchedAt", "REFERENCE_SURVEY,fetchedAt",
            "REFERENCE_CSV,basis", "REFERENCE_SURVEY,basis"
    })
    @DisplayName("수집 시각과 조사 근거 누락의 생성 및 갱신 거부")
    void 수집_시각과_조사_근거_누락의_생성_및_갱신_거부(PriceSource source, String missing) {
        PriceMapping mapping = 매핑(IngredientUnit.G, source);
        PriceHistory saved = priceHistoryRepository.saveAndFlush(이력(mapping, SURVEY_DATE));
        Instant fetchedAt = missing.equals("fetchedAt") ? null : FETCHED_AT.plusSeconds(60);
        String basis = missing.equals("basis") ? null : "새 근거";

        assertThrows(IllegalArgumentException.class, () -> new PriceHistory(
                mapping, SURVEY_DATE, BigDecimal.ONE, BigDecimal.ONE, IngredientUnit.G, null, fetchedAt, null, basis,
                null, null, null, null, null, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> saved.updateObservation(
                BigDecimal.ONE, BigDecimal.ONE, IngredientUnit.G, null, fetchedAt, null, basis,
                null, null, null, null, null, null, null, null));
        priceHistoryRepository.flush();
        entityManager.clear();

        PriceHistory kept = priceHistoryRepository.findById(saved.getId()).orElseThrow();
        assertThat(kept.getPrice()).isEqualByComparingTo(PRICE);
        assertThat(kept.getBaseQuantity()).isEqualByComparingTo(QUANTITY);
        assertThat(kept.getFetchedAt()).isEqualTo(FETCHED_AT);
        assertThat(kept.getBasis()).isEqualTo("기존 조사 근거");
    }

    // 이력의 소속과 조사일이 없는 객체의 생성 거부 확인
    @Test
    @DisplayName("가격 이력의 매핑과 조사일 누락 거부")
    void 가격_이력의_매핑과_조사일_누락_거부() {
        PriceMapping mapping = 매핑(IngredientUnit.G, PriceSource.AT);

        assertThrows(IllegalArgumentException.class, () -> new PriceHistory(
                null, SURVEY_DATE, PRICE, QUANTITY, IngredientUnit.G, null, FETCHED_AT, null, "근거",
                null, null, null, null, null, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> 이력(mapping, null));
    }

    // aT 이외의 출처에는 지난주 가격을 별도로 복제하지 않는지 확인
    @ParameterizedTest
    @EnumSource(value = PriceSource.class, names = {"KAPE", "REFERENCE_CSV", "REFERENCE_SURVEY"})
    @DisplayName("다른 가격 출처의 지난주 원본 가격 미저장")
    void 다른_가격_출처의_지난주_원본_가격_미저장(PriceSource source) {
        PriceMapping mapping = 매핑(IngredientUnit.G, source);
        PriceHistory history = 이력(mapping, SURVEY_DATE);

        assertThrows(IllegalArgumentException.class, () -> history.updateObservation(
                PRICE, QUANTITY, IngredientUnit.G, BigDecimal.ONE, FETCHED_AT, null, "조사 근거",
                null, null, null, null, null, null, null, null));
        PriceHistory saved = priceHistoryRepository.saveAndFlush(history);
        entityManager.clear();
        assertThat(priceHistoryRepository.findById(saved.getId()).orElseThrow().getWeekAgoPrice()).isNull();
    }

    // 이력이 연결된 매핑 삭제와 존재하지 않는 매핑 참조 거부 확인
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("가격 이력의 매핑 참조 무결성과 삭제 제한")
    void 가격_이력의_매핑_참조_무결성과_삭제_제한(boolean deleteMapping) {
        PriceMapping mapping = 매핑(IngredientUnit.G, PriceSource.AT);
        PriceHistory saved = priceHistoryRepository.saveAndFlush(이력(mapping, SURVEY_DATE));

        DataIntegrityViolationException exception = assertThrows(DataIntegrityViolationException.class, () -> {
            if (deleteMapping) {
                jdbcTemplate.update("DELETE FROM price_mappings WHERE id = ?", mapping.getId());
            } else {
                jdbcTemplate.update("UPDATE price_histories SET mapping_id = -1 WHERE id = ?", saved.getId());
            }
        });

        assertThat(exception.getMostSpecificCause().getMessage()).contains("fk_price_histories_mapping");
    }

    // ID와 수집 시각이 더 큰 과거 자료 및 다른 매핑을 제외하고 최신 조사일 선택 확인
    @Test
    @DisplayName("매핑별 최신 조사일의 가격 이력 조회")
    void 매핑별_최신_조사일의_가격_이력_조회() {
        PriceMapping mapping = 매핑(IngredientUnit.G, PriceSource.AT);
        PriceHistory expected = priceHistoryRepository.saveAndFlush(
                이력(mapping, SURVEY_DATE.plusDays(1)));
        priceHistoryRepository.saveAndFlush(
                이력(mapping, SURVEY_DATE, QUANTITY, FETCHED_AT.plusSeconds(60)));
        priceHistoryRepository.saveAndFlush(
                이력(매핑(IngredientUnit.G, PriceSource.KAPE), SURVEY_DATE.plusDays(2)));
        entityManager.clear();

        List<PriceHistory> found = priceHistoryRepository.findLatestSurveyHistories(List.of(mapping.getId()));

        assertThat(found).extracting(PriceHistory::getId).containsExactly(expected.getId());
        assertThat(found).extracting(PriceHistory::getSurveyDate).containsExactly(SURVEY_DATE.plusDays(1));
    }

    // 서로 다른 최신 조사일의 이력을 매핑별로 선택하고 요청 밖 매핑과 이력 부재를 구분하는지 확인
    @Test
    @DisplayName("여러 매핑의 최신 이력 일괄 조회와 요청 범위 유지")
    void 여러_매핑의_최신_이력_일괄_조회와_요청_범위_유지() {
        PriceMapping first = 매핑(IngredientUnit.G, PriceSource.AT);
        PriceMapping second = 매핑(IngredientUnit.G, PriceSource.KAPE);
        PriceMapping withoutHistory = 매핑(IngredientUnit.G, PriceSource.AT);
        PriceHistory firstLatest = priceHistoryRepository.saveAndFlush(이력(first, SURVEY_DATE.plusDays(1)));
        priceHistoryRepository.saveAndFlush(이력(first, SURVEY_DATE));
        PriceHistory secondLatest = priceHistoryRepository.saveAndFlush(이력(second, SURVEY_DATE.plusDays(3)));
        priceHistoryRepository.saveAndFlush(이력(second, SURVEY_DATE.plusDays(2)));
        priceHistoryRepository.saveAndFlush(이력(매핑(IngredientUnit.G, PriceSource.AT), SURVEY_DATE.plusDays(4)));
        entityManager.clear();

        assertThat(priceHistoryRepository.findLatestSurveyHistories(List.of(
                first.getId(),
                second.getId(),
                withoutHistory.getId()
        )))
                .extracting(PriceHistory::getId)
                .containsExactlyInAnyOrder(firstLatest.getId(), secondLatest.getId());
    }

    // 매핑과 지정 조사일이 정확히 일치하는 이력만 조회하고 인접 날짜로 대체하지 않는지 확인
    @Test
    @DisplayName("매핑과 지정 조사일의 가격 이력 조회")
    void 매핑과_지정_조사일의_가격_이력_조회() {
        PriceMapping mapping = 매핑(IngredientUnit.G, PriceSource.AT);
        PriceHistory expected = priceHistoryRepository.saveAndFlush(이력(mapping, SURVEY_DATE));
        priceHistoryRepository.saveAndFlush(이력(mapping, SURVEY_DATE.plusDays(2)));
        priceHistoryRepository.saveAndFlush(
                이력(매핑(IngredientUnit.G, PriceSource.KAPE), SURVEY_DATE));
        entityManager.clear();

        PriceHistory found = priceHistoryRepository.findByMappingIdAndSurveyDate(mapping.getId(), SURVEY_DATE)
                .orElseThrow();

        assertThat(found.getId()).isEqualTo(expected.getId());
        assertThat(priceHistoryRepository.findByMappingIdAndSurveyDate(
                mapping.getId(), SURVEY_DATE.plusDays(1))).isEmpty();
    }

    // 100과 100.000은 같은 수량으로 조회하고 다른 수량과 단위, 매핑 및 조사일은 제외하는지 확인
    @ParameterizedTest
    @CsvSource({"100,G,true", "100.000,G,true", "100.001,G,false", "100,ML,false"})
    @DisplayName("기준 수량의 값과 단위가 일치하는 비교 가격 조회")
    void 기준_수량의_값과_단위가_일치하는_비교_가격_조회(
            BigDecimal quantity, IngredientUnit unit, boolean matches
    ) {
        PriceMapping mapping = 매핑(IngredientUnit.G, PriceSource.AT);
        PriceHistory expected = priceHistoryRepository.saveAndFlush(
                이력(mapping, SURVEY_DATE, new BigDecimal("100"), FETCHED_AT));
        priceHistoryRepository.saveAndFlush(
                이력(mapping, SURVEY_DATE.plusDays(1), new BigDecimal("100"), FETCHED_AT));
        priceHistoryRepository.saveAndFlush(
                이력(매핑(IngredientUnit.G, PriceSource.KAPE), SURVEY_DATE,
                        new BigDecimal("100"), FETCHED_AT));
        entityManager.clear();

        Optional<PriceHistory> found = priceHistoryRepository.findByMappingIdAndSurveyDateAndBaseQuantityAndBaseUnit(
                mapping.getId(), SURVEY_DATE, quantity, unit);

        if (matches) {
            assertThat(found).isPresent();
            assertThat(found.orElseThrow().getId()).isEqualTo(expected.getId());
        } else {
            assertThat(found).isEmpty();
        }
        assertThat(priceHistoryRepository.findByMappingIdAndSurveyDateAndBaseQuantityAndBaseUnit(
                mapping.getId(), SURVEY_DATE.minusDays(1), quantity, unit)).isEmpty();
    }

    // 다른 매핑에 같은 날짜의 가격이 있어도 이력이 없는 매핑에는 빈 결과 반환 확인
    @Test
    @DisplayName("이력이 없는 매핑의 가격 조회 결과 부재")
    void 이력이_없는_매핑의_가격_조회_결과_부재() {
        PriceMapping withoutHistory = 매핑(IngredientUnit.G, PriceSource.AT);
        priceHistoryRepository.saveAndFlush(
                이력(매핑(IngredientUnit.G, PriceSource.KAPE), SURVEY_DATE));
        entityManager.clear();

        assertThat(priceHistoryRepository.findLatestSurveyHistories(List.of(withoutHistory.getId()))).isEmpty();
        assertThat(priceHistoryRepository.findByMappingIdAndSurveyDate(
                withoutHistory.getId(), SURVEY_DATE)).isEmpty();
        assertThat(priceHistoryRepository.findByMappingIdAndSurveyDateAndBaseQuantityAndBaseUnit(
                withoutHistory.getId(), SURVEY_DATE, QUANTITY, IngredientUnit.G)).isEmpty();
    }

    // 출처별 이력 존재 여부를 다른 출처의 이력과 구분해 확인, 기존 aT와 KAPE 이력은 테스트 트랜잭션 안에서만 삭제
    @Test
    @DisplayName("가격 출처별 이력 존재 확인")
    void 가격_출처별_이력_존재_확인() {
        jdbcTemplate.update("""
                DELETE FROM price_histories
                WHERE mapping_id IN (SELECT id FROM price_mappings WHERE source IN ('AT', 'KAPE'))
                """);
        priceHistoryRepository.saveAndFlush(이력(매핑(IngredientUnit.G, PriceSource.AT), SURVEY_DATE));

        assertThat(priceHistoryRepository.existsByMappingSource(PriceSource.AT)).isTrue();
        assertThat(priceHistoryRepository.existsByMappingSource(PriceSource.KAPE)).isFalse();
        assertThat(priceHistoryRepository.existsByMappingSource(PriceSource.REFERENCE_CSV)).isTrue();
    }

    // 기존 초기 데이터와 겹치지 않는 이름과 분류 내 순서로 테스트 매핑 생성
    private PriceMapping 매핑(IngredientUnit unit, PriceSource source) {
        Ingredient ingredient = ingredientRepository.saveAndFlush(new Ingredient(
                "가격테스트재료-" + UUID.randomUUID(), IngredientCategory.OTHER, unit,
                (short) 0, IngredientManagementType.QUANTITY, IngredientStorageMethod.REFRIGERATED,
                7, nextDisplayOrder++
        ));
        PriceMapping mapping = switch (source) {
            case AT -> new PriceMapping(
                    ingredient,
                    source,
                    "02",
                    "200",
                    "242",
                    "04",
                    "01",
                    null,
                    null,
                    null
            );
            case KAPE -> new PriceMapping(
                    ingredient,
                    source,
                    null,
                    null,
                    null,
                    null,
                    null,
                    "01",
                    "001",
                    "테스트구분"
            );
            case REFERENCE_CSV, REFERENCE_SURVEY ->
                    new PriceMapping(
                            ingredient,
                            source,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null
                    );
        };
        return priceMappingRepository.saveAndFlush(mapping);
    }

    // 조사일별 갱신과 보존을 비교할 기본 가격 자료 구성
    private PriceHistory 이력(PriceMapping mapping, LocalDate surveyDate) {
        return 이력(mapping, surveyDate, QUANTITY, FETCHED_AT);
    }

    // 수량과 수집 시각이 서로 다른 조회 검증용 가격 자료 구성
    private PriceHistory 이력(
            PriceMapping mapping, LocalDate surveyDate, BigDecimal quantity, Instant fetchedAt
    ) {
        return new PriceHistory(
                mapping,
                surveyDate,
                PRICE,
                quantity,
                mapping.getIngredient().getUnit(),
                null,
                fetchedAt,
                "기준 제품",
                "기존 조사 근거",
                "001",
                "기존 품목",
                "00",
                "기존 품종",
                "01",
                "기존 등급",
                "g",
                quantity.toPlainString()
        );
    }
}
