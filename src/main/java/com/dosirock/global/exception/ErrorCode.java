package com.dosirock.global.exception;

import org.springframework.http.HttpStatus;

// 공통 API 오류별 HTTP 상태와 기본 안내 문구를 정의한 Enum
public enum ErrorCode {

    // 요청 값의 검증 조건 위반
    VALIDATION_ERROR(HttpStatus.BAD_REQUEST, "요청 값이 올바르지 않습니다."),

    // 잘못된 JSON 또는 요청 값의 형식 변환 실패
    REQUEST_INVALID_FORMAT(HttpStatus.BAD_REQUEST, "요청 형식이 올바르지 않습니다."),

    // 요청 경로와 일치하는 API 또는 리소스 없음
    ENDPOINT_NOT_FOUND(HttpStatus.NOT_FOUND, "요청한 주소를 찾을 수 없습니다."),

    // 서비스 공통 재료 카탈로그에 없는 재료 ID
    INGREDIENT_NOT_FOUND(HttpStatus.NOT_FOUND, "재료를 찾을 수 없습니다."),

    // 요청 경로에서 허용하지 않는 HTTP 메서드
    REQUEST_METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "지원하지 않는 요청 메서드입니다."),

    // 서버에서 지원하지 않는 요청 본문의 미디어 타입
    REQUEST_MEDIA_TYPE_NOT_SUPPORTED(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "지원하지 않는 요청 미디어 타입입니다."),

    // 미가입 이메일과 비밀번호 불일치를 구분하지 않는 로그인 실패
    AUTH_LOGIN_FAILED(HttpStatus.UNAUTHORIZED, "이메일 또는 비밀번호가 올바르지 않습니다."),

    // Access 토큰 누락, 검증 실패 또는 종료된 로그인 세션
    AUTH_ACCESS_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "인증이 필요합니다. 다시 로그인해 주세요."),

    // 만료, 교체 또는 삭제되어 사용할 수 없는 Refresh 토큰
    AUTH_REFRESH_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "로그인이 만료되었습니다. 다시 로그인해 주세요."),

    // 인증된 사용자의 접근 권한 부족
    AUTH_ACCESS_DENIED(HttpStatus.FORBIDDEN, "접근 권한이 없습니다."),

    // 가입된 이메일로 인증 코드 발송 또는 회원가입 요청
    AUTH_EMAIL_ALREADY_REGISTERED(HttpStatus.CONFLICT, "이미 가입된 이메일입니다."),

    // 최신 인증 이력에서 사용할 수 없는 회원가입 토큰
    AUTH_SIGNUP_TOKEN_INVALID(HttpStatus.CONFLICT, "이메일 인증을 다시 진행해 주세요."),

    // 서버에서 적용 중인 문서와 일치하지 않는 약관 동의 버전
    AUTH_AGREEMENT_VERSION_MISMATCH(HttpStatus.CONFLICT, "최신 약관을 확인하고 다시 동의해 주세요."),

    // 이메일 인증 코드 발송 내역 없음
    AUTH_VERIFICATION_NOT_FOUND(HttpStatus.CONFLICT, "인증 코드를 먼저 요청해 주세요."),

    // 코드 확인이 완료되지 않은 인증 이력으로 비밀번호 변경 요청
    AUTH_VERIFICATION_NOT_CONFIRMED(HttpStatus.CONFLICT, "이메일 인증을 먼저 완료해 주세요."),

    // 로그인한 사용자가 제출한 현재 비밀번호 불일치
    AUTH_CURRENT_PASSWORD_MISMATCH(HttpStatus.BAD_REQUEST, "현재 비밀번호가 일치하지 않습니다."),

    // 현재 비밀번호와 같은 비밀번호로 변경 요청
    AUTH_PASSWORD_SAME_AS_CURRENT(HttpStatus.BAD_REQUEST, "현재 비밀번호와 다른 비밀번호를 입력해 주세요."),

    // 확인이 끝난 인증 코드의 재사용
    AUTH_VERIFICATION_ALREADY_USED(HttpStatus.CONFLICT, "이미 사용된 인증 코드입니다."),

    // 발송 후 5분이 지난 인증 코드
    AUTH_VERIFICATION_EXPIRED(HttpStatus.CONFLICT, "인증 코드가 만료되었습니다. 새 코드를 요청해 주세요."),

    // 5회 불일치로 차단된 인증 코드
    AUTH_VERIFICATION_ATTEMPT_LIMIT_REACHED(HttpStatus.CONFLICT, "인증 시도 횟수를 초과했습니다. 새 코드를 요청해 주세요."),

    // 입력한 인증 코드 불일치
    AUTH_VERIFICATION_CODE_MISMATCH(HttpStatus.BAD_REQUEST, "인증 코드가 일치하지 않습니다."),

    // 발송 후 60초 이전의 재발송 요청
    AUTH_VERIFICATION_RESEND_TOO_SOON(HttpStatus.TOO_MANY_REQUESTS, "인증 코드는 잠시 후 다시 요청할 수 있습니다."),

    // 유효한 동일 요청 키에 처음 처리한 내용과 다른 요청 제출
    IDEMPOTENCY_KEY_CONFLICT(HttpStatus.CONFLICT, "같은 요청 키로 다른 내용을 처리할 수 없습니다. 새 요청 키를 사용해 주세요."),

    // 한국 날짜 기준 하루 전체 제안 이용 횟수 소진
    MEALPLAN_DAILY_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "오늘의 총 제안 횟수를 모두 사용했습니다. 내일 다시 이용해 주세요."),

    // 주간 계획 또는 해당 요일 계획의 다시 제안 횟수 소진
    MEALPLAN_RESUGGESTION_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "오늘은 주간 계획을 더 바꿀 수 없습니다. 내일 다시 이용해 주세요."),

    // 소유한 계획 식별자의 조회 결과 부재
    MEALPLAN_NOT_FOUND(HttpStatus.NOT_FOUND, "주간 계획을 찾을 수 없습니다."),

    // 대상 주의 계획이 이미 저장된 상태
    MEALPLAN_ALREADY_EXISTS(HttpStatus.CONFLICT, "이미 생성된 주간 계획이 있습니다. 계획을 다시 조회해 주세요."),

    // 확정된 계획의 다시 제안 요청 거부
    MEALPLAN_ALREADY_CONFIRMED(HttpStatus.CONFLICT, "확정한 주간 계획은 변경할 수 없습니다."),

    // AI 처리 중 다른 요청이 먼저 계획을 변경한 경우
    MEALPLAN_CONCURRENTLY_MODIFIED(HttpStatus.CONFLICT, "주간 계획이 변경됐습니다. 계획을 다시 조회해 주세요."),

    // 동일 사용자의 진행 중 생성 요청
    MEALPLAN_GENERATION_IN_PROGRESS(HttpStatus.CONFLICT, "주간 계획을 생성하고 있습니다. 잠시 기다려 주세요."),

    // 최초 생성에 사용할 보유 재료 부재
    MEALPLAN_INVENTORY_EMPTY(HttpStatus.CONFLICT, "냉장고에 재료를 등록한 후 다시 시도해 주세요."),

    // AI 호출 전후의 대상 주 불일치
    MEALPLAN_WEEK_CHANGED(HttpStatus.CONFLICT, "계획 대상 주가 변경됐습니다. 다시 시도해 주세요."),

    // AI 호출의 제한시간 초과
    MEALPLAN_GENERATION_TIMEOUT(HttpStatus.GATEWAY_TIMEOUT, "생성 시간이 초과됐습니다. 다시 시도해 주세요."),

    // 외부 서비스 또는 요청 전송의 일시적 이용 불가
    MEALPLAN_GENERATION_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "일시적으로 제안을 생성할 수 없습니다. 잠시 후 다시 시도해 주세요."),

    // 형식 또는 서비스 검증을 충족하는 AI 결과 생성 실패
    MEALPLAN_GENERATION_FAILED(HttpStatus.BAD_GATEWAY, "제안을 완성하지 못했습니다. 다시 시도해 주세요."),

    // 소유 메뉴 부재 또는 생성 중 메뉴 삭제
    MEALPLAN_MENU_NOT_FOUND(HttpStatus.NOT_FOUND, "메뉴를 찾을 수 없습니다."),

    // 같은 메뉴의 상세 레시피 생성 진행 중
    RECIPE_GENERATION_IN_PROGRESS(HttpStatus.CONFLICT, "레시피를 생성하고 있습니다. 잠시 기다려 주세요."),

    // 유효한 상세 조리법 생성 실패 또는 작성 불가
    RECIPE_GENERATION_FAILED(HttpStatus.BAD_GATEWAY, "레시피를 완성하지 못했습니다. 다시 시도해 주세요."),

    // 상세 조리법 생성의 일시적 이용 불가
    RECIPE_GENERATION_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "일시적으로 레시피를 생성할 수 없습니다. 잠시 후 다시 시도해 주세요."),

    // 상세 조리법 생성의 전체 제한시간 초과
    RECIPE_GENERATION_TIMEOUT(HttpStatus.GATEWAY_TIMEOUT, "생성 시간이 초과됐습니다. 다시 시도해 주세요."),

    // 확정 전 계획의 조리 완료 요청 거부
    COOKING_PLAN_NOT_CONFIRMED(HttpStatus.CONFLICT, "주간 계획을 확정한 후 조리 완료해 주세요."),

    // 다른 요청 키로 이미 완료한 요일을 다시 완료하는 요청 거부
    COOKING_ALREADY_COMPLETED(HttpStatus.CONFLICT, "이미 조리 완료한 요일입니다."),

    // 반환값 검증 실패 또는 예상하지 못한 서버 오류
    INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류가 발생했습니다.");

    // 각 항목의 HTTP 상태 저장
    private final HttpStatus status;
    // 각 항목의 기본 안내 문구 저장
    private final String message;

    // 생성자: 오류별 HTTP 상태와 기본 안내 문구 초기화(저장)
    ErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    // getter: 오류 응답에 사용할 HTTP 상태 조회
    public HttpStatus getStatus() {
        return status;
    }

    // getter: 사용자에게 표시할 기본 안내 문구 조회
    public String getMessage() {
        return message;
    }
}
