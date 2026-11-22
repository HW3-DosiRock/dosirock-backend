package com.dosirock.cooking.service;

import com.dosirock.cooking.domain.CookingInventoryCalculator;
import com.dosirock.cooking.domain.CookingInventoryCalculator.Requirement;
import com.dosirock.cooking.domain.CookingRecord;
import com.dosirock.cooking.domain.CookingRecordIngredient;
import com.dosirock.cooking.domain.CookingRecordMenu;
import com.dosirock.cooking.dto.CookingCompletionResponse;
import com.dosirock.cooking.repository.CookingRecordRepository;
import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.global.response.CommonResponse;
import com.dosirock.idempotency.domain.IdempotencyOperation;
import com.dosirock.idempotency.service.IdempotencyService;
import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.inventory.domain.InventoryItem;
import com.dosirock.inventory.repository.InventoryItemRepository;
import com.dosirock.mealplan.domain.MealPlanIngredient;
import com.dosirock.mealplan.domain.MealPlanStatus;
import com.dosirock.mealplan.repository.MealPlanDayRepository;
import com.dosirock.mealplan.repository.MealPlanMenuRepository;
import com.dosirock.mealplan.repository.MealPlanRepository;
import com.dosirock.mealplan.service.MealPlanWeekService;
import com.dosirock.price.domain.IngredientAmount;
import com.dosirock.price.service.PriceService;
import com.dosirock.user.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

// 확정된 하루 도시락의 재고 차감과 조리 기록, 요청 키의 성공 응답 저장
@Service
@RequiredArgsConstructor
public class CookingService {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    // 같은 사용자의 변경 요청을 순서대로 처리하기 위한 행 락과 현재 세션 확인
    private final UserService userService;
    // 완료할 계획의 소유권과 확정 상태 조회
    private final MealPlanRepository planRepository;
    // 완료할 요일과 상비 반찬 사용량 조회
    private final MealPlanDayRepository dayRepository;
    // 국과 조리 요리의 재료 사용량 일괄 조회
    private final MealPlanMenuRepository menuRepository;
    // 현재 재고 조회와 같은 트랜잭션의 수량 변경
    private final InventoryItemRepository inventoryRepository;
    // 중복 완료 확인과 완료 당시 기록 저장
    private final CookingRecordRepository recordRepository;
    // 하루 전체 사용량의 재료비와 산정 상태 계산
    private final PriceService priceService;
    // 7일간 보관하는 이전 성공 응답 조회와 저장
    private final IdempotencyService idempotencyService;
    // 전달받은 한국 날짜의 대상 주 판정
    private final MealPlanWeekService weekService;
    // 대상 주와 기록 시각에 공통 적용할 기준 시각
    private final Clock clock;
    // 재요청에 그대로 반환할 공통 성공 응답 JSON 생성
    private final ObjectMapper mapper;

    // 사용자 락 안에서 하루 전체 완료와 재고 및 기록, 성공 응답을 함께 반영
    @Transactional
    public String complete(
            Long userId,
            UUID sessionId,
            Long mealPlanId,
            DayOfWeek dayOfWeek,
            UUID key
    ) {
        if (dayOfWeek == null || dayOfWeek.getValue() > DayOfWeek.FRIDAY.getValue()) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    ErrorCode.VALIDATION_ERROR.getMessage(),
                    Map.of("dayOfWeek", "월요일부터 금요일까지 선택해 주세요.")
            );
        }

        // 락 대기 중 종료된 세션을 확인한 뒤 날짜와 저장 시각에 같은 기준 적용
        var user = userService.lockCurrentSessionUser(userId, sessionId);
        var completedAt = clock.instant();
        String requestHash = requestHash(mealPlanId, dayOfWeek);
        var previous = idempotencyService.findResponse(
                userId,
                IdempotencyOperation.COOKING_COMPLETE,
                key,
                requestHash
        );
        // 주 전환 후에도 이전 성공 요청은 날짜나 상태 재검사 없이 같은 응답 반환
        if (previous.isPresent()) {
            return previous.get();
        }

        // 신규 요청만 소유권과 현재 대상 주, 확정 상태 및 미완료 여부 확인
        var plan = planRepository.findByIdAndUserId(mealPlanId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.MEALPLAN_NOT_FOUND));
        var week = weekService.resolve(completedAt.atZone(KOREA).toLocalDate()).weekStartDate();
        if (!plan.getWeekStartDate().equals(week)) {
            throw new BusinessException(ErrorCode.MEALPLAN_WEEK_CHANGED);
        }
        if (plan.getStatus() != MealPlanStatus.CONFIRMED) {
            throw new BusinessException(ErrorCode.COOKING_PLAN_NOT_CONFIRMED);
        }
        var day = dayRepository.findAllWithReadySidesByMealPlanId(mealPlanId).stream()
                .filter(candidate -> candidate.getWeekday() == dayOfWeek)
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.MEALPLAN_NOT_FOUND));
        if (recordRepository.findByDayIdAndUserId(day.getId(), userId).isPresent()) {
            throw new BusinessException(ErrorCode.COOKING_ALREADY_COMPLETED);
        }

        // 다른 요일의 필요량을 미리 빼지 않고 완료할 요일의 국과 요리, 상비 반찬 사용량 합산
        var menus = menuRepository.findAllWithIngredientsByMealPlanId(mealPlanId).stream()
                .filter(menu -> menu.getDay().getId().equals(day.getId()))
                .toList();
        Map<Long, Ingredient> ingredients = new LinkedHashMap<>();
        List<Requirement> requirements = new ArrayList<>();
        for (var menu : menus) {
            addRequirements(menu.getIngredients(), ingredients, requirements);
        }
        addRequirements(day.getReadySides(), ingredients, requirements);

        // 같은 사용자 락으로 보호된 재고를 계산과 실제 차감에 공통 사용
        Map<Long, InventoryItem> inventory = new HashMap<>();
        Map<Long, BigDecimal> quantities = new HashMap<>();
        Set<Long> present = new HashSet<>();
        for (var item : inventoryRepository.findAllByUserIdOrderByIngredientCategoryAscIngredientDisplayOrderAsc(userId)) {
            Long ingredientId = item.getIngredient().getId();
            inventory.put(ingredientId, item);
            if (item.getIngredient().getManagementType() == IngredientManagementType.PRESENCE) {
                present.add(ingredientId);
            } else {
                quantities.put(ingredientId, item.getQuantity());
            }
        }
        var deductions = CookingInventoryCalculator.calculate(requirements, quantities, present);
        // 메뉴별 반올림 금액을 더하지 않고 하루 합산 필요량으로 한 번만 비용 계산
        var cost = priceService.estimateRecipeCost(deductions.stream()
                .map(item -> new IngredientAmount(
                        item.ingredientId(),
                        item.requiredQuantity(),
                        ingredients.get(item.ingredientId()).getUnit()
                ))
                .toList());
        Set<Long> missingPrices = new HashSet<>(cost.missingPriceIngredientIds());

        // 계산된 차감량만 반영하고 소비기한 유지, 실제 변경이 있으면 버전 한 번 증가
        boolean changed = false;
        for (var deduction : deductions) {
            if (deduction.deductedQuantity().signum() > 0) {
                var item = inventory.get(deduction.ingredientId());
                if (item.changeQuantity(
                        item.getQuantity().subtract(deduction.deductedQuantity()),
                        item.getExpirationDate()
                )) {
                    changed = true;
                }
            }
        }
        if (changed) {
            user.increaseInventoryVersion();
        }

        // 이후 가격과 설정 변경에 영향받지 않도록 완료 당시 메뉴와 사용량 및 금액 보관
        CookingRecord record = new CookingRecord(
                user,
                day,
                completedAt,
                cost.totalCost(),
                cost.status(),
                user.getDiningOutCost(),
                menus.stream()
                        .map(menu -> new CookingRecordMenu(
                                menu.getName(), menu.isSoup(), menu.getDisplayOrder()
                        ))
                        .toList(),
                deductions.stream()
                        .map(item -> new CookingRecordIngredient(
                                ingredients.get(item.ingredientId()),
                                item.requiredQuantity(),
                                item.deductedQuantity(),
                                item.shortageQuantity(),
                                missingPrices.contains(item.ingredientId())
                        ))
                        .toList()
        );
        recordRepository.saveAndFlush(record);
        var response = new CookingCompletionResponse(
                record.getId(),
                completedAt,
                record.getEstimatedCost(),
                record.getEstimationStatus(),
                cost.missingPriceIngredientIds(),
                record.getEstimatedSavings()
        );

        // 응답 생성이나 요청 키 저장에 실패해도 앞선 재고와 기록을 함께 롤백
        String body = mapper.writeValueAsString(CommonResponse.success(response));
        idempotencyService.saveResponse(
                user,
                IdempotencyOperation.COOKING_COMPLETE,
                key,
                requestHash,
                body
        );
        return body;
    }

    // 하루 구성의 사용량을 기준 재료 정보와 계산 입력으로 변환
    private void addRequirements(
            List<MealPlanIngredient> amounts,
            Map<Long, Ingredient> ingredients,
            List<Requirement> requirements
    ) {
        for (var amount : amounts) {
            var ingredient = amount.getIngredient();
            ingredients.putIfAbsent(ingredient.getId(), ingredient);
            requirements.add(new Requirement(
                    ingredient.getId(),
                    ingredient.getManagementType(),
                    amount.getQuantity()
            ));
        }
    }

    // 서버 재시작 후에도 같은 대상이 같은 해시를 갖도록 계획 ID와 요일을 고정 형식으로 연결
    private String requestHash(Long mealPlanId, DayOfWeek dayOfWeek) {
        try {
            byte[] bytes = (mealPlanId + ":" + dayOfWeek.name()).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("조리 완료 요청을 확인할 수 없습니다.", exception);
        }
    }
}
