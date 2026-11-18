package com.dosirock.inventory.repository;

import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.domain.IngredientCategory;
import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.ingredient.domain.IngredientStorageMethod;
import com.dosirock.ingredient.domain.IngredientUnit;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.inventory.domain.InventoryItem;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

// 실제 PostgreSQL의 재고 저장과 조회, 관리 방식과 수량 정밀도 및 DB 제약 검증
@SpringBootTest
@Transactional // 테스트 사용자와 재료, 재고만 롤백하고 기존 초기 데이터 유지
class InventoryItemRepositoryTest {

    // 재고 검증의 기준이 되는 소비기한
    private static final LocalDate EXPIRATION_DATE = LocalDate.of(2026, 12, 18);

    @Autowired
    private InventoryItemRepository inventoryItemRepository;
    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    // 기존 재료와 표시 순서가 겹치지 않는 테스트용 값, 테스트 내 재료 생성마다 증가
    private short nextDisplayOrder = 900;

    // 수량 관리 재료의 보유량과 소비기한 저장 및 재조회 검증
    @Test
    @DisplayName("수량 관리 재료 재고의 저장과 조회")
    void 수량_관리_재료_재고의_저장과_조회() {
        User user = 사용자();
        Ingredient ingredient = 재료(IngredientManagementType.QUANTITY);
        InventoryItem saved = inventoryItemRepository.saveAndFlush(
                new InventoryItem(user, ingredient, new BigDecimal("300.5"), EXPIRATION_DATE));
        entityManager.clear();

        InventoryItem found = inventoryItemRepository.findById(saved.getId()).orElseThrow();

        assertThat(found.getUser().getId()).isEqualTo(user.getId());
        assertThat(found.getIngredient().getId()).isEqualTo(ingredient.getId());
        assertThat(found.getQuantity()).isEqualByComparingTo("300.5");
        assertThat(found.getExpirationDate()).isEqualTo(EXPIRATION_DATE);
        assertThat(found.getCreatedAt()).isNotNull();
        assertThat(found.getUpdatedAt()).isNotNull();
    }

    // 기본 재료의 수량과 소비기한 null 유지 검증
    @Test
    @DisplayName("기본 재료 재고의 저장과 null 필드 유지")
    void 기본_재료_재고의_저장과_null_필드_유지() {
        InventoryItem saved = inventoryItemRepository.saveAndFlush(
                new InventoryItem(사용자(), 재료(IngredientManagementType.PRESENCE)));
        entityManager.clear();

        InventoryItem found = inventoryItemRepository.findById(saved.getId()).orElseThrow();

        assertThat(found.getQuantity()).isNull();
        assertThat(found.getExpirationDate()).isNull();
    }

    // 수량 재고 생성의 필수 사용자와 재료 누락 거부 검증
    @Test
    @DisplayName("수량 재고의 사용자와 재료 누락 거부")
    void 수량_재고의_사용자와_재료_누락_거부() {
        User user = 사용자();
        Ingredient ingredient = 재료(IngredientManagementType.QUANTITY);

        assertThrows(IllegalArgumentException.class,
                () -> new InventoryItem(null, ingredient, BigDecimal.ONE, EXPIRATION_DATE));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryItem(user, null, BigDecimal.ONE, EXPIRATION_DATE));
    }

    // 기본 재료 재고 생성의 필수 사용자와 재료 누락 거부 검증
    @Test
    @DisplayName("기본 재료 재고의 사용자와 재료 누락 거부")
    void 기본_재료_재고의_사용자와_재료_누락_거부() {
        User user = 사용자();
        Ingredient ingredient = 재료(IngredientManagementType.PRESENCE);

        assertThrows(IllegalArgumentException.class, () -> new InventoryItem(null, ingredient));
        assertThrows(IllegalArgumentException.class, () -> new InventoryItem(user, null));
    }

    // 수량용과 기본 재료용 생성 경로의 관리 방식 불일치 거부 검증
    @ParameterizedTest
    @EnumSource(IngredientManagementType.class)
    @DisplayName("재료 관리 방식과 다른 생성자 사용 거부")
    void 재료_관리_방식과_다른_생성자_사용_거부(IngredientManagementType managementType) {
        User user = 사용자();
        Ingredient ingredient = 재료(managementType);

        assertThrows(IllegalArgumentException.class, () -> {
            if (managementType == IngredientManagementType.QUANTITY) {
                new InventoryItem(user, ingredient);
            } else {
                new InventoryItem(user, ingredient, BigDecimal.ONE, EXPIRATION_DATE);
            }
        });
    }

    // 수량이나 소비기한 한쪽 및 양쪽 누락의 생성 거부 검증
    @Test
    @DisplayName("수량 재고의 보유량과 소비기한 누락 거부")
    void 수량_재고의_보유량과_소비기한_누락_거부() {
        User user = 사용자();
        Ingredient ingredient = 재료(IngredientManagementType.QUANTITY);

        assertThrows(IllegalArgumentException.class,
                () -> new InventoryItem(user, ingredient, null, EXPIRATION_DATE));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryItem(user, ingredient, BigDecimal.ONE, null));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryItem(user, ingredient, null, null));
    }

    // 정수와 소수 허용 재료의 정상 수량 및 끝자리 0 허용 검증
    @ParameterizedTest
    @CsvSource({"0, 300", "0, 300.00", "1, 300.5", "1, 300.50"})
    @DisplayName("재료별 허용 소수 자릿수에 맞는 수량의 생성 허용")
    void 재료별_허용_소수_자릿수에_맞는_수량의_생성_허용(short decimalPlaces, String quantity) {
        InventoryItem item = new InventoryItem(
                사용자(),
                재료(IngredientManagementType.QUANTITY, decimalPlaces),
                new BigDecimal(quantity),
                EXPIRATION_DATE
        );

        assertThat(item.getQuantity()).isEqualByComparingTo(quantity);
    }

    // 재료의 허용 소수 자릿수 초과 입력에 대한 반올림 없는 거부 검증
    @ParameterizedTest
    @CsvSource({"0, 0.5", "1, 0.25", "1, 300.26"})
    @DisplayName("재료의 허용 소수 자릿수 초과 수량 생성 거부")
    void 재료의_허용_소수_자릿수_초과_수량_생성_거부(short decimalPlaces, String quantity) {
        User user = 사용자();
        Ingredient ingredient = 재료(IngredientManagementType.QUANTITY, decimalPlaces);

        assertThrows(IllegalArgumentException.class, () -> new InventoryItem(
                user,
                ingredient,
                new BigDecimal(quantity),
                EXPIRATION_DATE
        ));
    }

    // 엔티티 검증을 거치지 않은 SQL 직접 입력의 DB 반올림 방지 검증
    @Test
    @DisplayName("보유량의 DB 반올림 방지")
    void 보유량의_DB_반올림_방지() {
        InventoryItem saved = 수량_재고();
        jdbcTemplate.update(
                "UPDATE inventory_items SET quantity = ? WHERE id = ?",
                new BigDecimal("300.26"),
                saved.getId()
        );

        BigDecimal quantity = jdbcTemplate.queryForObject(
                "SELECT quantity FROM inventory_items WHERE id = ?", BigDecimal.class, saved.getId());

        assertThat(quantity).isEqualByComparingTo("300.26");
    }

    // 사용자와 재료 조합당 재고 한 건 제한 확인
    @Test
    @DisplayName("동일 사용자와 재료 조합의 중복 저장 거부")
    void 동일_사용자와_재료_조합의_중복_저장_거부() {
        User user = 사용자();
        Ingredient ingredient = 재료(IngredientManagementType.QUANTITY);
        inventoryItemRepository.saveAndFlush(
                new InventoryItem(user, ingredient, BigDecimal.valueOf(300), EXPIRATION_DATE));

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> inventoryItemRepository.saveAndFlush(
                        new InventoryItem(user, ingredient, BigDecimal.valueOf(500), EXPIRATION_DATE))
        );

        assertThat(exception.getMostSpecificCause().getMessage())
                .contains("uq_inventory_items_user_ingredient");
    }

    // 동일 사용자의 서로 다른 재료 재고 저장 허용 검증
    @Test
    @DisplayName("같은 사용자의 다른 재료 재고 저장")
    void 같은_사용자의_다른_재료_재고_저장() {
        User user = 사용자();
        inventoryItemRepository.saveAndFlush(new InventoryItem(
                user, 재료(IngredientManagementType.QUANTITY), BigDecimal.valueOf(300), EXPIRATION_DATE));
        inventoryItemRepository.saveAndFlush(new InventoryItem(user, 재료(IngredientManagementType.PRESENCE)));

        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM inventory_items WHERE user_id = ?", Integer.class, user.getId());

        assertThat(count).isEqualTo(2);
    }

    // 허용 범위 양 끝 보유량의 DB 저장과 조회 확인
    // 조리 완료의 자동 차감 후 0 유지 허용, 수동 저장의 양수 검증은 Service 담당
    @ParameterizedTest
    @ValueSource(strings = {"0", "99999"})
    @DisplayName("보유량 범위 양 끝값 저장과 조회")
    void 보유량_범위_양끝값_저장과_조회(String quantity) {
        InventoryItem saved = inventoryItemRepository.saveAndFlush(new InventoryItem(
                사용자(), 재료(IngredientManagementType.QUANTITY), new BigDecimal(quantity), EXPIRATION_DATE));
        entityManager.clear();

        assertThat(inventoryItemRepository.findById(saved.getId()).orElseThrow().getQuantity())
                .isEqualByComparingTo(quantity);
    }

    // SQL 직접 입력의 보유량 범위 위반과 특수값 거부 검증
    @ParameterizedTest
    @ValueSource(strings = {"-0.1", "99999.1", "Infinity", "NaN"})
    @DisplayName("범위 밖 보유량 저장 거부")
    void 범위_밖_보유량_저장_거부(String quantity) {
        InventoryItem saved = 수량_재고();

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update("UPDATE inventory_items SET quantity = CAST(? AS NUMERIC) WHERE id = ?",
                        quantity, saved.getId())
        );

        assertThat(exception.getMostSpecificCause().getMessage())
                .contains("chk_inventory_items_quantity_range");
    }

    // 보유량과 소비기한 중 한 값만 null인 저장 거부 검증
    @ParameterizedTest
    @ValueSource(strings = {"quantity", "expiration_date"})
    @DisplayName("보유량과 소비기한 한쪽만 비운 저장 거부")
    void 보유량과_소비기한_한쪽만_비운_저장_거부(String column) {
        InventoryItem saved = 수량_재고();

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(
                        "UPDATE inventory_items SET " + column + " = NULL WHERE id = ?", saved.getId())
        );

        assertThat(exception.getMostSpecificCause().getMessage())
                .contains("chk_inventory_items_management_fields");
    }

    // 존재하지 않는 재료 참조와 연결된 재료 삭제 거부 검증
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("재고의 재료 참조 무결성과 삭제 제한")
    void 재고의_재료_참조_무결성과_삭제_제한(boolean deleteIngredient) {
        Ingredient ingredient = 재료(IngredientManagementType.QUANTITY);
        InventoryItem saved = inventoryItemRepository.saveAndFlush(new InventoryItem(
                사용자(), ingredient, BigDecimal.valueOf(300), EXPIRATION_DATE));

        DataIntegrityViolationException exception = assertThrows(DataIntegrityViolationException.class, () -> {
            if (deleteIngredient) {
                jdbcTemplate.update("DELETE FROM ingredients WHERE id = ?", ingredient.getId());
            } else {
                jdbcTemplate.update("UPDATE inventory_items SET ingredient_id = -1 WHERE id = ?", saved.getId());
            }
        });

        assertThat(exception.getMostSpecificCause().getMessage())
                .contains("fk_inventory_items_ingredient");
    }

    // 사용자 삭제 시 재고의 DB 연쇄 삭제 검증
    @Test
    @DisplayName("사용자 삭제 시 재고 연쇄 삭제")
    void 사용자_삭제_시_재고_연쇄_삭제() {
        User user = 사용자();
        InventoryItem saved = inventoryItemRepository.saveAndFlush(new InventoryItem(
                user, 재료(IngredientManagementType.QUANTITY), BigDecimal.valueOf(300), EXPIRATION_DATE));
        entityManager.clear();

        jdbcTemplate.update("DELETE FROM users WHERE id = ?", user.getId());

        assertThat(inventoryItemRepository.findById(saved.getId())).isEmpty();
    }

    // 제약 검증의 기준이 되는 정상 수량 재고 저장
    private InventoryItem 수량_재고() {
        return inventoryItemRepository.saveAndFlush(new InventoryItem(
                사용자(), 재료(IngredientManagementType.QUANTITY), BigDecimal.valueOf(300), EXPIRATION_DATE));
    }

    // Repository 저장 검증용 사용자 생성
    private User 사용자() {
        return userRepository.saveAndFlush(new User(
                "inventory-" + UUID.randomUUID() + "@example.com",
                "encoded-password",
                "테스트사용자",
                Instant.parse("2026-11-06T00:00:00Z")
        ));
    }

    // 기존 재료와 이름 및 표시 순서 충돌을 피한 관리 방식별 테스트 재료 생성
    private Ingredient 재료(IngredientManagementType managementType) {
        return 재료(managementType, (short) (managementType == IngredientManagementType.QUANTITY ? 1 : 0));
    }

    // 재료별 수량 정밀도 검증을 위한 소수 자릿수 지정
    private Ingredient 재료(IngredientManagementType managementType, short decimalPlaces) {
        boolean quantity = managementType == IngredientManagementType.QUANTITY;
        return ingredientRepository.saveAndFlush(new Ingredient(
                "재고테스트재료-" + UUID.randomUUID(),
                quantity ? IngredientCategory.OTHER : IngredientCategory.BASIC,
                IngredientUnit.G,
                decimalPlaces,
                managementType,
                quantity ? IngredientStorageMethod.REFRIGERATED : null,
                quantity ? 5 : null,
                nextDisplayOrder++
        ));
    }
}
