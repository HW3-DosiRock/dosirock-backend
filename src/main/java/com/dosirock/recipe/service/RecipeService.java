package com.dosirock.recipe.service;

import com.dosirock.external.ai.exception.AiGenerationException;
import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.recipe.dto.AiRecipeResponse;
import com.dosirock.recipe.dto.RecipeResponse;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

// 메뉴별 레시피 저장본 재사용과 중복 생성 방지 및 AI 호출과 저장 연결
@Service
@RequiredArgsConstructor
public class RecipeService {

    private static final Logger log = LoggerFactory.getLogger(RecipeService.class);
    // 사용자 소유 확인과 레시피 저장, 현재 재고와 가격의 응답 구성
    private final RecipeStorageService storageService;
    // 기존 180초 제한과 최대 2회 호출을 적용하는 상세 조리법 생성
    private final AiRecipeGenerationService generationService;
    // 같은 메뉴의 중복 AI 호출 차단, 앱 서버가 여러 대이면 서버 간 진행 정보 공유 필요
    private final Set<Long> generatingMenus = ConcurrentHashMap.newKeySet();

    // 저장본 우선 반환, AI 호출 전후의 DB 트랜잭션은 StorageService에서 분리
    @Transactional(propagation = Propagation.NEVER)
    public RecipeResult getOrCreate(Long userId, UUID sessionId, Long menuId) {
        // 소유권과 현재 세션을 확인한 뒤 저장본이 있으면 진행 표시 없이 반환
        var saved = storageService.findSaved(userId, sessionId, menuId);
        if (saved.isPresent()) {
            return new RecipeResult(saved.get(), false);
        }
        if (!generatingMenus.add(menuId)) {
            throw new BusinessException(ErrorCode.RECIPE_GENERATION_IN_PROGRESS);
        }
        try {
            // 첫 조회와 진행 등록 사이 다른 요청이 저장했을 수 있으므로 다시 확인
            var preparation = storageService.prepare(userId, sessionId, menuId);
            if (preparation.savedResponse() != null) {
                return new RecipeResult(preparation.savedResponse(), false);
            }
            // 입력 확보 트랜잭션 종료 후 사용자 락 없이 AI 생성
            var result = generationService.generate(preparation.input());
            // 작성 불가 응답은 빈 레시피로 저장하지 않고 생성 실패로 안내
            if (result.status() == AiRecipeResponse.Status.UNABLE) {
                throw new BusinessException(ErrorCode.RECIPE_GENERATION_FAILED);
            }
            // 세션과 메뉴 및 기존 저장본을 다시 확인한 뒤 조리 단계 저장
            return storageService.save(userId, sessionId, menuId, result);
        } catch (AiGenerationException exception) {
            // AI 서버의 오류 응답 내용 대신 실패 사유 코드만 기록
            log.warn("상세 레시피 생성 실패: {}", exception.getReason());
            ErrorCode code = switch (exception.getReason()) {
                case TIMEOUT -> ErrorCode.RECIPE_GENERATION_TIMEOUT;
                case SERVER_ERROR, NETWORK_ERROR, RATE_LIMITED, LOCAL_CAPACITY, INTERRUPTED ->
                        ErrorCode.RECIPE_GENERATION_UNAVAILABLE;
                case VALIDATION_FAILED, INVALID_RESPONSE, REFUSAL, INCOMPLETE -> ErrorCode.RECIPE_GENERATION_FAILED;
                default -> ErrorCode.INTERNAL_SERVER_ERROR;
            };
            throw new BusinessException(code);
        } finally {
            // 입력 오류와 생성 및 저장 실패를 포함한 모든 종료 경로의 진행 표시 해제
            generatingMenus.remove(menuId);
        }
    }

    // Controller의 HTTP 상태 결정에만 사용하는 신규 저장 여부와 응답
    public record RecipeResult(RecipeResponse response, boolean created) {
    }
}
