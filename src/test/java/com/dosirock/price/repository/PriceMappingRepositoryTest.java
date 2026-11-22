package com.dosirock.price.repository;

import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.domain.IngredientCategory;
import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.ingredient.domain.IngredientStorageMethod;
import com.dosirock.ingredient.domain.IngredientUnit;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.price.domain.PriceMapping;
import com.dosirock.price.domain.PriceSource;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceUnitUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

// 실제 PostgreSQL의 가격 매핑 저장과 조회, 출처별 조건과 중복 및 삭제 제약 검증
@SpringBootTest
@Transactional // 테스트 재료와 매핑만 롤백하고 기존 초기 데이터 유지
class PriceMappingRepositoryTest {

    @Autowired
    private PriceMappingRepository priceMappingRepository;
    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    // 기존 분류 내 순서와 겹치지 않는 테스트용 값, 같은 테스트 안에서는 증가
    private short nextDisplayOrder = 900;

    // 출처별 조건과 선행 0이 DB에서 그대로 복원되는지 확인
    @ParameterizedTest
    @EnumSource(PriceSource.class)
    @DisplayName("출처별 가격 매핑의 저장과 조회 및 코드 원문 보존")
    void 출처별_가격_매핑의_저장과_조회_및_코드_원문_보존(PriceSource source) {
        Ingredient ingredient = 재료();
        PriceMapping saved = priceMappingRepository.saveAndFlush(매핑(ingredient, source));
        entityManager.clear();

        PriceMapping found = priceMappingRepository.findById(saved.getId()).orElseThrow();

        assertThat(found.getIngredient().getId()).isEqualTo(ingredient.getId());
        assertThat(found.getSource()).isEqualTo(source);
        assertThat(found.getAtSeCode()).isEqualTo(source == PriceSource.AT ? "02" : null);
        assertThat(found.getAtCategoryCode()).isEqualTo(source == PriceSource.AT ? "200" : null);
        assertThat(found.getAtItemCode()).isEqualTo(source == PriceSource.AT ? "242" : null);
        assertThat(found.getAtVarietyCode()).isEqualTo(source == PriceSource.AT ? "04" : null);
        assertThat(found.getAtGradeCode()).isEqualTo(source == PriceSource.AT ? "01" : null);
        assertThat(found.getKapeJudgeKind()).isEqualTo(source == PriceSource.KAPE ? "01" : null);
        assertThat(found.getKapeItemCode()).isEqualTo(source == PriceSource.KAPE ? "001" : null);
        assertThat(found.getKapeGradeName()).isEqualTo(source == PriceSource.KAPE ? "테스트구분" : null);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT source FROM price_mappings WHERE id = ?", String.class, found.getId()
        )).isEqualTo(source.name());
    }

    // 품종 제한이 없는 aT 매핑의 null 유지 확인
    @Test
    @DisplayName("aT 품종 제한 없는 매핑의 저장")
    void aT_품종_제한_없는_매핑의_저장() {
        PriceMapping saved = priceMappingRepository.saveAndFlush(new PriceMapping(
                재료(),
                PriceSource.AT,
                "02",
                "200",
                "242",
                null,
                "01",
                null,
                null,
                null
        ));
        entityManager.clear();

        assertThat(priceMappingRepository.findById(saved.getId())
                .orElseThrow().getAtVarietyCode()).isNull();
    }

    // 같은 재료에 출처가 다른 매핑도 두 개 저장할 수 없는지 확인
    @Test
    @DisplayName("같은 재료의 가격 매핑 중복 저장 거부")
    void 같은_재료의_가격_매핑_중복_저장_거부() {
        Ingredient ingredient = 재료();
        priceMappingRepository.saveAndFlush(매핑(ingredient, PriceSource.AT));

        DataIntegrityViolationException exception = assertThrows(DataIntegrityViolationException.class,
                () -> priceMappingRepository.saveAndFlush(매핑(ingredient, PriceSource.REFERENCE_CSV)));

        assertThat(exception.getMostSpecificCause().getMessage()).contains("uq_price_mappings_ingredient");
    }

    // 품목 코드를 공유하는 서로 다른 재료의 매핑 저장 확인
    @Test
    @DisplayName("서로 다른 재료의 동일 외부 품목 코드 허용")
    void 서로_다른_재료의_동일_외부_품목_코드_허용() {
        PriceMapping first = priceMappingRepository.saveAndFlush(매핑(재료(), PriceSource.AT));
        PriceMapping second = priceMappingRepository.saveAndFlush(매핑(재료(), PriceSource.AT));
        entityManager.clear();

        assertThat(priceMappingRepository.findAllById(List.of(first.getId(), second.getId())))
                .hasSize(2).extracting(PriceMapping::getAtItemCode).containsOnly("242");
    }

    // 엔티티 생성 경로를 우회한 SQL 입력에도 출처별 필수와 NULL 조건 적용 확인
    @ParameterizedTest
    @CsvSource(value = {
            "AT,at_se_code,NULL", "AT,at_category_code,NULL", "AT,at_item_code,NULL", "AT,at_grade_code,NULL",
            "KAPE,kape_judge_kind,NULL", "KAPE,kape_item_code,NULL", "KAPE,kape_grade_name,NULL",
            "AT,kape_judge_kind,x", "AT,kape_item_code,x", "AT,kape_grade_name,x",
            "KAPE,at_se_code,x", "KAPE,at_category_code,x", "KAPE,at_item_code,x",
            "KAPE,at_variety_code,x", "KAPE,at_grade_code,x",
            "REFERENCE_CSV,at_se_code,x", "REFERENCE_CSV,at_category_code,x", "REFERENCE_CSV,at_item_code,x",
            "REFERENCE_CSV,at_variety_code,x", "REFERENCE_CSV,at_grade_code,x",
            "REFERENCE_CSV,kape_judge_kind,x", "REFERENCE_CSV,kape_item_code,x", "REFERENCE_CSV,kape_grade_name,x",
            "REFERENCE_SURVEY,at_se_code,x", "REFERENCE_SURVEY,at_category_code,x", "REFERENCE_SURVEY,at_item_code,x",
            "REFERENCE_SURVEY,at_variety_code,x", "REFERENCE_SURVEY,at_grade_code,x",
            "REFERENCE_SURVEY,kape_judge_kind,x", "REFERENCE_SURVEY,kape_item_code,x",
            "REFERENCE_SURVEY,kape_grade_name,x"
    }, nullValues = "NULL")
    @DisplayName("출처별 조회 조건 위반의 DB 저장 거부")
    void 출처별_조회_조건_위반의_DB_저장_거부(PriceSource source, String column, String value) {
        PriceMapping saved = priceMappingRepository.saveAndFlush(매핑(재료(), source));

        DataIntegrityViolationException exception = assertThrows(DataIntegrityViolationException.class,
                () -> jdbcTemplate.update("UPDATE price_mappings SET " + column + " = ? WHERE id = ?",
                        value, saved.getId()));

        assertThat(exception.getMostSpecificCause().getMessage()).contains("chk_price_mappings_source_conditions");
    }

    // 조회 조건에 공백만 있는 문자열이 입력된 경우의 저장 거부 확인
    @ParameterizedTest
    @CsvSource({"AT,at_item_code", "AT,at_variety_code", "KAPE,kape_grade_name"})
    @DisplayName("가격 조회 조건의 공백 문자열 저장 거부")
    void 가격_조회_조건의_공백_문자열_저장_거부(PriceSource source, String column) {
        PriceMapping saved = priceMappingRepository.saveAndFlush(매핑(재료(), source));

        DataIntegrityViolationException exception = assertThrows(DataIntegrityViolationException.class,
                () -> jdbcTemplate.update("UPDATE price_mappings SET " + column + " = '   ' WHERE id = ?",
                        saved.getId()));

        assertThat(exception.getMostSpecificCause().getMessage()).contains("chk_price_mappings_source_conditions");
    }

    // 필수 연결과 출처의 NOT NULL 제약 확인
    @ParameterizedTest
    @ValueSource(strings = {"ingredient_id", "source"})
    @DisplayName("가격 매핑 필수값 누락의 DB 저장 거부")
    void 가격_매핑_필수값_누락의_DB_저장_거부(String column) {
        PriceMapping saved = priceMappingRepository.saveAndFlush(매핑(재료(), PriceSource.AT));

        DataIntegrityViolationException exception = assertThrows(DataIntegrityViolationException.class,
                () -> jdbcTemplate.update("UPDATE price_mappings SET " + column + " = NULL WHERE id = ?",
                        saved.getId()));

        assertThat(exception.getMostSpecificCause().getMessage()).contains(column);
    }

    // 정의되지 않은 가격 출처 코드의 SQL 입력 거부 확인
    @Test
    @DisplayName("정의되지 않은 가격 출처의 DB 저장 거부")
    void 정의되지_않은_가격_출처의_DB_저장_거부() {
        PriceMapping saved = priceMappingRepository.saveAndFlush(매핑(재료(), PriceSource.AT));

        DataIntegrityViolationException exception = assertThrows(DataIntegrityViolationException.class,
                () -> jdbcTemplate.update("UPDATE price_mappings SET source = 'UNKNOWN' WHERE id = ?", saved.getId()));

        assertThat(exception.getMostSpecificCause().getMessage()).contains("chk_price_mappings_source");
    }

    // 유효하지 않은 재료 FK와 연결된 재료의 삭제 모두 거부되는지 확인
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("가격 매핑의 재료 참조 무결성과 삭제 제한")
    void 가격_매핑의_재료_참조_무결성과_삭제_제한(boolean deleteIngredient) {
        Ingredient ingredient = 재료();
        PriceMapping saved = priceMappingRepository.saveAndFlush(매핑(ingredient, PriceSource.AT));

        DataIntegrityViolationException exception = assertThrows(DataIntegrityViolationException.class, () -> {
            if (deleteIngredient) {
                jdbcTemplate.update("DELETE FROM ingredients WHERE id = ?", ingredient.getId());
            } else {
                jdbcTemplate.update("UPDATE price_mappings SET ingredient_id = -1 WHERE id = ?", saved.getId());
            }
        });

        assertThat(exception.getMostSpecificCause().getMessage()).contains("fk_price_mappings_ingredient");
    }

    // 출처와 맞지 않는 조건을 DB 저장 전에 엔티티 생성 단계에서 거부하는지 확인
    @Test
    @DisplayName("잘못된 가격 매핑의 엔티티 생성 거부")
    void 잘못된_가격_매핑의_엔티티_생성_거부() {
        Ingredient ingredient = 재료();

        assertThrows(IllegalArgumentException.class, () -> new PriceMapping(
                null,
                PriceSource.REFERENCE_CSV,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null
        ));
        assertThrows(IllegalArgumentException.class, () -> new PriceMapping(
                ingredient,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null
        ));
        assertThrows(IllegalArgumentException.class, () -> new PriceMapping(
                ingredient,
                PriceSource.AT,
                "02",
                "200",
                " ",
                null,
                "01",
                null,
                null,
                null
        ));
        assertThrows(IllegalArgumentException.class, () -> new PriceMapping(
                ingredient,
                PriceSource.KAPE,
                "02",
                null,
                null,
                null,
                null,
                "01",
                "001",
                "테스트구분"
        ));
        assertThrows(IllegalArgumentException.class, () -> new PriceMapping(
                ingredient,
                PriceSource.REFERENCE_SURVEY,
                null,
                null,
                "001",
                null,
                null,
                null,
                null,
                null
        ));
    }

    // 재료 ID에 해당하는 대표 매핑만 조회하는지 확인
    @Test
    @DisplayName("재료별 대표 가격 매핑 조회")
    void 재료별_대표_가격_매핑_조회() {
        Ingredient ingredient = 재료();
        PriceMapping expected = priceMappingRepository.saveAndFlush(매핑(ingredient, PriceSource.AT));
        priceMappingRepository.saveAndFlush(매핑(재료(), PriceSource.KAPE));
        entityManager.clear();

        PriceMapping found = priceMappingRepository.findByIngredientId(ingredient.getId())
                .orElseThrow();

        assertThat(found.getId()).isEqualTo(expected.getId());
    }

    // 초기 데이터와 요청 범위 밖 매핑을 제외하고 지정한 재료들의 매핑만 반환하는지 확인
    @Test
    @DisplayName("재료 ID 목록의 대표 가격 매핑 일괄 조회")
    void 재료_ID_목록의_대표_가격_매핑_일괄_조회() {
        Ingredient firstIngredient = 재료();
        Ingredient secondIngredient = 재료();
        Ingredient withoutMapping = 재료();
        PriceMapping first = priceMappingRepository.saveAndFlush(매핑(firstIngredient, PriceSource.AT));
        PriceMapping second = priceMappingRepository.saveAndFlush(매핑(secondIngredient, PriceSource.KAPE));
        priceMappingRepository.saveAndFlush(매핑(재료(), PriceSource.AT));
        entityManager.clear();

        assertThat(priceMappingRepository.findAllByIngredientIdIn(List.of(
                firstIngredient.getId(),
                secondIngredient.getId(),
                withoutMapping.getId()
        )))
                .extracting(PriceMapping::getId)
                .containsExactlyInAnyOrder(first.getId(), second.getId());
        assertThat(priceMappingRepository.findAllByIngredientIdIn(List.of(withoutMapping.getId()))).isEmpty();
    }

    // 하나의 출처를 지정해 해당 출처의 모든 매핑만 반환하는지 확인
    @ParameterizedTest
    @EnumSource(PriceSource.class)
    @DisplayName("단일 출처의 가격 매핑 목록 조회")
    void 단일_출처의_가격_매핑_목록_조회(PriceSource source) {
        PriceMapping first = priceMappingRepository.saveAndFlush(매핑(재료(), source));
        PriceMapping second = priceMappingRepository.saveAndFlush(매핑(재료(), source));
        for (PriceSource other : PriceSource.values()) {
            if (other != source) {
                priceMappingRepository.saveAndFlush(매핑(재료(), other));
            }
        }
        entityManager.clear();

        assertThat(priceMappingRepository.findAllBySourceIn(List.of(source)))
                .allMatch(mapping -> mapping.getSource() == source)
                .extracting(PriceMapping::getId)
                .contains(first.getId(), second.getId());
    }

    // 외부 수집 출처 AT와 KAPE만 조회하고 서버 등록 기준가격은 제외하는지 확인
    @Test
    @DisplayName("외부 수집 대상의 가격 매핑 조회")
    void 외부_수집_대상의_가격_매핑_조회() {
        PriceMapping at = priceMappingRepository.saveAndFlush(매핑(재료(), PriceSource.AT));
        PriceMapping kape = priceMappingRepository.saveAndFlush(매핑(재료(), PriceSource.KAPE));
        PriceMapping csv = priceMappingRepository.saveAndFlush(매핑(재료(), PriceSource.REFERENCE_CSV));
        PriceMapping survey = priceMappingRepository.saveAndFlush(매핑(재료(), PriceSource.REFERENCE_SURVEY));
        entityManager.clear();

        assertThat(priceMappingRepository.findAllBySourceIn(List.of(PriceSource.AT, PriceSource.KAPE)))
                .extracting(PriceMapping::getId)
                .contains(at.getId(), kape.getId())
                .doesNotContain(csv.getId(), survey.getId());
    }

    // 다른 재료의 매핑이 있어도 매핑이 없는 재료에는 빈 결과를 반환하는지 확인
    @Test
    @DisplayName("가격 매핑 조회 대상 부재의 빈 결과")
    void 가격_매핑_조회_대상_부재의_빈_결과() {
        Ingredient withoutMapping = 재료();
        priceMappingRepository.saveAndFlush(매핑(재료(), PriceSource.AT));
        entityManager.clear();

        assertThat(priceMappingRepository.findByIngredientId(withoutMapping.getId())).isEmpty();
    }

    // 기존 로딩 상태를 비운 뒤 매핑 조회만으로 재료 로딩 여부 확인
    @Test
    @DisplayName("출처별 매핑 조회의 재료 함께 조회")
    void 출처별_매핑_조회의_재료_함께_조회() {
        PriceMapping saved = priceMappingRepository.saveAndFlush(매핑(재료(), PriceSource.AT));
        entityManager.clear();

        List<PriceMapping> found = priceMappingRepository.findAllBySourceIn(List.of(PriceSource.AT));

        PersistenceUnitUtil persistence = entityManager.getEntityManagerFactory().getPersistenceUnitUtil();
        assertThat(found).allSatisfy(mapping ->
                assertThat(persistence.isLoaded(mapping, "ingredient")).isTrue()
        );
        assertThat(found).extracting(PriceMapping::getId).contains(saved.getId());
    }

    // 기존 58종의 이름과 카테고리 내 순서를 건드리지 않는 테스트 재료 생성
    private Ingredient 재료() {
        return ingredientRepository.saveAndFlush(new Ingredient(
                "가격테스트재료-" + UUID.randomUUID(), IngredientCategory.VEGETABLE, IngredientUnit.G,
                (short) 0, IngredientManagementType.QUANTITY, IngredientStorageMethod.REFRIGERATED,
                7, nextDisplayOrder++
        ));
    }

    // 실제 초기 데이터와 구분되는 출처별 테스트 조회 조건 구성
    private PriceMapping 매핑(Ingredient ingredient, PriceSource source) {
        return switch (source) {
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
    }
}
