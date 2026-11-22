package com.dosirock.external.kape.exception;

import lombok.Getter;

// 요청 주소와 인증키, KAPE 서버의 응답 내용 없이 호출 실패 원인 전달
@Getter
public class KapePriceException extends RuntimeException {

    // 호출 실패 원인, 재시도 가능 여부의 판정 기준
    private final Reason reason;

    // 생성자: 인증키가 포함될 수 있는 원인 예외를 담지 않는 호출 실패
    public KapePriceException(Reason reason) {
        super(reason.message);
        this.reason = reason;
    }

    // 수집 Service의 추가 호출 여부 판단에 사용
    public boolean isRetryable() {
        return reason.retryable;
    }

    // 공개 API 오류 코드와 구분하는 내부 호출 실패 원인
    public enum Reason {
        CONFIGURATION(false, "KAPE 호출 주소와 인증키 설정을 확인해 주세요."),
        AUTHENTICATION(false, "KAPE 호출 권한을 확인해 주세요."),
        BAD_REQUEST(false, "KAPE 호출 요청을 확인해 주세요."),
        SERVER_ERROR(true, "KAPE 서버에서 일시적인 오류가 발생했습니다."),
        TIMEOUT(true, "KAPE 호출 제한시간을 초과했습니다."),
        NETWORK_ERROR(true, "KAPE 연결 중 오류가 발생했습니다."),
        INVALID_RESPONSE(false, "KAPE 응답 형식을 확인할 수 없습니다."),
        INTERRUPTED(false, "KAPE 호출이 중단됐습니다.");

        private final boolean retryable;
        private final String message;

        // 생성자: 실패 원인의 재시도 가능 여부와 고정 안내 문구 지정
        Reason(boolean retryable, String message) {
            this.retryable = retryable;
            this.message = message;
        }
    }
}
