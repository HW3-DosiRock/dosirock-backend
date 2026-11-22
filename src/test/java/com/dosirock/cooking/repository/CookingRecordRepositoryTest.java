package com.dosirock.cooking.repository;

import com.dosirock.cooking.domain.CookingRecord;
import com.dosirock.cooking.domain.CookingRecordIngredient;
import com.dosirock.cooking.domain.CookingRecordMenu;
import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.domain.IngredientUnit;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.mealplan.domain.MealPlan;
import com.dosirock.mealplan.domain.MealPlanDay;
import com.dosirock.mealplan.domain.MealPlanDayType;
import com.dosirock.mealplan.repository.MealPlanRepository;
import com.dosirock.price.domain.CostEstimationStatus;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;

// 실제 PostgreSQL의 조리 기록 저장과 조회, 금액 및 사용량 제약과 연쇄 삭제 검증
@SpringBootTest
@Transactional // 테스트 기록과 기준 정보 변경은 롤백하고 초기 데이터 유지
class CookingRecordRepositoryTest {

    private static final Instant COMPLETED_AT = Instant.parse("2026-11-22T03:00:00Z");

    @Autowired
    private CookingRecordRepository recordRepository;
    @Autowired
    private MealPlanRepository planRepository;
    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    // 실제 완료일과 계획 날짜를 구분하고 원 단위 금액과 사용 내역의 저장 및 재조회 검증
    @Test
    @DisplayName("조리 기록과 메뉴 및 재료 사용 내역의 저장과 재조회")
    void 조리_기록과_메뉴_및_재료_사용_내역의_저장과_재조회() {
        MealPlanDay day = 저장한_요일(DayOfWeek.FRIDAY);
        CookingRecord record = recordRepository.saveAndFlush(기록(day));
        Long id = record.getId();
        Long userId = day.getMealPlan().getUser().getId();
        entityManager.clear();

        CookingRecord found = recordRepository.findByDayIdAndUserId(day.getId(), userId)
                .orElseThrow();

        assertThat(found.getId()).isEqualTo(id);
        assertThat(found.getPlanDate()).isEqualTo(LocalDate.of(2026, 11, 27));
        assertThat(found.getCompletedAt()).isEqualTo(COMPLETED_AT);
        assertThat(found.getServings()).isEqualTo(1);
        assertThat(found.getEstimatedCost()).isEqualByComparingTo("6000");
        assertThat(found.getDiningOutCost()).isEqualTo(12000);
        assertThat(found.getEstimatedSavings()).isEqualByComparingTo("6000");
        assertThat(found.getMenus()).extracting(CookingRecordMenu::getDisplayOrder).containsExactly(0, 1);
        assertThat(found.getMenus()).extracting(CookingRecordMenu::getName)
                .containsExactly("닭고기국", "닭고기볶음");
        assertThat(found.getMenus().get(0).isSoup()).isTrue();
        assertThat(found.getIngredients()).hasSize(2);
        CookingRecordIngredient chicken = found.getIngredients().stream()
                .filter(item -> item.getName().equals("닭고기"))
                .findFirst()
                .orElseThrow();
        assertThat(chicken.getUnit()).isEqualTo(IngredientUnit.G);
        assertThat(chicken.getRequiredQuantity()).isEqualByComparingTo("150");
        assertThat(chicken.getDeductedQuantity()).isEqualByComparingTo("100");
        assertThat(chicken.getShortageQuantity()).isEqualByComparingTo("50");
        assertThat(chicken.isPriceMissing()).isFalse();
    }

    // 목록 전달 후 외부 목록 변경과 반환 목록 수정을 통한 기록 변경 방지 검증
    @Test
    @DisplayName("메뉴와 사용 내역 목록 복사 및 외부 변경 거부")
    void 메뉴와_사용_내역_목록_복사_및_외부_변경_거부() {
        MealPlanDay day = 저장한_요일(DayOfWeek.MONDAY);
        var menus = new ArrayList<>(메뉴());
        var ingredients = new ArrayList<>(사용량(false, false));
        CookingRecord record = 기록(
                day,
                new BigDecimal("6000"),
                CostEstimationStatus.COMPLETE,
                menus,
                ingredients
        );
        menus.clear();
        ingredients.clear();

        recordRepository.saveAndFlush(record);
        entityManager.clear();
        CookingRecord found = recordRepository.findById(record.getId())
                .orElseThrow();

        assertThat(found.getMenus()).hasSize(2);
        assertThat(found.getIngredients()).hasSize(2);
        assertThatThrownBy(() -> found.getMenus().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> found.getIngredients().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    // 현재 재료 이름과 사용자 설정이 바뀌어도 완료 당시 정보 유지 검증
    @Test
    @DisplayName("재료 이름과 외식 기준 금액 변경 후 기록 유지")
    void 재료_이름과_외식_기준_금액_변경_후_기록_유지() {
        MealPlanDay day = 저장한_요일(DayOfWeek.MONDAY);
        CookingRecord record = recordRepository.saveAndFlush(기록(day));
        Long chickenId = 재료("닭고기").getId();
        jdbcTemplate.update("UPDATE ingredients SET name = ? WHERE id = ?", "변경한 닭고기", chickenId);
        jdbcTemplate.update("UPDATE users SET dining_out_cost = 15000 WHERE id = ?", record.getUser().getId());
        entityManager.clear();

        CookingRecord found = recordRepository.findById(record.getId())
                .orElseThrow();

        assertThat(found.getUser().getDiningOutCost()).isEqualTo(15000);
        assertThat(found.getDiningOutCost()).isEqualTo(12000);
        assertThat(found.getEstimatedCost()).isEqualByComparingTo("6000");
        assertThat(found.getEstimatedSavings()).isEqualByComparingTo("6000");
        assertThat(found.getIngredients()).extracting(CookingRecordIngredient::getName).contains("닭고기");
        assertThat(ingredientRepository.findById(chickenId)
                .orElseThrow()
                .getName())
                .isEqualTo("변경한 닭고기");
    }

    // 실제 가격 누락 범위에 맞는 상태와 음수 또는 미산정 절약액 저장 검증
    @ParameterizedTest
    @CsvSource(value = {
            "COMPLETE, 15000, false, false, -3000",
            "PARTIAL, 3000, true, false, 9000",
            "UNAVAILABLE, 0, true, true, NULL"
    }, nullValues = "NULL")
    @DisplayName("산정 상태별 가격 누락과 음수 및 미산정 절약액 저장")
    void 산정_상태별_가격_누락과_음수_및_미산정_절약액_저장(
            CostEstimationStatus status,
            BigDecimal cost,
            boolean chickenMissing,
            boolean saltMissing,
            BigDecimal savings
    ) {
        MealPlanDay day = 저장한_요일(DayOfWeek.MONDAY);
        CookingRecord record = recordRepository.saveAndFlush(기록(
                day,
                cost,
                status,
                메뉴(),
                사용량(chickenMissing, saltMissing)
        ));
        entityManager.clear();

        CookingRecord found = recordRepository.findById(record.getId())
                .orElseThrow();

        assertThat(found.getEstimationStatus()).isEqualTo(status);
        assertThat(found.getEstimatedCost()).isEqualByComparingTo(cost);
        assertThat(found.getIngredients()).filteredOn(CookingRecordIngredient::isPriceMissing)
                .hasSize((chickenMissing ? 1 : 0) + (saltMissing ? 1 : 0));
        if (savings == null) {
            assertThat(found.getEstimatedSavings()).isNull();
        } else {
            assertThat(found.getEstimatedSavings()).isEqualByComparingTo(savings);
        }
    }

    // 다른 사용자의 기록은 제외하고 같은 계획의 완료 요일만 날짜순 일괄 조회 검증
    @Test
    @DisplayName("사용자별 완료 기록 분리와 계획의 완료 요일 일괄 조회")
    void 사용자별_완료_기록_분리와_계획의_완료_요일_일괄_조회() {
        MealPlanDay monday = 저장한_요일(DayOfWeek.MONDAY);
        MealPlan plan = monday.getMealPlan();
        MealPlanDay friday = plan.getDays().stream()
                .filter(day -> day.getWeekday() == DayOfWeek.FRIDAY)
                .findFirst()
                .orElseThrow();
        recordRepository.saveAndFlush(기록(friday));
        recordRepository.saveAndFlush(기록(monday));
        MealPlanDay other = 저장한_요일(DayOfWeek.MONDAY);
        recordRepository.saveAndFlush(기록(other));

        assertThat(recordRepository.findCompletedDayIdsByUserIdAndMealPlanId(
                plan.getUser().getId(),
                plan.getId()
        )).containsExactly(monday.getId(), friday.getId());
        assertThat(recordRepository.findByDayIdAndUserId(monday.getId(), other.getMealPlan().getUser().getId()))
                .isEmpty();
        assertThat(recordRepository.findCompletedDayIdsByUserIdAndMealPlanId(
                other.getMealPlan().getUser().getId(),
                plan.getId()
        )).isEmpty();
        assertThat(recordRepository.findByDayIdAndUserId(-1L, plan.getUser().getId())).isEmpty();
    }

    // 같은 요일의 두 번째 저장은 PostgreSQL 유일 제약으로 거부하는지 검증
    @Test
    @DisplayName("같은 요일의 중복 조리 기록 저장 거부")
    void 같은_요일의_중복_조리_기록_저장_거부() {
        MealPlanDay day = 저장한_요일(DayOfWeek.MONDAY);
        recordRepository.saveAndFlush(기록(day));

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> recordRepository.saveAndFlush(기록(day))
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("uq_cooking_records_day");
    }

    // 합산 필요량의 단건 상한 재적용 방지와 소수 수량의 원본 저장 검증
    @ParameterizedTest
    @CsvSource({"100000, 0, 100000", "0.3, 0.1, 0.2"})
    @DisplayName("합산 필요량 상한 미적용과 소수 수량 보존")
    void 합산_필요량_상한_미적용과_소수_수량_보존(
            BigDecimal required,
            BigDecimal deducted,
            BigDecimal shortage
    ) {
        MealPlanDay day = 저장한_요일(DayOfWeek.MONDAY);
        Ingredient ingredient = required.compareTo(BigDecimal.ONE) < 0 ? 재료("양배추") : 재료("닭고기");
        CookingRecord record = recordRepository.saveAndFlush(기록(
                day,
                new BigDecimal("6000"),
                CostEstimationStatus.COMPLETE,
                메뉴(),
                List.of(new CookingRecordIngredient(
                        ingredient,
                        required,
                        deducted,
                        shortage,
                        false
                ))
        ));
        entityManager.clear();

        CookingRecordIngredient found = recordRepository.findById(record.getId())
                .orElseThrow()
                .getIngredients().get(0);

        assertThat(found.getRequiredQuantity()).isEqualByComparingTo(required);
        assertThat(found.getDeductedQuantity()).isEqualByComparingTo(deducted);
        assertThat(found.getShortageQuantity()).isEqualByComparingTo(shortage);
    }

    // 기본 재료는 재고 차감 없이 보유 여부에 맞는 부족량만 보관하는지 검증
    @ParameterizedTest
    @ValueSource(strings = {"0", "2"})
    @DisplayName("기본 재료 미차감과 보유 여부별 부족량 저장")
    void 기본_재료_미차감과_보유_여부별_부족량_저장(BigDecimal shortage) {
        MealPlanDay day = 저장한_요일(DayOfWeek.MONDAY);
        CookingRecord record = recordRepository.saveAndFlush(기록(
                day,
                new BigDecimal("6000"),
                CostEstimationStatus.COMPLETE,
                메뉴(),
                List.of(new CookingRecordIngredient(
                        재료("소금"),
                        new BigDecimal("2"),
                        BigDecimal.ZERO,
                        shortage,
                        false
                ))
        ));
        entityManager.clear();

        var found = recordRepository.findById(record.getId())
                .orElseThrow()
                .getIngredients().get(0);

        assertThat(found.getDeductedQuantity()).isZero();
        assertThat(found.getShortageQuantity()).isEqualByComparingTo(shortage);
    }

    // 생성 시 사용자와 요일, 시각 및 금액과 목록 누락 거부 검증
    @ParameterizedTest
    @ValueSource(strings = {"user", "day", "completedAt", "cost", "status", "menus", "ingredients"})
    @DisplayName("조리 기록 필수값 누락 거부")
    void 조리_기록_필수값_누락_거부(String field) {
        MealPlanDay day = 저장한_요일(DayOfWeek.MONDAY);

        assertThatThrownBy(() -> new CookingRecord(
                field.equals("user") ? null : day.getMealPlan().getUser(),
                field.equals("day") ? null : day,
                field.equals("completedAt") ? null : COMPLETED_AT,
                field.equals("cost") ? null : new BigDecimal("6000"),
                field.equals("status") ? null : CostEstimationStatus.COMPLETE,
                12000,
                field.equals("menus") ? null : 메뉴(),
                field.equals("ingredients") ? null : 사용량(false, false)
        )).isInstanceOf(IllegalArgumentException.class);
    }

    // 다른 사용자 소유 계획을 연결하는 객체 생성 거부 검증
    @Test
    @DisplayName("다른 사용자 소유 계획의 조리 기록 생성 거부")
    void 다른_사용자_소유_계획의_조리_기록_생성_거부() {
        MealPlanDay day = 저장한_요일(DayOfWeek.MONDAY);
        User other = 저장한_요일(DayOfWeek.MONDAY).getMealPlan().getUser();

        assertThatThrownBy(() -> new CookingRecord(
                other,
                day,
                COMPLETED_AT,
                new BigDecimal("6000"),
                CostEstimationStatus.COMPLETE,
                12000,
                메뉴(),
                사용량(false, false)
        )).isInstanceOf(IllegalArgumentException.class);
    }

    // 빈 목록과 null 항목, 중복 표시 순번 및 재료의 객체 검증 확인
    @ParameterizedTest
    @ValueSource(strings = {"emptyMenus", "emptyIngredients", "nullMenu", "nullIngredient", "order", "ingredient"})
    @DisplayName("잘못된 메뉴와 재료 사용 목록 거부")
    void 잘못된_메뉴와_재료_사용_목록_거부(String type) {
        MealPlanDay day = 저장한_요일(DayOfWeek.MONDAY);
        List<CookingRecordMenu> menus = switch (type) {
            case "emptyMenus" -> List.of();
            case "nullMenu" -> Arrays.asList((CookingRecordMenu) null);
            case "order" -> List.of(
                    new CookingRecordMenu(
                            "국",
                            true,
                            0
                    ),
                    new CookingRecordMenu(
                            "요리",
                            false,
                            0
                    )
            );
            default -> 메뉴();
        };
        List<CookingRecordIngredient> ingredients = switch (type) {
            case "emptyIngredients" -> List.of();
            case "nullIngredient" -> Arrays.asList((CookingRecordIngredient) null);
            case "ingredient" -> List.of(
                    사용량(false, false).get(0),
                    사용량(false, false).get(0)
            );
            default -> 사용량(false, false);
        };

        assertThatThrownBy(() -> 기록(
                day,
                new BigDecimal("6000"),
                CostEstimationStatus.COMPLETE,
                menus,
                ingredients
        ))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 원 단위 금액과 산정 상태의 생성 시 불일치 거부 검증
    @ParameterizedTest
    @CsvSource({
            "COMPLETE, -1, 12000, false, false",
            "COMPLETE, 1.1, 12000, false, false",
            "COMPLETE, 6000, 999, false, false",
            "COMPLETE, 6000, 100001, false, false",
            "COMPLETE, 6000, 12000, true, false",
            "PARTIAL, 6000, 12000, false, false",
            "UNAVAILABLE, 1, 12000, true, true"
    })
    @DisplayName("잘못된 금액과 가격 누락 상태 거부")
    void 잘못된_금액과_가격_누락_상태_거부(
            CostEstimationStatus status,
            BigDecimal cost,
            int diningOutCost,
            boolean chickenMissing,
            boolean saltMissing
    ) {
        MealPlanDay day = 저장한_요일(DayOfWeek.MONDAY);

        assertThatThrownBy(() -> new CookingRecord(
                day.getMealPlan().getUser(),
                day,
                COMPLETED_AT,
                cost,
                status,
                diningOutCost,
                메뉴(),
                사용량(chickenMissing, saltMissing)
        )).isInstanceOf(IllegalArgumentException.class);
    }

    // 관리 방식별 수량 관계와 정밀도 위반의 객체 생성 거부 검증
    @ParameterizedTest
    @CsvSource({
            "닭고기, 0, 0, 0", "닭고기, 1, -1, 2", "닭고기, 1, 1, -1",
            "닭고기, 2, 1, 0", "닭고기, 0.1, 0.1, 0", "달걀, 0.5, 0.5, 0",
            "소금, 2, 1, 1", "소금, 2, 0, 1"
    })
    @DisplayName("재료별 수량 관계와 허용 정밀도 위반 거부")
    void 재료별_수량_관계와_허용_정밀도_위반_거부(
            String name,
            BigDecimal required,
            BigDecimal deducted,
            BigDecimal shortage
    ) {
        assertThatThrownBy(() -> new CookingRecordIngredient(
                재료(name),
                required,
                deducted,
                shortage,
                false
        ))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 메뉴 이름의 null과 빈 문자열, 공백 거부 검증
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    @DisplayName("메뉴 이름 누락과 공백 거부")
    void 메뉴_이름_누락과_공백_거부(String name) {
        assertThatThrownBy(() -> new CookingRecordMenu(name, false, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 음수 표시 순번과 재료 및 수량 필수값 누락 거부 검증
    @Test
    @DisplayName("음수 메뉴 표시 순번과 재료 사용 내역 필수값 누락 거부")
    void 음수_메뉴_표시_순번과_재료_사용_내역_필수값_누락_거부() {
        Ingredient chicken = 재료("닭고기");
        assertThatThrownBy(() -> new CookingRecordMenu("닭고기볶음", false, -1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CookingRecordIngredient(
                null,
                BigDecimal.ONE,
                BigDecimal.ONE,
                BigDecimal.ZERO,
                false
        ))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CookingRecordIngredient(
                chicken,
                null,
                BigDecimal.ONE,
                BigDecimal.ZERO,
                false
        ))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CookingRecordIngredient(
                chicken,
                BigDecimal.ONE,
                null,
                BigDecimal.ZERO,
                false
        ))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CookingRecordIngredient(
                chicken,
                BigDecimal.ONE,
                BigDecimal.ONE,
                null,
                false
        ))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 직접 SQL 변경에도 유효한 금액과 상태 및 1인분 제약이 적용되는지 검증
    @ParameterizedTest
    @ValueSource(strings = {
            "estimated_cost = -1", "estimated_cost = 1.5", "estimated_cost = 'NaN'",
            "estimated_cost = 'Infinity'", "estimated_cost = '-Infinity'", "servings = 2",
            "estimation_status = 'UNKNOWN'", "dining_out_cost = 999", "dining_out_cost = 100001",
            "estimated_savings = NULL", "estimated_savings = 5999", "estimated_savings = 'NaN'",
            "estimated_savings = 'Infinity'", "estimated_savings = '-Infinity'",
            "estimation_status = 'UNAVAILABLE'", "plan_date = DATE '2026-11-28'"
    })
    @DisplayName("PostgreSQL의 잘못된 금액과 상태 및 인분 저장 거부")
    void PostgreSQL의_잘못된_금액과_상태_및_인분_저장_거부(String assignment) {
        CookingRecord record = recordRepository.saveAndFlush(기록(저장한_요일(DayOfWeek.MONDAY)));

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update("UPDATE cooking_records SET " + assignment + " WHERE id = ?", record.getId())
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("chk_cooking_records_");
    }

    // 직접 SQL에서도 수량의 유한성과 관리 방식별 차감 관계를 강제하는지 검증
    @ParameterizedTest
    @ValueSource(strings = {
            "required_quantity = 0", "required_quantity = 'NaN'", "required_quantity = 'Infinity'",
            "deducted_quantity = -1", "deducted_quantity = 'Infinity'", "deducted_quantity = 'NaN'",
            "shortage_quantity = -1", "shortage_quantity = 'NaN'", "shortage_quantity = 'Infinity'",
            "required_quantity = 151", "management_type = 'PRESENCE'", "management_type = 'OTHER'",
            "unit = 'KG'", "name = ' '"
    })
    @DisplayName("PostgreSQL의 비정상 재료 수량과 관리 방식 저장 거부")
    void PostgreSQL의_비정상_재료_수량과_관리_방식_저장_거부(String assignment) {
        CookingRecord record = recordRepository.saveAndFlush(기록(저장한_요일(DayOfWeek.MONDAY)));
        Long chickenId = 재료("닭고기").getId();

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(
                        "UPDATE cooking_record_ingredients SET " + assignment
                                + " WHERE cooking_record_id = ? AND ingredient_id = ?",
                        record.getId(),
                        chickenId
                )
        );

        assertThat(exception.getMostSpecificCause().getMessage()).contains("chk_cooking_record_ingredients_");
    }

    // 하위 내역의 중복 키와 메뉴 필수값이 PostgreSQL에서 거부되는지 검증
    @ParameterizedTest
    @ValueSource(strings = {"menu", "ingredient", "order", "name"})
    @DisplayName("PostgreSQL의 중복 하위 내역과 잘못된 메뉴 저장 거부")
    void PostgreSQL의_중복_하위_내역과_잘못된_메뉴_저장_거부(String type) {
        CookingRecord record = recordRepository.saveAndFlush(기록(저장한_요일(DayOfWeek.MONDAY)));
        String sql = switch (type) {
            case "menu" -> """
                    INSERT INTO cooking_record_menus
                    SELECT * FROM cooking_record_menus WHERE cooking_record_id = ?
                    """;
            case "ingredient" -> """
                    INSERT INTO cooking_record_ingredients
                    SELECT * FROM cooking_record_ingredients WHERE cooking_record_id = ?
                    """;
            case "order" -> "UPDATE cooking_record_menus SET display_order = -1 WHERE cooking_record_id = ?";
            default -> "UPDATE cooking_record_menus SET name = ' ' WHERE cooking_record_id = ?";
        };

        assertThatThrownBy(() -> jdbcTemplate.update(sql, record.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // 사용자와 요일, 사용 재료의 존재하지 않는 참조 거부 검증
    @ParameterizedTest
    @ValueSource(strings = {"user", "day", "ingredient"})
    @DisplayName("PostgreSQL의 존재하지 않는 사용자와 요일 및 재료 참조 거부")
    void PostgreSQL의_존재하지_않는_사용자와_요일_및_재료_참조_거부(String type) {
        CookingRecord record = recordRepository.saveAndFlush(기록(저장한_요일(DayOfWeek.MONDAY)));
        String sql = switch (type) {
            case "user" -> "UPDATE cooking_records SET user_id = -1 WHERE id = ?";
            case "day" -> "UPDATE cooking_records SET meal_plan_day_id = -1 WHERE id = ?";
            default -> "UPDATE cooking_record_ingredients SET ingredient_id = -1 WHERE cooking_record_id = ?";
        };

        assertThatThrownBy(() -> jdbcTemplate.update(sql, record.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // 사용자 또는 계획 요일 삭제가 해당 기록의 하위 내역까지 삭제하는지 검증
    @ParameterizedTest
    @ValueSource(strings = {"user", "day"})
    @DisplayName("사용자와 계획 요일 삭제 시 조리 기록 연쇄 삭제")
    void 사용자와_계획_요일_삭제_시_조리_기록_연쇄_삭제(String target) {
        CookingRecord record = recordRepository.saveAndFlush(기록(저장한_요일(DayOfWeek.MONDAY)));
        CookingRecord other = recordRepository.saveAndFlush(기록(저장한_요일(DayOfWeek.MONDAY)));
        Long recordId = record.getId();
        Long targetId = target.equals("user") ? record.getUser().getId() : record.getDay().getId();
        entityManager.clear();

        String deleteSql = target.equals("user")
                ? "DELETE FROM users WHERE id = ?" : "DELETE FROM meal_plan_days WHERE id = ?";
        jdbcTemplate.update(deleteSql, targetId);

        assertThat(recordRepository.findById(recordId)).isEmpty();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM cooking_record_menus WHERE cooking_record_id = ?",
                Long.class,
                recordId
        )).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM cooking_record_ingredients WHERE cooking_record_id = ?",
                Long.class,
                recordId
        )).isZero();
        assertThat(recordRepository.findById(other.getId())).isPresent();
        assertThat(ingredientRepository.findById(재료("닭고기").getId())).isPresent();
    }

    // 한국 기준 월 시작을 포함하고 다음 달 시작과 다른 사용자의 기록 제외
    @Test
    @DisplayName("월간 집계의 시작 포함과 종료 제외 및 사용자 구분")
    void 월간_집계의_시작_포함과_종료_제외_및_사용자_구분() {
        var day = 저장한_요일(DayOfWeek.MONDAY);
        var plan = day.getMealPlan();
        Instant from = Instant.parse("2026-10-31T15:00:00Z");
        Instant until = Instant.parse("2026-11-30T15:00:00Z");
        월간_기록(plan.getDays().get(0), from.minusNanos(1000), "1000", CostEstimationStatus.COMPLETE);
        월간_기록(plan.getDays().get(1), from, "6000", CostEstimationStatus.COMPLETE);
        월간_기록(plan.getDays().get(2), until.minusNanos(1000), "13000", CostEstimationStatus.PARTIAL);
        월간_기록(plan.getDays().get(3), until, "1000", CostEstimationStatus.COMPLETE);
        월간_기록(저장한_요일(DayOfWeek.MONDAY), from, "1000", CostEstimationStatus.COMPLETE);

        var result = recordRepository.summarizeByUserIdAndCompletedAtRange(plan.getUser().getId(), from, until);

        assertThat(result.getCompletedCount()).isEqualTo(2);
        assertThat(result.getEstimatedSavings()).isEqualByComparingTo("5000");
        assertThat(result.getPartialEstimationCount()).isEqualTo(1);
        assertThat(result.getUnavailableEstimationCount()).isZero();
    }

    // 미산정 횟수는 포함하되 null 절약액은 합산하지 않고 음수 합계 유지
    @Test
    @DisplayName("부분 산정과 미산정의 집계 및 음수 합계 유지")
    void 부분_산정과_미산정의_집계_및_음수_합계_유지() {
        var plan = 저장한_요일(DayOfWeek.MONDAY).getMealPlan();
        월간_기록(plan.getDays().get(0), COMPLETED_AT, "13000", CostEstimationStatus.COMPLETE);
        월간_기록(plan.getDays().get(1), COMPLETED_AT, "14000", CostEstimationStatus.PARTIAL);
        월간_기록(plan.getDays().get(2), COMPLETED_AT, "0", CostEstimationStatus.UNAVAILABLE);
        var result = recordRepository.summarizeByUserIdAndCompletedAtRange(
                plan.getUser().getId(),
                Instant.parse("2026-10-31T15:00:00Z"),
                Instant.parse("2026-11-30T15:00:00Z")
        );
        assertThat(result.getCompletedCount()).isEqualTo(3);
        assertThat(result.getEstimatedSavings()).isEqualByComparingTo("-3000");
        assertThat(result.getPartialEstimationCount()).isEqualTo(1);
        assertThat(result.getUnavailableEstimationCount()).isEqualTo(1);
    }

    // 기록 없음과 전체 미산정의 0원을 미산정 기록 수로 구분
    @Test
    @DisplayName("빈 기록과 전체 미산정의 정상 0원 구분")
    void 빈_기록과_전체_미산정의_정상_0원_구분() {
        var day = 저장한_요일(DayOfWeek.MONDAY);
        Long userId = day.getMealPlan().getUser().getId();
        Instant from = Instant.parse("2026-10-31T15:00:00Z");
        Instant until = Instant.parse("2026-11-30T15:00:00Z");
        var empty = recordRepository.summarizeByUserIdAndCompletedAtRange(userId, from, until);
        assertThat(empty.getCompletedCount()).isZero();
        assertThat(empty.getEstimatedSavings()).isZero();
        assertThat(empty.getPartialEstimationCount()).isZero();
        assertThat(empty.getUnavailableEstimationCount()).isZero();

        월간_기록(day, COMPLETED_AT, "0", CostEstimationStatus.UNAVAILABLE);
        var unavailable = recordRepository.summarizeByUserIdAndCompletedAtRange(userId, from, until);
        assertThat(unavailable.getCompletedCount()).isEqualTo(1);
        assertThat(unavailable.getEstimatedSavings()).isZero();
        assertThat(unavailable.getUnavailableEstimationCount()).isEqualTo(1);
    }

    // 다음 달 메뉴를 미리 조리한 기록도 계획 날짜가 아닌 실제 완료 월에 포함
    @Test
    @DisplayName("다음 달 계획의 사전 조리와 실제 완료 월 집계")
    void 다음_달_계획의_사전_조리와_실제_완료_월_집계() {
        var day = 저장한_요일(DayOfWeek.TUESDAY);
        var plan = day.getMealPlan();
        jdbcTemplate.update("UPDATE meal_plans SET week_start_date = ? WHERE id = ?",
                LocalDate.of(2026, 11, 30), plan.getId());
        entityManager.refresh(plan);
        월간_기록(day, Instant.parse("2026-11-28T03:00:00Z"), "6000", CostEstimationStatus.COMPLETE);
        var saved = recordRepository.findByDayIdAndUserId(day.getId(), plan.getUser().getId())
                .orElseThrow();
        assertThat(saved.getPlanDate()).isEqualTo(LocalDate.of(2026, 12, 1));
        var november = recordRepository.summarizeByUserIdAndCompletedAtRange(
                plan.getUser().getId(),
                Instant.parse("2026-10-31T15:00:00Z"),
                Instant.parse("2026-11-30T15:00:00Z")
        );
        assertThat(november.getCompletedCount()).isEqualTo(1);
        assertThat(november.getEstimatedSavings()).isEqualByComparingTo("6000");
        var december = recordRepository.summarizeByUserIdAndCompletedAtRange(
                plan.getUser().getId(),
                Instant.parse("2026-11-30T15:00:00Z"),
                Instant.parse("2026-12-31T15:00:00Z")
        );
        assertThat(december.getCompletedCount()).isZero();
    }

    // 완료 시각과 산정 상태를 지정하고 당시 외식 기준 금액과 재료 사용 내역 저장
    private void 월간_기록(MealPlanDay day, Instant completedAt, String cost, CostEstimationStatus status) {
        recordRepository.saveAndFlush(new CookingRecord(
                day.getMealPlan().getUser(),
                day,
                completedAt,
                new BigDecimal(cost),
                status,
                12000,
                메뉴(),
                사용량(status != CostEstimationStatus.COMPLETE, status == CostEstimationStatus.UNAVAILABLE)
        ));
    }

    // 사용자와 월~금 구성을 가진 확정 계획 저장 후 요청한 요일 반환
    private MealPlanDay 저장한_요일(DayOfWeek weekday) {
        User user = userRepository.saveAndFlush(new User(
                "cooking-" + UUID.randomUUID() + "@example.com",
                "encoded-password",
                "테스트사용자",
                Instant.parse("2026-11-06T00:00:00Z")
        ));
        MealPlan plan = new MealPlan(
                user,
                LocalDate.of(2026, 11, 23),
                false,
                0,
                Set.of(),
                Set.of()
        );
        MealPlanDay day = new MealPlanDay(plan, weekday, MealPlanDayType.ONE, List.of());
        for (DayOfWeek candidate : List.of(
                DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY,
                DayOfWeek.THURSDAY, DayOfWeek.FRIDAY
        )) {
            plan.addDay(candidate == weekday
                    ? day : new MealPlanDay(plan, candidate, MealPlanDayType.ONE, List.of()));
        }
        plan.confirm();
        planRepository.saveAndFlush(plan);
        return day;
    }

    // 전체 산정 상태의 완료 기록 생성
    private CookingRecord 기록(MealPlanDay day) {
        return 기록(
                day,
                new BigDecimal("6000"),
                CostEstimationStatus.COMPLETE,
                메뉴(),
                사용량(false, false)
        );
    }

    // 완료 당시 금액과 메뉴 및 사용 내역을 지정한 기록 생성
    private CookingRecord 기록(
            MealPlanDay day,
            BigDecimal cost,
            CostEstimationStatus status,
            List<CookingRecordMenu> menus,
            List<CookingRecordIngredient> ingredients
    ) {
        return new CookingRecord(
                day.getMealPlan().getUser(),
                day,
                COMPLETED_AT,
                cost,
                status,
                12000,
                menus,
                ingredients
        );
    }

    // 입력 순서와 무관한 메뉴 표시 순번 정렬 검증용 구성
    private List<CookingRecordMenu> 메뉴() {
        return List.of(
                new CookingRecordMenu("닭고기볶음", false, 1),
                new CookingRecordMenu("닭고기국", true, 0)
        );
    }

    // 수량 재료와 보유 중인 기본 재료의 완료 사용 내역
    private List<CookingRecordIngredient> 사용량(boolean chickenMissing, boolean saltMissing) {
        return List.of(
                new CookingRecordIngredient(
                        재료("닭고기"),
                        new BigDecimal("150"),
                        new BigDecimal("100"),
                        new BigDecimal("50"),
                        chickenMissing
                ),
                new CookingRecordIngredient(
                        재료("소금"),
                        new BigDecimal("2"),
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        saltMissing
                )
        );
    }

    // 기존 초기 재료를 이름으로 찾아 식별자 하드코딩 방지
    private Ingredient 재료(String name) {
        return ingredientRepository.findAll().stream()
                .filter(ingredient -> ingredient.getName().equals(name))
                .findFirst()
                .orElseThrow();
    }
}
