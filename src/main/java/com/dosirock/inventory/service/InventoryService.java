package com.dosirock.inventory.service;

import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.inventory.domain.InventoryItem;
import com.dosirock.inventory.dto.InventoryItemResponse;
import com.dosirock.inventory.dto.InventoryItemUpsertRequest;
import com.dosirock.inventory.dto.InventoryPriorityItemResponse;
import com.dosirock.inventory.repository.InventoryItemRepository;
import com.dosirock.user.domain.User;
import com.dosirock.user.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// 로그인한 사용자의 냉장고 조회와 최종 보유 정보 저장 및 삭제
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class InventoryService {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    // 사용 우선순위 조회의 소비기한 상한 계산용 일수
    private static final long PRIORITY_WITHIN_DAYS = 7;

    // 사용자별 재고 조회와 저장 및 삭제
    private final InventoryItemRepository inventoryItemRepository;
    // 공통 재료의 존재 여부와 관리 기준 조회
    private final IngredientRepository ingredientRepository;
    // 재고와 연결할 사용자 조회, 변경 순서 보장을 위한 행 락과 현재 세션 확인
    private final UserService userService;
    // 소비기한 입력 범위의 한국 날짜 판정용 Clock
    private final Clock clock;

    // 사용자별 재고와 재료 기준 정보 조회
    public List<InventoryItemResponse> getItems(Long userId) {
        return inventoryItemRepository.findAllByUserIdOrderByIngredientCategoryAscIngredientDisplayOrderAsc(userId)
                .stream()
                .map(InventoryItemResponse::from)
                .toList();
    }

    // 기한이 지난 재료를 포함한 사용 우선순위와 한국 날짜 기준 남은 일수 조회
    public List<InventoryPriorityItemResponse> getPriorityItems(Long userId) {
        LocalDate today = clock.instant().atZone(KOREA).toLocalDate();
        return inventoryItemRepository.findPriorityItems(userId, today.plusDays(PRIORITY_WITHIN_DAYS))
                .stream()
                .map(item -> InventoryPriorityItemResponse.from(
                        item,
                        ChronoUnit.DAYS.between(today, item.getExpirationDate())
                ))
                .toList();
    }

    // 최종 보유 정보의 신규 등록 또는 수정, 신규 등록이면 true 반환
    @Transactional
    public boolean saveItem(
            Long userId,
            UUID sessionId,
            Long ingredientId,
            InventoryItemUpsertRequest request
    ) {
        User user = userService.lockCurrentSessionUser(userId, sessionId);
        Ingredient ingredient = findIngredient(ingredientId);
        InventoryItem existing = inventoryItemRepository.findByUserIdAndIngredientId(userId, ingredientId)
                .orElse(null);

        // 재료 기준에 따른 요청 오류를 엔티티 호출 전에 필드별 400 응답으로 변환
        if (ingredient.getManagementType() == IngredientManagementType.QUANTITY) {
            validateQuantityRequest(ingredient, existing, request);
            if (existing != null) {
                // 수량과 날짜가 실제로 달라진 경우에만 재고 변경 버전 증가
                if (existing.changeQuantity(request.quantity(), request.expirationDate())) {
                    user.increaseInventoryVersion();
                }
                return false;
            }
            inventoryItemRepository.save(new InventoryItem(
                    user,
                    ingredient,
                    request.quantity(),
                    request.expirationDate()
            ));
        } else {
            validatePresenceRequest(request);
            if (existing != null) {
                return false;
            }
            inventoryItemRepository.save(new InventoryItem(user, ingredient));
        }
        // 신규 재고와 변경 버전의 단일 트랜잭션 반영
        user.increaseInventoryVersion();
        return true;
    }

    // 유효한 재료의 본인 재고 삭제, 재고 부재와 반복 삭제도 정상 처리
    @Transactional
    public void deleteItem(Long userId, UUID sessionId, Long ingredientId) {
        User user = userService.lockCurrentSessionUser(userId, sessionId);
        findIngredient(ingredientId);
        inventoryItemRepository.findByUserIdAndIngredientId(userId, ingredientId)
                .ifPresent(item -> {
                    inventoryItemRepository.delete(item);
                    user.increaseInventoryVersion();
                });
    }

    // 미등록 재료 ID를 저장과 삭제에 공통 적용하는 404 응답으로 변환
    private Ingredient findIngredient(Long ingredientId) {
        return ingredientRepository.findById(ingredientId)
                .orElseThrow(() -> new BusinessException(ErrorCode.INGREDIENT_NOT_FOUND));
    }

    // 수량 재료의 최종 보유량과 정밀도 및 소비기한 검증
    private void validateQuantityRequest(
            Ingredient ingredient,
            InventoryItem existing,
            InventoryItemUpsertRequest request
    ) {
        if (request.present() != null) {
            throw invalidInput("present", "수량 관리 재료에는 보유 여부를 입력할 수 없습니다.");
        }
        BigDecimal quantity = request.quantity();
        if (quantity == null) {
            throw invalidInput("quantity", "보유량을 입력해 주세요.");
        }
        int decimalPlaces = Math.max(quantity.stripTrailingZeros().scale(), 0);
        if (decimalPlaces > ingredient.getDecimalPlaces()) {
            throw invalidInput("quantity", "재료의 허용 소수 자릿수를 초과했습니다.");
        }
        LocalDate expirationDate = request.expirationDate();
        if (expirationDate == null) {
            throw invalidInput("expirationDate", "소비기한을 입력해 주세요.");
        }
        // 같은 날짜를 유지하는 수량 수정에는 과거 날짜도 허용
        if (existing != null && expirationDate.equals(existing.getExpirationDate())) {
            return;
        }
        LocalDate today = clock.instant().atZone(KOREA).toLocalDate();
        LocalDate lastDate = today.plusMonths(24).with(TemporalAdjusters.lastDayOfMonth());
        if (expirationDate.isBefore(today) || expirationDate.isAfter(lastDate)) {
            throw invalidInput("expirationDate", "소비기한은 오늘부터 24개월 뒤 달의 말일까지 입력해 주세요.");
        }
    }

    // 기본 재료의 보유 상태와 수량 및 날짜 미입력 검증
    private void validatePresenceRequest(InventoryItemUpsertRequest request) {
        if (!Boolean.TRUE.equals(request.present())) {
            throw invalidInput("present", "기본 재료는 보유 상태로만 저장할 수 있습니다. 미보유 전환은 삭제 API를 사용해 주세요.");
        }
        if (request.quantity() != null) {
            throw invalidInput("quantity", "기본 재료에는 보유량을 입력할 수 없습니다.");
        }
        if (request.expirationDate() != null) {
            throw invalidInput("expirationDate", "기본 재료에는 소비기한을 입력할 수 없습니다.");
        }
    }

    // 기존 검증 오류 형식과 같은 필드별 안내를 담는 업무 예외 생성
    private static BusinessException invalidInput(String field, String message) {
        return new BusinessException(
                ErrorCode.VALIDATION_ERROR,
                ErrorCode.VALIDATION_ERROR.getMessage(),
                Map.of(field, message)
        );
    }
}
