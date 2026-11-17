package com.dosirock.ingredient.repository;

import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.domain.IngredientCategory;
import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.ingredient.domain.IngredientStorageMethod;
import com.dosirock.ingredient.domain.IngredientUnit;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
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

// 재료 기준 정보의 PostgreSQL 매핑, 목록 정렬과 DB 제약 검증
@SpringBootTest
@Transactional // 테스트 메서드 종료 시 DB 변경 내용 롤백
class IngredientRepositoryTest {

    @Autowired
    private IngredientRepository ingredientRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    // 실제 시드의 개수와 ID에 의존하지 않는 테스트 목록 구성
    @BeforeEach
    void 테스트_목록_초기화() {
        // 가격이 연결된 재료의 삭제를 위한 이력, 매핑, 재료 순서 정리
        jdbcTemplate.update("DELETE FROM price_histories");
        jdbcTemplate.update("DELETE FROM price_mappings");
        ingredientRepository.deleteAllInBatch();
    }

    // 저장 객체 대신 DB에서 다시 읽은 재료 필드와 보관 방법 확인
    @ParameterizedTest
    @EnumSource(IngredientStorageMethod.class)
    @DisplayName("수량 재료의 기준 정보 저장 및 조회")
    void 수량_재료의_기준_정보_저장_및_조회(IngredientStorageMethod storageMethod) {
        Ingredient saved = ingredientRepository.saveAndFlush(new Ingredient(
                "테스트재료" + UUID.randomUUID(), IngredientCategory.VEGETABLE, IngredientUnit.G,
                (short) 0, IngredientManagementType.QUANTITY, storageMethod, 7, (short) 1
        ));

        entityManager.clear();
        Ingredient found = ingredientRepository.findById(saved.getId()).orElseThrow();

        assertThat(found.getId()).isPositive().isEqualTo(saved.getId());
        assertThat(found.getName()).isEqualTo(saved.getName());
        assertThat(found.getCategory()).isEqualTo(IngredientCategory.VEGETABLE);
        assertThat(found.getUnit()).isEqualTo(IngredientUnit.G);
        assertThat(found.getDecimalPlaces()).isZero();
        assertThat(found.getManagementType()).isEqualTo(IngredientManagementType.QUANTITY);
        assertThat(found.getStorageMethod()).isEqualTo(storageMethod);
        assertThat(found.getStorageDays()).isEqualTo(7);
        assertThat(found.getDisplayOrder()).isEqualTo((short) 1);
    }

    // 모든 분류 코드의 DB 저장과 Enum 복원 확인
    @ParameterizedTest
    @EnumSource(IngredientCategory.class)
    @DisplayName("재료 분류별 저장 및 조회")
    void 재료_분류별_저장_및_조회(IngredientCategory category) {
        boolean basic = category == IngredientCategory.BASIC;
        Ingredient saved = ingredientRepository.saveAndFlush(new Ingredient(
                "테스트재료" + UUID.randomUUID(), category, IngredientUnit.G, (short) 0,
                basic ? IngredientManagementType.PRESENCE : IngredientManagementType.QUANTITY,
                basic ? null : IngredientStorageMethod.REFRIGERATED, basic ? null : 7, (short) 1
        ));

        entityManager.clear();

        assertThat(ingredientRepository.findById(saved.getId())
                .orElseThrow().getCategory()).isEqualTo(category);
    }

    // DB의 단위 코드와 화면 및 계산에 사용할 공통 단위 표기 구분 확인
    @ParameterizedTest
    @CsvSource({"G,g", "ML,ml", "PIECE,개"})
    @DisplayName("계산 단위 코드 저장과 공통 표기 유지")
    void 계산_단위_코드_저장과_공통_표기_유지(IngredientUnit unit, String symbol) {
        Ingredient saved = ingredientRepository.saveAndFlush(new Ingredient(
                "테스트재료" + UUID.randomUUID(), IngredientCategory.OTHER, unit, (short) 0,
                IngredientManagementType.QUANTITY, IngredientStorageMethod.REFRIGERATED, 7, (short) 1
        ));

        entityManager.clear();
        Ingredient found = ingredientRepository.findById(saved.getId()).orElseThrow();

        assertThat(found.getUnit()).isEqualTo(unit);
        assertThat(found.getUnit().getSymbol()).isEqualTo(symbol);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT unit FROM ingredients WHERE id = ?", String.class, saved.getId()
        )).isEqualTo(unit.name());
    }

    // 기본 재료의 계산 단위와 정수 정밀도 유지 및 보관 정보 미저장 확인
    @Test
    @DisplayName("기본 재료의 정수 정밀도와 보관 정보 null 유지")
    void 기본_재료의_정수_정밀도와_보관_정보_null_유지() {
        Ingredient saved = ingredientRepository.saveAndFlush(기본_재료());

        entityManager.clear();
        Ingredient found = ingredientRepository.findById(saved.getId()).orElseThrow();

        assertThat(found.getCategory()).isEqualTo(IngredientCategory.BASIC);
        assertThat(found.getManagementType()).isEqualTo(IngredientManagementType.PRESENCE);
        assertThat(found.getUnit()).isEqualTo(IngredientUnit.ML);
        assertThat(found.getDecimalPlaces()).isZero();
        assertThat(found.getStorageMethod()).isNull();
        assertThat(found.getStorageDays()).isNull();
    }

    // 정수와 소수점 1자리 정밀도의 허용 확인
    @ParameterizedTest
    @ValueSource(shorts = {0, 1})
    @DisplayName("허용 수량 정밀도의 저장")
    void 허용_수량_정밀도의_저장(short decimalPlaces) {
        Ingredient saved = ingredientRepository.saveAndFlush(
                new Ingredient(
                        "테스트재료" + UUID.randomUUID(),
                        IngredientCategory.VEGETABLE,
                        IngredientUnit.PIECE,
                        decimalPlaces,
                        IngredientManagementType.QUANTITY,
                        IngredientStorageMethod.REFRIGERATED,
                        7, (short) 1
                )
        );

        entityManager.clear();

        assertThat(ingredientRepository.findById(saved.getId())
                .orElseThrow().getDecimalPlaces())
                .isEqualTo(decimalPlaces);
    }

    // 생성된 ID 순서와 다른 화면 표시 순서의 전체 목록 조회 확인
    @Test
    @DisplayName("재료 전체 목록의 표시 순서 오름차순 조회")
    void 재료_전체_목록의_표시_순서_오름차순_조회() {
        Ingredient first = ingredientRepository.saveAndFlush(수량_재료("호박", (short) 2));
        Ingredient second = ingredientRepository.saveAndFlush(수량_재료("감자", (short) 1));
        entityManager.clear();

        List<Ingredient> found = ingredientRepository.findAllByOrderByCategoryAscDisplayOrderAsc();

        assertThat(found).extracting(Ingredient::getId).containsExactly(second.getId(), first.getId());
    }

    // 등록된 재료가 없는 경우 빈 목록 반환 확인
    @Test
    @DisplayName("등록된 재료가 없는 경우 빈 목록 조회")
    void 등록된_재료가_없는_경우_빈_목록_조회() {
        assertThat(ingredientRepository.findAllByOrderByCategoryAscDisplayOrderAsc()).isEmpty();
    }

    // 같은 재료 이름의 두 번째 저장 거부 확인
    @Test
    @DisplayName("중복 재료 이름 저장 거부")
    void 중복_재료_이름_저장_거부() {
        String name = "테스트재료" + UUID.randomUUID();
        ingredientRepository.saveAndFlush(수량_재료(name, (short) 1));

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> ingredientRepository.saveAndFlush(수량_재료(name, (short) 2))
        );

        // 제약 위반 이후 같은 트랜잭션의 추가 DB 작업 없이 예외만 확인
        assertThat(exception.getMostSpecificCause().getMessage()).contains("uq_ingredients_name");
    }

    // 같은 카테고리에서 같은 표시 위치를 사용하는 재료의 저장 거부 확인
    @Test
    @DisplayName("같은 카테고리의 중복 표시 순서 저장 거부")
    void 같은_카테고리의_중복_표시_순서_저장_거부() {
        ingredientRepository.saveAndFlush(수량_재료("양파", (short) 1));

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> ingredientRepository.saveAndFlush(수량_재료("감자", (short) 1))
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("uq_ingredients_category_display_order");
    }

    // 다른 카테고리의 같은 표시 순서 허용과 카테고리 코드 우선 정렬 확인
    @Test
    @DisplayName("다른 카테고리의 동일 표시 순서 저장과 목록 정렬")
    void 다른_카테고리의_동일_표시_순서_저장과_목록_정렬() {
        Ingredient vegetable = ingredientRepository.saveAndFlush(수량_재료("양파", (short) 1));
        Ingredient basic = ingredientRepository.saveAndFlush(기본_재료());
        entityManager.clear();

        List<Ingredient> found = ingredientRepository.findAllByOrderByCategoryAscDisplayOrderAsc();

        assertThat(found).extracting(Ingredient::getId).containsExactly(basic.getId(), vegetable.getId());
        assertThat(found).extracting(Ingredient::getDisplayOrder).containsExactly((short) 1, (short) 1);
    }

    // 표시 순서로 사용할 수 없는 0과 음수의 저장 거부 확인
    @ParameterizedTest
    @ValueSource(shorts = {0, -1})
    @DisplayName("양수가 아닌 표시 순서 저장 거부")
    void 양수가_아닌_표시_순서_저장_거부(short displayOrder) {
        Ingredient invalid = 수량_재료("테스트재료" + UUID.randomUUID(), displayOrder);

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> ingredientRepository.saveAndFlush(invalid)
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("chk_ingredients_display_order");
    }

    // Java 타입 검사를 거치지 않는 직접 변경으로 DB의 필수값 제약 확인
    @ParameterizedTest
    @ValueSource(strings = {"name", "category", "unit", "decimal_places", "management_type", "display_order"})
    @DisplayName("필수 재료 정보의 null 저장 거부")
    void 필수_재료_정보의_null_저장_거부(String column) {
        Ingredient saved = ingredientRepository.saveAndFlush(수량_재료("테스트재료" + UUID.randomUUID(), (short) 1));

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update("UPDATE ingredients SET " + column + " = NULL WHERE id = ?", saved.getId())
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains(column);
    }

    // Enum으로 만들 수 없는 코드의 직접 저장도 DB에서 거부하는지 확인
    @ParameterizedTest
    @CsvSource({
            "category,chk_ingredients_category",
            "unit,chk_ingredients_unit",
            "management_type,chk_ingredients_management_type",
            "storage_method,chk_ingredients_storage_method"
    })
    @DisplayName("정의되지 않은 재료 코드의 저장 거부")
    void 정의되지_않은_재료_코드의_저장_거부(String column, String constraint) {
        Ingredient saved = ingredientRepository.saveAndFlush(수량_재료("테스트재료" + UUID.randomUUID(), (short) 1));

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(
                        "UPDATE ingredients SET " + column + " = ? WHERE id = ?",
                        "UNKNOWN",
                        saved.getId()
                )
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains(constraint);
    }

    // 허용 범위를 벗어난 음수와 소수점 2자리 정밀도 저장 거부 확인
    @ParameterizedTest
    @ValueSource(shorts = {-1, 2})
    @DisplayName("허용되지 않은 수량 정밀도 저장 거부")
    void 허용되지_않은_수량_정밀도_저장_거부(short decimalPlaces) {
        Ingredient invalid = new Ingredient(
                "테스트재료" + UUID.randomUUID(), IngredientCategory.VEGETABLE, IngredientUnit.G,
                decimalPlaces, IngredientManagementType.QUANTITY, IngredientStorageMethod.REFRIGERATED, 7, (short) 1
        );

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class, () -> ingredientRepository.saveAndFlush(invalid)
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("chk_ingredients_decimal_places");
    }

    // 기본 분류와 보유 여부 관리 방식 중 한쪽만 변경된 행의 저장 거부 확인
    @ParameterizedTest
    @CsvSource(value = {"BASIC,QUANTITY,REFRIGERATED,7", "VEGETABLE,PRESENCE,NULL,NULL"}, nullValues = "NULL")
    @DisplayName("재료 분류와 관리 방식 불일치 저장 거부")
    void 재료_분류와_관리_방식_불일치_저장_거부(
            IngredientCategory category, IngredientManagementType managementType,
            IngredientStorageMethod storageMethod, Integer storageDays
    ) {
        Ingredient invalid = new Ingredient(
                "테스트재료" + UUID.randomUUID(), category, IngredientUnit.G, (short) 0,
                managementType, storageMethod, storageDays, (short) 1
        );

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class, () -> ingredientRepository.saveAndFlush(invalid)
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("chk_ingredients_category_management_type");
    }

    // 기본 재료의 레시피 및 비용 계산에서도 정수 정밀도만 허용하는지 확인
    @Test
    @DisplayName("기본 재료의 소수점 정밀도 저장 거부")
    void 기본_재료의_소수점_정밀도_저장_거부() {
        Ingredient invalid = new Ingredient(
                "테스트재료" + UUID.randomUUID(), IngredientCategory.BASIC, IngredientUnit.ML,
                (short) 1, IngredientManagementType.PRESENCE, null, null, (short) 1
        );

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class, () -> ingredientRepository.saveAndFlush(invalid)
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("chk_ingredients_presence_decimal_places");
    }

    // 수량 재료의 부분 누락과 두 값 누락 및 양수가 아닌 보관 일수 저장 거부 확인
    @ParameterizedTest
    @CsvSource(value = {"REFRIGERATED,NULL", "NULL,7", "NULL,NULL", "REFRIGERATED,0", "REFRIGERATED,-1"}, nullValues = "NULL")
    @DisplayName("수량 재료의 잘못된 보관 기준 저장 거부")
    void 수량_재료의_잘못된_보관_기준_저장_거부(IngredientStorageMethod storageMethod, Integer storageDays) {
        Ingredient invalid = new Ingredient(
                "테스트재료" + UUID.randomUUID(), IngredientCategory.VEGETABLE, IngredientUnit.G,
                (short) 0, IngredientManagementType.QUANTITY, storageMethod, storageDays, (short) 1
        );

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class, () -> ingredientRepository.saveAndFlush(invalid)
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("chk_ingredients_storage_by_management_type");
    }

    // 기본 재료의 보관 방법이나 일수 중 하나라도 입력된 경우 저장 거부 확인
    @ParameterizedTest
    @CsvSource(value = {"REFRIGERATED,NULL", "NULL,7", "REFRIGERATED,7"}, nullValues = "NULL")
    @DisplayName("기본 재료의 보관 정보 저장 거부")
    void 기본_재료의_보관_정보_저장_거부(IngredientStorageMethod storageMethod, Integer storageDays) {
        Ingredient invalid = new Ingredient(
                "테스트재료" + UUID.randomUUID(), IngredientCategory.BASIC, IngredientUnit.ML,
                (short) 0, IngredientManagementType.PRESENCE, storageMethod, storageDays, (short) 1
        );

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class, () -> ingredientRepository.saveAndFlush(invalid)
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("chk_ingredients_storage_by_management_type");
    }

    // Repository 검증용 수량 관리 재료 생성
    private Ingredient 수량_재료(String name, short displayOrder) {
        return new Ingredient(
                name, IngredientCategory.VEGETABLE, IngredientUnit.G, (short) 0,
                IngredientManagementType.QUANTITY, IngredientStorageMethod.REFRIGERATED, 7, displayOrder
        );
    }

    // Repository 검증용 기본 재료 생성
    private Ingredient 기본_재료() {
        return new Ingredient(
                "테스트재료" + UUID.randomUUID(), IngredientCategory.BASIC, IngredientUnit.ML,
                (short) 0, IngredientManagementType.PRESENCE, null, null, (short) 1
        );
    }
}
