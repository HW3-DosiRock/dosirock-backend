package com.dosirock.inventory.service;

import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.inventory.domain.InventoryItem;
import com.dosirock.inventory.dto.InventoryItemResponse;
import com.dosirock.inventory.dto.InventoryItemUpsertRequest;
import com.dosirock.inventory.repository.InventoryItemRepository;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

// 실제 DB의 재고 저장과 사용자별 조회, 관리 방식과 수량 및 소비기한 검증
@SpringBootTest
@Transactional
class InventoryServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-18T02:00:00Z");
    private static final LocalDate EXPIRATION_DATE = LocalDate.of(2026, 12, 2);

    @Autowired
    private InventoryService inventoryService;
    @Autowired
    private InventoryItemRepository inventoryItemRepository;
    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private EntityManager entityManager;
    // 날짜 경계와 한국 시간 판정을 대기 없이 확인할 Clock
    @MockitoBean
    private Clock clock;

    private User user;

    // 초기 재료 데이터와 다른 계정에 영향을 주지 않는 사용자 및 시각 준비
    @BeforeEach
    void 사용자와_현재_시각_준비() {
        when(clock.instant()).thenReturn(NOW);
        user = 사용자();
    }

    // 신규 등록 여부와 최종 수량 및 날짜의 실제 저장값 검증
    @Test
    @DisplayName("수량 재료의 신규 등록과 최종 보유량 대체")
    void 수량_재료의_신규_등록과_최종_보유량_대체() {
        Ingredient ingredient = 재료("양파");
        assertThat(inventoryService.saveItem(user.getId(), ingredient.getId(), 수량_요청("200", EXPIRATION_DATE))).isTrue();
        LocalDate changedDate = EXPIRATION_DATE.plusDays(1);
        assertThat(inventoryService.saveItem(user.getId(), ingredient.getId(), 수량_요청("300", changedDate))).isFalse();
        inventoryItemRepository.flush();
        entityManager.clear();

        InventoryItem found = inventoryItemRepository.findByUserIdAndIngredientId(user.getId(), ingredient.getId())
                .orElseThrow();
        assertThat(found.getQuantity()).isEqualByComparingTo("300");
        assertThat(found.getExpirationDate()).isEqualTo(changedDate);
    }

    // 기본 재료의 행 존재로 보유 상태 표현 및 반복 저장의 중복 방지 검증
    @Test
    @DisplayName("기본 재료의 보유 저장과 null 필드 유지")
    void 기본_재료의_보유_저장과_null_필드_유지() {
        Ingredient ingredient = 재료("간장");
        InventoryItemUpsertRequest request = new InventoryItemUpsertRequest(null, null, true);
        assertThat(inventoryService.saveItem(user.getId(), ingredient.getId(), request)).isTrue();
        assertThat(inventoryService.saveItem(user.getId(), ingredient.getId(), request)).isFalse();

        InventoryItemResponse response = inventoryService.getItems(user.getId()).get(0);
        assertThat(response.quantity()).isNull();
        assertThat(response.expirationDate()).isNull();
        assertThat(response.present()).isTrue();
        assertThat(response.storageMethod()).isNull();
        assertThat(response.storageDays()).isNull();
    }

    // 조회 결과의 재료 기준 정보와 다른 사용자 재고 제외 검증
    @Test
    @DisplayName("내 재고와 재료 기준 정보 조회 및 다른 사용자 재고 제외")
    void 내_재고와_재료_기준_정보_조회_및_다른_사용자_재고_제외() {
        Ingredient onion = 재료("양파");
        inventoryItemRepository.save(new InventoryItem(user, onion, new BigDecimal("300"), EXPIRATION_DATE));
        inventoryItemRepository.save(new InventoryItem(사용자(), 재료("달걀"), BigDecimal.ONE, EXPIRATION_DATE));

        assertThat(inventoryService.getItems(user.getId())).hasSize(1);
        InventoryItemResponse response = inventoryService.getItems(user.getId()).get(0);
        assertThat(response.ingredientId()).isEqualTo(onion.getId());
        assertThat(response.unit()).isEqualTo(onion.getUnit().getSymbol());
        assertThat(response.category()).isEqualTo(onion.getCategory());
        assertThat(response.decimalPlaces()).isEqualTo(onion.getDecimalPlaces());
        assertThat(response.storageDays()).isEqualTo(onion.getStorageDays());
        assertThat(response.present()).isNull();
    }

    // 재고를 아직 등록하지 않은 사용자의 빈 목록 검증
    @Test
    @DisplayName("등록된 재고가 없는 사용자의 빈 목록 조회")
    void 등록된_재고가_없는_사용자의_빈_목록_조회() {
        assertThat(inventoryService.getItems(user.getId())).isEmpty();
    }

    // 수량과 필드 조합 오류를 엔티티 호출 전에 업무 예외로 거부하는지 검증
    @ParameterizedTest
    @CsvSource(nullValues = "NULL", textBlock = """
            양파, NULL, 2026-12-02, NULL, quantity
            양파, 300.26, 2026-12-02, NULL, quantity
            양파, 100, NULL, NULL, expirationDate
            양파, 100, 2026-12-02, true, present
            간장, NULL, NULL, NULL, present
            간장, NULL, NULL, false, present
            간장, 1, NULL, true, quantity
            간장, NULL, 2026-12-02, true, expirationDate
            """)
    @DisplayName("관리 방식과 수량 및 필수 날짜 위반의 필드별 거부")
    void 관리_방식과_수량_및_필수_날짜_위반의_필드별_거부(
            String name,
            BigDecimal quantity,
            LocalDate expirationDate,
            Boolean present,
            String field
    ) {
        Ingredient ingredient = 재료(name);
        BusinessException exception = assertThrows(BusinessException.class,
                () -> inventoryService.saveItem(user.getId(), ingredient.getId(),
                        new InventoryItemUpsertRequest(quantity, expirationDate, present)));

        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
        assertThat(((Map<?, ?>) exception.getDetails()).containsKey(field)).isTrue();
        assertThat(inventoryService.getItems(user.getId())).isEmpty();
    }

    // 허용 수량의 상한과 후행 0을 포함한 정수 입력 허용 검증
    @ParameterizedTest
    @ValueSource(strings = {"1", "99999", "300.00"})
    @DisplayName("수량 범위 양끝값과 같은 값의 후행 0 허용")
    void 수량_범위_양끝값과_같은_값의_후행_0_허용(BigDecimal quantity) {
        Ingredient ingredient = 재료("양파");
        inventoryService.saveItem(user.getId(), ingredient.getId(), new InventoryItemUpsertRequest(quantity, EXPIRATION_DATE, null));
        assertThat(inventoryService.getItems(user.getId()).get(0).quantity()).isEqualByComparingTo(quantity);
    }

    // 개 단위 소수 1자리 허용과 저장값 유지 검증
    @Test
    @DisplayName("재료별 허용 소수 수량의 저장값 유지")
    void 재료별_허용_소수_수량의_저장값_유지() {
        inventoryService.saveItem(user.getId(), 재료("오이").getId(), 수량_요청("0.50", EXPIRATION_DATE));
        assertThat(inventoryService.getItems(user.getId()).get(0).quantity()).isEqualByComparingTo("0.5");
    }

    // 오늘과 24개월 뒤 달의 말일을 포함하는 날짜 범위 검증
    @ParameterizedTest
    @ValueSource(strings = {"2026-11-18", "2028-11-30"})
    @DisplayName("소비기한 입력 범위 양끝 날짜 허용")
    void 소비기한_입력_범위_양끝_날짜_허용(LocalDate date) {
        inventoryService.saveItem(user.getId(), 재료("양파").getId(), 수량_요청("100", date));
        assertThat(inventoryService.getItems(user.getId()).get(0).expirationDate()).isEqualTo(date);
    }

    // 과거 날짜와 허용 마지막 날짜 다음 날 거부 검증
    @ParameterizedTest
    @ValueSource(strings = {"2026-11-17", "2028-12-01"})
    @DisplayName("소비기한 입력 범위 밖 날짜 거부")
    void 소비기한_입력_범위_밖_날짜_거부(LocalDate date) {
        BusinessException exception = assertThrows(BusinessException.class,
                () -> inventoryService.saveItem(user.getId(), 재료("양파").getId(), 수량_요청("100", date)));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
        assertThat(((Map<?, ?>) exception.getDetails()).containsKey("expirationDate")).isTrue();
    }

    // 윤년의 마지막 날을 포함한 24개월 뒤 달 말일 계산 검증
    @Test
    @DisplayName("24개월 뒤 윤년 2월 말일의 소비기한 허용")
    void 이십사개월_뒤_윤년_이월_말일의_소비기한_허용() {
        when(clock.instant()).thenReturn(Instant.parse("2026-02-28T00:00:00Z"));
        LocalDate date = LocalDate.of(2028, 2, 29);
        inventoryService.saveItem(user.getId(), 재료("양파").getId(), 수량_요청("100", date));
        assertThat(inventoryService.getItems(user.getId()).get(0).expirationDate()).isEqualTo(date);
    }

    // UTC와 한국 날짜가 다른 시각의 소비기한 하한 판정 검증
    @Test
    @DisplayName("UTC 자정 전 한국 날짜 기준 소비기한 검증")
    void UTC_자정_전_한국_날짜_기준_소비기한_검증() {
        when(clock.instant()).thenReturn(Instant.parse("2026-11-17T15:30:00Z"));
        Ingredient ingredient = 재료("양파");
        assertThrows(BusinessException.class,
                () -> inventoryService.saveItem(user.getId(), ingredient.getId(), 수량_요청("100", LocalDate.of(2026, 11, 17))));
        inventoryService.saveItem(user.getId(), ingredient.getId(), 수량_요청("100", LocalDate.of(2026, 11, 18)));
    }

    // 같은 과거 날짜 유지와 변경한 과거 날짜 거부 및 기존 저장값 유지 검증
    @Test
    @DisplayName("기존 과거 소비기한 유지와 잘못된 날짜 수정 거부")
    void 기존_과거_소비기한_유지와_잘못된_날짜_수정_거부() {
        Ingredient ingredient = 재료("양파");
        LocalDate past = LocalDate.of(2026, 11, 10);
        inventoryItemRepository.saveAndFlush(new InventoryItem(user, ingredient, new BigDecimal("100"), past));
        inventoryService.saveItem(user.getId(), ingredient.getId(), 수량_요청("200", past));

        assertThrows(BusinessException.class,
                () -> inventoryService.saveItem(user.getId(), ingredient.getId(), 수량_요청("300", past.plusDays(1))));
        InventoryItemResponse response = inventoryService.getItems(user.getId()).get(0);
        assertThat(response.quantity()).isEqualByComparingTo("200");
        assertThat(response.expirationDate()).isEqualTo(past);
    }

    // 삭제와 반복 삭제 후 본인 재고 제거 및 다른 사용자 재고 유지 검증
    @Test
    @DisplayName("본인 재고 삭제와 반복 삭제 및 다른 사용자 재고 유지")
    void 본인_재고_삭제와_반복_삭제_및_다른_사용자_재고_유지() {
        Ingredient ingredient = 재료("양파");
        User other = 사용자();
        inventoryService.saveItem(user.getId(), ingredient.getId(), 수량_요청("100", EXPIRATION_DATE));
        inventoryItemRepository.saveAndFlush(new InventoryItem(other, ingredient, new BigDecimal("200"), EXPIRATION_DATE));
        inventoryService.deleteItem(user.getId(), ingredient.getId());
        inventoryItemRepository.flush();
        inventoryService.deleteItem(user.getId(), ingredient.getId());

        assertThat(inventoryService.getItems(user.getId())).isEmpty();
        assertThat(inventoryService.getItems(other.getId()).get(0).quantity()).isEqualByComparingTo("200");
    }

    // 재고 부재와 무관하게 저장과 삭제에서 미등록 재료 거부 검증
    @Test
    @DisplayName("미등록 재료 ID의 저장과 삭제 거부")
    void 미등록_재료_ID의_저장과_삭제_거부() {
        BusinessException save = assertThrows(BusinessException.class,
                () -> inventoryService.saveItem(user.getId(), -1L, 수량_요청("100", EXPIRATION_DATE)));
        BusinessException delete = assertThrows(BusinessException.class,
                () -> inventoryService.deleteItem(user.getId(), -1L));
        assertThat(save.getErrorCode()).isEqualTo(ErrorCode.INGREDIENT_NOT_FOUND);
        assertThat(delete.getErrorCode()).isEqualTo(ErrorCode.INGREDIENT_NOT_FOUND);
    }

    // 초기 재료 기준 정보를 변경하지 않는 이름 조회
    private Ingredient 재료(String name) {
        return ingredientRepository.findAllByOrderByCategoryAscDisplayOrderAsc().stream()
                .filter(ingredient -> ingredient.getName().equals(name))
                .findFirst().orElseThrow();
    }

    // 각 테스트의 롤백 대상 사용자 생성
    private User 사용자() {
        return userRepository.saveAndFlush(new User(
                "inventory-service-" + UUID.randomUUID() + "@example.com",
                "encoded-password",
                "재고테스트",
                NOW
        ));
    }

    // 수량 재료의 최종 보유량과 날짜 요청 생성
    private InventoryItemUpsertRequest 수량_요청(String quantity, LocalDate date) {
        return new InventoryItemUpsertRequest(new BigDecimal(quantity), date, null);
    }
}
