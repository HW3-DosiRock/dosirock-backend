package com.dosirock.mealplan.service;

import com.dosirock.external.ai.exception.AiGenerationException;
import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.mealplan.dto.AiMealPlanDayRequest;
import com.dosirock.mealplan.dto.CreateMealPlanRequest;
import com.dosirock.mealplan.dto.CurrentMealPlanResponse;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

// 사용자별 주간 계획의 최초 생성과 다시 제안 진행 관리 및 AI 호출과 저장 연결
@Service
@RequiredArgsConstructor
public class MealPlanService {

    // AI 서버의 오류 응답 내용 대신 실패 사유 코드만 로그에 기록
    private static final Logger log = LoggerFactory.getLogger(MealPlanService.class);

    // 입력 확보와 최종 저장, 실제 조회 및 확정의 트랜잭션 처리
    private final MealPlanStorageService storageService;
    // 내부 재시도와 전체 제한시간을 포함한 기존 AI 생성 처리
    private final AiMealPlanGenerationService generationService;

    // 같은 사용자에 대한 중복 AI 호출 차단, 앱 서버가 여러 대이면 서버 간 진행 정보 공유 필요
    private final Set<Long> generatingUsers = ConcurrentHashMap.newKeySet();

    // 현재 대상 주의 저장 계획과 이용 정보 조회
    public CurrentMealPlanResponse getCurrent(Long userId) {
        return storageService.getCurrent(userId);
    }

    // DB 트랜잭션 없이 AI 호출, 입력 확보와 결과 저장은 각각 별도 트랜잭션
    @Transactional(propagation = Propagation.NEVER)
    public CurrentMealPlanResponse create(
            Long userId,
            UUID sessionId,
            CreateMealPlanRequest request
    ) {
        return generate(userId, () -> {
            // 생성 조건과 입력 확보를 마친 뒤 DB 트랜잭션 종료
            var snapshot = storageService.prepare(userId, sessionId, request);
            // 사용자 락 없이 AI 생성, 전체 제한시간과 내부 재시도는 생성 Service에서 처리
            var result = generationService.generate(snapshot.input());
            // AI 처리 중 달라진 세션과 대상 주 및 한도를 저장 트랜잭션에서 재확인
            return storageService.save(userId, sessionId, snapshot, result);
        });
    }

    // 확정 전 계획의 전체 다시 제안, AI 처리 전후의 트랜잭션 분리
    @Transactional(propagation = Propagation.NEVER)
    public CurrentMealPlanResponse regenerate(
            Long userId,
            UUID sessionId,
            Long mealPlanId,
            CreateMealPlanRequest request
    ) {
        return generate(userId, () -> {
            // 기존 구성과 변경 조건 확보 후 사용자 락 없이 AI 요청
            var snapshot = storageService.prepareRegeneration(userId, sessionId, mealPlanId, request);
            var result = generationService.regenerate(snapshot.input(), snapshot.previousPlan());
            // 처리 중 달라진 계획과 세션 및 한도를 재확인하고 교체
            return storageService.saveRegeneration(userId, sessionId, mealPlanId, snapshot, result);
        });
    }

    // 저장된 추천 조건으로 선택한 요일 생성, AI 처리 전후의 트랜잭션 분리
    @Transactional(propagation = Propagation.NEVER)
    public CurrentMealPlanResponse regenerateDay(
            Long userId,
            UUID sessionId,
            Long mealPlanId,
            DayOfWeek dayOfWeek
    ) {
        return generate(userId, () -> {
            // 저장된 추천 조건과 주간 계획 확보 후 DB 트랜잭션 종료
            var snapshot = storageService.prepareDayRegeneration(userId, sessionId, mealPlanId, dayOfWeek);
            var input = new AiMealPlanDayRequest(snapshot.input(), snapshot.previousPlan(), dayOfWeek);
            // 사용자 락 없이 하루 생성과 유지할 요일을 합친 주간 계획 검증
            var result = generationService.generateDay(input);
            // 저장할 때는 대상 요일만 교체하고 다른 요일과 추천 조건 유지
            return storageService.saveDayRegeneration(
                    userId,
                    sessionId,
                    mealPlanId,
                    dayOfWeek,
                    snapshot,
                    result
            );
        });
    }

    // 최초 생성과 다시 제안의 진행 관리 및 공개 오류 변환 공유
    private CurrentMealPlanResponse generate(Long userId, Supplier<CurrentMealPlanResponse> action) {
        // 동일 사용자의 중복 AI 호출을 막기 위한 생성 진행 등록
        if (!generatingUsers.add(userId)) {
            throw new BusinessException(ErrorCode.MEALPLAN_GENERATION_IN_PROGRESS);
        }
        try {
            return action.get();
        } catch (AiGenerationException exception) {
            log.warn("주간 계획 생성 실패: {}", exception.getReason());
            // AI 서버의 오류 내용과 인증 정보를 응답에 포함하지 않고 서비스 오류로 변환
            ErrorCode code = switch (exception.getReason()) {
                case TIMEOUT -> ErrorCode.MEALPLAN_GENERATION_TIMEOUT;
                case SERVER_ERROR, NETWORK_ERROR, RATE_LIMITED, LOCAL_CAPACITY, INTERRUPTED ->
                        ErrorCode.MEALPLAN_GENERATION_UNAVAILABLE;
                case VALIDATION_FAILED, INVALID_RESPONSE, REFUSAL, INCOMPLETE ->
                        ErrorCode.MEALPLAN_GENERATION_FAILED;
                case CONFIGURATION, AUTHENTICATION, QUOTA_EXCEEDED, INVALID_REQUEST ->
                        ErrorCode.INTERNAL_SERVER_ERROR;
            };
            throw new BusinessException(code);
        } finally {
            // 입력 오류와 저장 실패를 포함한 모든 종료 경로의 진행 표시 해제
            generatingUsers.remove(userId);
        }
    }

    // 인증된 사용자의 계획 확정과 반복 요청의 변경 없는 성공
    public void confirm(Long userId, UUID sessionId, Long mealPlanId) {
        storageService.confirm(userId, sessionId, mealPlanId);
    }
}
