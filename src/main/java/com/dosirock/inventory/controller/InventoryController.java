package com.dosirock.inventory.controller;

import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.global.response.CommonResponse;
import com.dosirock.global.response.ListResponse;
import com.dosirock.global.security.AuthenticatedUser;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.inventory.dto.InventoryItemResponse;
import com.dosirock.inventory.dto.InventoryItemUpsertRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

// [더미] 냉장고 재고 API
// shortcut: 사용자 공통 고정 응답과 저장 없는 성공 처리, 실제 냉장고 구현 시 교체
@RestController
@RequiredArgsConstructor
@RequestMapping(value = "/api/inventory", produces = MediaType.APPLICATION_JSON_VALUE)
public class InventoryController {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final IngredientRepository ingredientRepository;

    // 내 냉장고 재료 목록: GET /api/inventory
    @GetMapping
    public CommonResponse<ListResponse<InventoryItemResponse>> getMyItems(
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return CommonResponse.success(ListResponse.of(dummyItems()));
    }

    // 사용자와 관계없이 반환하는 고정 재고 6종
    private List<InventoryItemResponse> dummyItems() {
        LocalDate today = LocalDate.now(SEOUL);
        return List.of(
                new InventoryItemResponse(1L, "양파", "g", "QUANTITY", new BigDecimal("300"), today.plusDays(14), null),
                new InventoryItemResponse(25L, "팽이버섯", "g", "QUANTITY", new BigDecimal("150"), today.plusDays(1), null),
                new InventoryItemResponse(35L, "닭고기", "g", "QUANTITY", new BigDecimal("500"), today.plusDays(2), null),
                new InventoryItemResponse(39L, "달걀", "개", "QUANTITY", new BigDecimal("4"), today.plusDays(10), null),
                new InventoryItemResponse(40L, "두부", "g", "QUANTITY", new BigDecimal("300"), today.plusDays(3), null),
                new InventoryItemResponse(57L, "간장", "ml", "PRESENCE", null, null, true)
        );
    }

    // 냉장고에 재료 넣기 (있으면 수정): PUT /api/inventory/{ingredientId}
    // 본문 업무 검증과 실제 저장 없이 고정 목록의 포함 여부에 따른 상태 코드 반환
    @PutMapping(value = "/{ingredientId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonResponse<Void>> upsertItem(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long ingredientId,
            @RequestBody InventoryItemUpsertRequest request
    ) {
        requireIngredient(ingredientId);
        boolean exists = dummyItems().stream().anyMatch(item -> item.ingredientId().equals(ingredientId));
        return ResponseEntity.status(exists ? HttpStatus.OK : HttpStatus.CREATED).body(CommonResponse.noData());
    }

    // 냉장고 재료 삭제 응답: DELETE /api/inventory/{ingredientId}
    // 더미 목록은 유지하며 유효한 재료의 삭제 요청은 반복해도 200 반환
    @DeleteMapping("/{ingredientId}")
    public CommonResponse<Void> deleteItem(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long ingredientId
    ) {
        requireIngredient(ingredientId);
        return CommonResponse.noData();
    }

    // 기존 재료 카탈로그의 존재 여부만 확인하는 더미 오류 분기
    private void requireIngredient(Long ingredientId) {
        if (!ingredientRepository.existsById(ingredientId)) {
            throw new BusinessException(ErrorCode.INGREDIENT_NOT_FOUND);
        }
    }
}
