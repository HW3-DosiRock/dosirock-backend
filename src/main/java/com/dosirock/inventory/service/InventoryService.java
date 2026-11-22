package com.dosirock.inventory.service;

import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.global.response.CommonResponse;
import com.dosirock.idempotency.domain.IdempotencyOperation;
import com.dosirock.idempotency.service.IdempotencyService;
import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.inventory.domain.InventoryItem;
import com.dosirock.inventory.dto.InventoryItemResponse;
import com.dosirock.inventory.dto.InventoryItemUpsertRequest;
import com.dosirock.inventory.dto.InventoryItemsUpsertRequest;
import com.dosirock.inventory.dto.InventoryPriorityItemResponse;
import com.dosirock.inventory.repository.InventoryItemRepository;
import com.dosirock.user.domain.User;
import com.dosirock.user.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

// 로그인한 사용자의 냉장고와 사용 우선순위 조회, 최종 보유 정보의 단건과 일괄 저장 및 삭제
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
    // 재고 변경 요청의 사용자 행 락과 현재 로그인 세션 재확인
    private final UserService userService;
    // 이전 성공 응답 조회와 요청 처리 기록 저장
    private final IdempotencyService idempotencyService;
    // 정규화한 요청과 공통 성공 응답의 JSON 직렬화
    private final ObjectMapper objectMapper;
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

        LocalDate today = clock.instant().atZone(KOREA).toLocalDate();
        // 단건 오류 키는 접두사 없이 필드명만 사용
        if (upsertItem(
                user,
                ingredient,
                existing,
                request,
                "",
                today
        )) {
            user.increaseInventoryVersion();
        }
        return existing == null;
    }

    // 사용자 락과 현재 세션 확인 후 최종 보유 정보 일괄 저장 또는 이전 성공 응답 반환
    @Transactional
    public String saveItems(
            Long userId,
            UUID sessionId,
            UUID key,
            InventoryItemsUpsertRequest request
    ) {
        User user = userService.lockCurrentSessionUser(userId, sessionId);
        String requestHash = hashItemsRequest(request);
        Optional<String> previousResponse = idempotencyService.findResponse(
                userId,
                IdempotencyOperation.INVENTORY_ITEMS_UPSERT,
                key,
                requestHash
        );
        // 날짜나 재고가 바뀐 뒤의 정상 재요청도 최초 응답을 그대로 반환
        if (previousResponse.isPresent()) {
            return previousResponse.get();
        }

        List<Long> ingredientIds = request.items().stream()
                .map(InventoryItemsUpsertRequest.Item::ingredientId)
                .toList();
        Set<Long> uniqueIds = new HashSet<>();
        for (int index = 0; index < ingredientIds.size(); index++) {
            if (!uniqueIds.add(ingredientIds.get(index))) {
                throw invalidInput("items[" + index + "].ingredientId", "같은 재료를 중복으로 입력할 수 없습니다.");
            }
        }
        Map<Long, Ingredient> ingredients = new HashMap<>();
        for (Ingredient ingredient : ingredientRepository.findAllById(ingredientIds)) {
            ingredients.put(ingredient.getId(), ingredient);
        }
        for (int index = 0; index < ingredientIds.size(); index++) {
            Long ingredientId = ingredientIds.get(index);
            if (!ingredients.containsKey(ingredientId)) {
                throw new BusinessException(
                        ErrorCode.INGREDIENT_NOT_FOUND,
                        ErrorCode.INGREDIENT_NOT_FOUND.getMessage(),
                        Map.of("items[" + index + "].ingredientId", "등록되지 않은 재료입니다.")
                );
            }
        }
        Map<Long, InventoryItem> existingItems = new HashMap<>();
        for (InventoryItem item : inventoryItemRepository.findAllByUserIdAndIngredientIdIn(userId, ingredientIds)) {
            existingItems.put(item.getIngredient().getId(), item);
        }

        // 한 요청의 날짜 범위는 같은 한국 날짜를 기준으로 검증
        LocalDate today = clock.instant().atZone(KOREA).toLocalDate();
        boolean changed = false;
        for (int index = 0; index < request.items().size(); index++) {
            InventoryItemsUpsertRequest.Item item = request.items().get(index);
            InventoryItemUpsertRequest itemRequest = new InventoryItemUpsertRequest(
                    item.quantity(), item.expirationDate(), item.present()
            );
            if (upsertItem(
                    user,
                    ingredients.get(item.ingredientId()),
                    existingItems.get(item.ingredientId()),
                    itemRequest,
                    "items[" + index + "].",
                    today
            )) {
                changed = true;
            }
        }
        if (changed) {
            user.increaseInventoryVersion();
        }
        String responseBody = objectMapper.writeValueAsString(CommonResponse.noData());
        idempotencyService.saveResponse(
                user,
                IdempotencyOperation.INVENTORY_ITEMS_UPSERT,
                key,
                requestHash,
                responseBody
        );
        return responseBody;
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

    // 단건과 일괄 저장의 입력 검증 및 변경 여부 판정, 버전 증가는 saveItem과 saveItems에서 처리
    private boolean upsertItem(
            User user,
            Ingredient ingredient,
            InventoryItem existing,
            InventoryItemUpsertRequest request,
            String fieldPrefix,
            LocalDate today
    ) {
        if (ingredient.getManagementType() == IngredientManagementType.QUANTITY) {
            validateQuantityRequest(
                    ingredient,
                    existing,
                    request,
                    fieldPrefix,
                    today
            );
            if (existing != null) {
                return existing.changeQuantity(request.quantity(), request.expirationDate());
            }
            inventoryItemRepository.save(new InventoryItem(
                    user,
                    ingredient,
                    request.quantity(),
                    request.expirationDate()
            ));
        } else {
            validatePresenceRequest(request, fieldPrefix);
            if (existing != null) {
                return false;
            }
            inventoryItemRepository.save(new InventoryItem(user, ingredient));
        }
        return true;
    }

    // 원래 입력 순서를 유지한 채 복사본만 정렬하고 수량 끝자리 0을 제거한 요청 해시 생성
    private String hashItemsRequest(InventoryItemsUpsertRequest request) {
        List<InventoryItemsUpsertRequest.Item> normalized = request.items().stream()
                .sorted(Comparator.comparing(InventoryItemsUpsertRequest.Item::ingredientId))
                .map(item -> new InventoryItemsUpsertRequest.Item(
                        item.ingredientId(),
                        item.quantity() == null ? null : item.quantity().stripTrailingZeros(),
                        item.expirationDate(),
                        item.present()
                ))
                .toList();
        try {
            byte[] hashBytes = MessageDigest.getInstance("SHA-256")
                    .digest(objectMapper.writeValueAsBytes(normalized));
            return HexFormat.of().formatHex(hashBytes);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("일괄 저장 요청 해시 계산 실패", exception);
        }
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
            InventoryItemUpsertRequest request,
            String fieldPrefix,
            LocalDate today
    ) {
        if (request.present() != null) {
            throw invalidInput(fieldPrefix + "present", "수량 관리 재료에는 보유 여부를 입력할 수 없습니다.");
        }
        BigDecimal quantity = request.quantity();
        if (quantity == null) {
            throw invalidInput(fieldPrefix + "quantity", "보유량을 입력해 주세요.");
        }
        int decimalPlaces = Math.max(quantity.stripTrailingZeros().scale(), 0);
        if (decimalPlaces > ingredient.getDecimalPlaces()) {
            throw invalidInput(fieldPrefix + "quantity", "재료의 허용 소수 자릿수를 초과했습니다.");
        }
        LocalDate expirationDate = request.expirationDate();
        if (expirationDate == null) {
            throw invalidInput(fieldPrefix + "expirationDate", "소비기한을 입력해 주세요.");
        }
        // 같은 날짜를 유지하는 수량 수정에는 과거 날짜도 허용
        if (existing != null && expirationDate.equals(existing.getExpirationDate())) {
            return;
        }
        LocalDate lastDate = today.plusMonths(24).with(TemporalAdjusters.lastDayOfMonth());
        if (expirationDate.isBefore(today) || expirationDate.isAfter(lastDate)) {
            throw invalidInput(fieldPrefix + "expirationDate", "소비기한은 오늘부터 24개월 뒤 달의 말일까지 입력해 주세요.");
        }
    }

    // 기본 재료의 보유 상태와 수량 및 날짜 미입력 검증
    private void validatePresenceRequest(InventoryItemUpsertRequest request, String fieldPrefix) {
        if (!Boolean.TRUE.equals(request.present())) {
            throw invalidInput(fieldPrefix + "present", "기본 재료는 보유 상태로만 저장할 수 있습니다. 미보유 전환은 삭제 API를 사용해 주세요.");
        }
        if (request.quantity() != null) {
            throw invalidInput(fieldPrefix + "quantity", "기본 재료에는 보유량을 입력할 수 없습니다.");
        }
        if (request.expirationDate() != null) {
            throw invalidInput(fieldPrefix + "expirationDate", "기본 재료에는 소비기한을 입력할 수 없습니다.");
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
