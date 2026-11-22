package com.dosirock.external.ai.exception;

import lombok.Getter;

import java.time.Duration;

// AI 서버의 오류 응답 내용과 인증 정보 없이 호출 실패와 재시도 판단 정보 전달
@Getter
public class AiGenerationException extends RuntimeException {

    // 호출 실패 원인, 재시도 가능 여부와 안내 문구의 판정 기준
    private final Reason reason;
    // AI 서버가 안내한 재시도 대기시간, 미제공 시 null
    private final Duration retryAfter;
    // 미완료 응답의 사유 코드, 미제공 시 null
    private final String incompleteReason;

    // 생성자: 대기 안내가 없는 호출 실패
    public AiGenerationException(Reason reason) {
        this(reason, null);
    }

    // 생성자: 호출 실패와 제공된 재시도 대기시간
    public AiGenerationException(Reason reason, Duration retryAfter) {
        this(reason, retryAfter, null);
    }

    // 생성자: 호출 실패와 재시도 안내 및 미완료 사유 코드
    public AiGenerationException(
            Reason reason,
            Duration retryAfter,
            String incompleteReason
    ) {
        super(reason.message);
        this.reason = reason;
        this.retryAfter = retryAfter;
        this.incompleteReason = incompleteReason;
    }

    // 생성 Service의 추가 호출 여부 판단에 사용
    public boolean isRetryable() {
        return reason.retryable;
    }

    // 공개 API 오류 코드와 구분하는 내부 호출 실패 원인
    public enum Reason {
        CONFIGURATION(false, "OpenAI 인증키와 모델 설정을 확인해 주세요."),
        INVALID_REQUEST(false, "AI 호출 입력과 제한시간을 확인해 주세요."),
        AUTHENTICATION(false, "OpenAI 호출 권한을 확인해 주세요."),
        QUOTA_EXCEEDED(false, "OpenAI 크레딧과 이용 한도를 확인해 주세요."),
        RATE_LIMITED(true, "OpenAI 요청 한도로 호출이 지연됐습니다."),
        SERVER_ERROR(true, "OpenAI 서버에서 일시적인 오류가 발생했습니다."),
        NETWORK_ERROR(true, "OpenAI 연결 중 오류가 발생했습니다."),
        LOCAL_CAPACITY(false, "AI 요청 전송이 혼잡합니다. 잠시 후 다시 시도해 주세요."),
        TIMEOUT(true, "AI 호출 제한시간을 초과했습니다."),
        INTERRUPTED(false, "AI 호출이 중단됐습니다."),
        REFUSAL(false, "AI가 요청에 대한 응답을 거절했습니다."),
        INCOMPLETE(false, "AI 응답이 완료되지 않았습니다."),
        INVALID_RESPONSE(true, "AI 응답 형식을 확인할 수 없습니다."),
        VALIDATION_FAILED(false, "AI 응답이 검증 기준을 충족하지 못했습니다.");

        private final boolean retryable;
        private final String message;

        // 생성자: 실패 원인별 재시도 여부와 내부 안내
        Reason(boolean retryable, String message) {
            this.retryable = retryable;
            this.message = message;
        }
    }
}
