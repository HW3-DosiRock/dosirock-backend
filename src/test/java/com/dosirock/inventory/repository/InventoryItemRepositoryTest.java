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
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

// 실제 PostgreSQL의 재고 저장과 조회, 우선순위와 요청 범위 조회, 관리 방식과 수량 정밀도 및 DB 제약 검증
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

    // 수량 0은 제외하고 양수 수량과 기본 재료 보유를 사용자별로 판정
    @Test
    @DisplayName("사용자별 양수 수량과 기본 재료의 보유 여부 조회")
    void 사용자별_양수_수량과_기본_재료의_보유_여부_조회() {
        User user = 사용자();
        Ingredient quantity = 재료(IngredientManagementType.QUANTITY);
        assertThat(inventoryItemRepository.existsAvailableByUserId(user.getId())).isFalse();
        InventoryItem item = inventoryItemRepository.saveAndFlush(
                new InventoryItem(user, quantity, BigDecimal.ONE, EXPIRATION_DATE));
        jdbcTemplate.update("UPDATE inventory_items SET quantity = 0 WHERE id = ?", item.getId());
        entityManager.clear();
        assertThat(inventoryItemRepository.existsAvailableByUserId(user.getId())).isFalse();
        jdbcTemplate.update("UPDATE inventory_items SET quantity = 1 WHERE id = ?", item.getId());
        assertThat(inventoryItemRepository.existsAvailableByUserId(user.getId())).isTrue();
        inventoryItemRepository.deleteById(item.getId());
        inventoryItemRepository.flush();
        inventoryItemRepository.saveAndFlush(new InventoryItem(user, 재료(IngredientManagementType.PRESENCE)));
        assertThat(inventoryItemRepository.existsAvailableByUserId(user.getId())).isTrue();
        assertThat(inventoryItemRepository.existsAvailableByUserId(사용자().getId())).isFalse();
    }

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

    // 저장 순서와 무관한 재료 정렬 및 다른 사용자의 재고 제외 검증
    @Test
    @DisplayName("사용자별 재고의 재료 순서와 기준 정보 동시 조회")
    void 사용자별_재고의_재료_순서와_기준_정보_동시_조회() {
        User user = 사용자();
        Ingredient first = 재료(IngredientManagementType.QUANTITY);
        Ingredient second = 재료(IngredientManagementType.QUANTITY);
        Ingredient basic = 재료(IngredientManagementType.PRESENCE);
        inventoryItemRepository.save(new InventoryItem(user, second, BigDecimal.ONE, EXPIRATION_DATE));
        inventoryItemRepository.save(new InventoryItem(user, basic));
        inventoryItemRepository.save(new InventoryItem(user, first, BigDecimal.TEN, EXPIRATION_DATE));
        inventoryItemRepository.save(new InventoryItem(사용자(), first, BigDecimal.ONE, EXPIRATION_DATE));
        inventoryItemRepository.flush();
        entityManager.clear();

        var found = inventoryItemRepository.findAllByUserIdOrderByIngredientCategoryAscIngredientDisplayOrderAsc(user.getId());

        assertThat(found).allSatisfy(item -> assertThat(entityManager.getEntityManagerFactory()
                .getPersistenceUnitUtil().isLoaded(item, "ingredient")).isTrue());
        assertThat(found).extracting(item -> item.getIngredient().getId())
                .containsExactly(basic.getId(), first.getId(), second.getId());
    }

    // 같은 재료를 보유한 사용자 사이의 재고 조회 분리 검증
    @Test
    @DisplayName("사용자와 재료 조합 조회의 다른 사용자 재고 제외")
    void 사용자와_재료_조합_조회의_다른_사용자_재고_제외() {
        InventoryItem saved = 수량_재고();
        User other = 사용자();

        assertThat(inventoryItemRepository.findByUserIdAndIngredientId(
                saved.getUser().getId(), saved.getIngredient().getId())).contains(saved);
        assertThat(inventoryItemRepository.findByUserIdAndIngredientId(
                other.getId(), saved.getIngredient().getId())).isEmpty();
        assertThat(inventoryItemRepository.findAllByUserIdOrderByIngredientCategoryAscIngredientDisplayOrderAsc(other.getId())).isEmpty();
    }

    // 수량과 날짜 변경의 실제 저장 및 같은 숫자 값의 변경 없음 판정 검증
    @Test
    @DisplayName("최종 보유량과 소비기한 변경 및 같은 값 재저장 판정")
    void 최종_보유량과_소비기한_변경_및_같은_값_재저장_판정() {
        InventoryItem item = 수량_재고();
        LocalDate changedDate = EXPIRATION_DATE.plusDays(1);
        assertThat(item.changeQuantity(new BigDecimal("400.5"), changedDate)).isTrue();
        assertThat(item.changeQuantity(new BigDecimal("400.50"), changedDate)).isFalse();
        inventoryItemRepository.flush();
        entityManager.clear();

        InventoryItem found = inventoryItemRepository.findById(item.getId()).orElseThrow();
        assertThat(found.getQuantity()).isEqualByComparingTo("400.5");
        assertThat(found.getExpirationDate()).isEqualTo(changedDate);
    }

    // 잘못된 수량과 날짜 변경 시 엔티티의 기존 값 유지 검증
    @Test
    @DisplayName("재고 변경의 정밀도와 필수값 및 관리 방식 검증")
    void 재고_변경의_정밀도와_필수값_및_관리_방식_검증() {
        InventoryItem item = 수량_재고();
        assertThrows(IllegalArgumentException.class,
                () -> item.changeQuantity(new BigDecimal("300.26"), EXPIRATION_DATE));
        assertThrows(IllegalArgumentException.class,
                () -> item.changeQuantity(null, EXPIRATION_DATE));
        assertThrows(IllegalArgumentException.class,
                () -> item.changeQuantity(BigDecimal.ONE, null));
        InventoryItem basic = new InventoryItem(사용자(), 재료(IngredientManagementType.PRESENCE));
        assertThrows(IllegalArgumentException.class,
                () -> basic.changeQuantity(BigDecimal.ONE, EXPIRATION_DATE));
        assertThat(item.getQuantity()).isEqualByComparingTo("300");
        assertThat(item.getExpirationDate()).isEqualTo(EXPIRATION_DATE);
    }

    // 우선순위의 과거 날짜 포함과 소비기한 상한, 수량 및 사용자 범위와 재료 조회 검증
    @Test
    @DisplayName("사용 우선순위의 날짜와 수량 및 사용자 범위 조회")
    void 사용_우선순위의_날짜와_수량_및_사용자_범위_조회() {
        User user = 사용자();
        LocalDate lastDate = EXPIRATION_DATE.plusDays(7);
        InventoryItem past = inventoryItemRepository.save(new InventoryItem(
                user,
                재료(IngredientManagementType.QUANTITY),
                BigDecimal.ONE,
                EXPIRATION_DATE.minusDays(2)
        ));
        InventoryItem boundary = inventoryItemRepository.save(new InventoryItem(
                user,
                재료(IngredientManagementType.QUANTITY),
                BigDecimal.ONE,
                lastDate
        ));
        inventoryItemRepository.save(new InventoryItem(
                user,
                재료(IngredientManagementType.QUANTITY),
                BigDecimal.ONE,
                lastDate.plusDays(1)
        ));
        inventoryItemRepository.save(new InventoryItem(
                user,
                재료(IngredientManagementType.QUANTITY),
                BigDecimal.ZERO,
                EXPIRATION_DATE
        ));
        inventoryItemRepository.save(new InventoryItem(user, 재료(IngredientManagementType.PRESENCE)));
        inventoryItemRepository.save(new InventoryItem(
                사용자(),
                재료(IngredientManagementType.QUANTITY),
                BigDecimal.ONE,
                EXPIRATION_DATE
        ));
        inventoryItemRepository.flush();
        entityManager.clear();

        var found = inventoryItemRepository.findPriorityItems(user.getId(), lastDate);

        assertThat(found).extracting(InventoryItem::getId).containsExactly(past.getId(), boundary.getId());
        assertThat(found).allSatisfy(item -> assertThat(entityManager.getEntityManagerFactory()
                .getPersistenceUnitUtil().isLoaded(item, "ingredient")).isTrue());
    }

    // 같은 소비기한의 재료 분류 코드와 분류 안 표시 순서 적용 검증
    @Test
    @DisplayName("같은 소비기한의 재료 분류와 표시 순서 적용")
    void 같은_소비기한의_재료_분류와_표시_순서_적용() {
        User user = 사용자();
        Ingredient first = 재료(IngredientManagementType.QUANTITY);
        Ingredient second = 재료(IngredientManagementType.QUANTITY);
        Ingredient mushroom = ingredientRepository.saveAndFlush(new Ingredient(
                "우선순위버섯-" + UUID.randomUUID(),
                IngredientCategory.MUSHROOM,
                IngredientUnit.G,
                (short) 0,
                IngredientManagementType.QUANTITY,
                IngredientStorageMethod.REFRIGERATED,
                5,
                nextDisplayOrder++
        ));
        // 입력과 저장 순서에 관계없이 분류 코드와 표시 순서로 조회
        inventoryItemRepository.save(new InventoryItem(
                user,
                second,
                BigDecimal.ONE,
                EXPIRATION_DATE
        ));
        inventoryItemRepository.save(new InventoryItem(
                user,
                first,
                BigDecimal.ONE,
                EXPIRATION_DATE
        ));
        inventoryItemRepository.save(new InventoryItem(
                user,
                mushroom,
                BigDecimal.ONE,
                EXPIRATION_DATE
        ));

        assertThat(inventoryItemRepository.findPriorityItems(user.getId(), EXPIRATION_DATE))
                .extracting(item -> item.getIngredient().getId())
                .containsExactly(mushroom.getId(), first.getId(), second.getId());
    }

    // 요청한 재료 범위와 사용자에 해당하는 재고 및 재료 정보 동시 조회 검증
    @Test
    @DisplayName("일괄 저장 대상 재고의 사용자와 재료 범위 및 재료 정보 조회")
    void 일괄_저장_대상_재고의_사용자와_재료_범위_및_재료_정보_조회() {
        User user = 사용자();
        User other = 사용자();
        Ingredient requested = 재료(IngredientManagementType.QUANTITY);
        Ingredient outside = 재료(IngredientManagementType.PRESENCE);
        InventoryItem expected = inventoryItemRepository.saveAndFlush(new InventoryItem(
                user, requested, BigDecimal.TEN, EXPIRATION_DATE
        ));
        inventoryItemRepository.saveAndFlush(new InventoryItem(user, outside));
        inventoryItemRepository.saveAndFlush(new InventoryItem(other, requested, BigDecimal.ONE, EXPIRATION_DATE));
        entityManager.clear();

        List<InventoryItem> found = inventoryItemRepository.findAllByUserIdAndIngredientIdIn(
                user.getId(), List.of(requested.getId())
        );

        assertThat(found).extracting(InventoryItem::getId).containsExactly(expected.getId());
        assertThat(entityManager.getEntityManagerFactory().getPersistenceUnitUtil()
                .isLoaded(found.get(0), "ingredient")).isTrue();
        assertThat(found.get(0).getIngredient().getName()).isEqualTo(requested.getName());
        assertThat(inventoryItemRepository.findAllByUserIdAndIngredientIdIn(user.getId(), List.of())).isEmpty();
        assertThat(inventoryItemRepository.findAllByUserIdAndIngredientIdIn(other.getId(), List.of(outside.getId())))
                .isEmpty();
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
