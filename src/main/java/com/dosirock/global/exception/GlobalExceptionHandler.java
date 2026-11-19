package com.dosirock.global.exception;

import com.dosirock.global.response.CommonResponse;
import com.dosirock.global.security.SecurityExceptionHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.util.StringUtils;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// API 요청 처리 중 발생한 예외를 종류별로 처리하고, HTTP 상태 코드와 공통 오류 응답을 클라이언트에 반환
@RestControllerAdvice
public class GlobalExceptionHandler {

    // Logger(SLF4J 제공): 로그 남기는 도구 - 로그 레벨(error/warn/info) 구분, 시간 및 클래스명 자동 기록 등을 지원
    // getLogger(GlobalExceptionHandler.class): 어느 클래스의 로그인지 표시하기 위해 해당 클래스 이름으로 Logger 조회
    private static final Logger log = LoggerFactory
            .getLogger(GlobalExceptionHandler.class);

    // === 1. 예외 처리 메서드: 예외 종류에 따라 HTTP 오류 응답 생성 ===

    // BusinessException: 서비스에서 예상한 오류 상황 처리
    // 미리 설정해둔 예외에서 errorCode, message, details를 가져와 오류 응답 생성
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<CommonResponse<Void>> handleBusiness(BusinessException e) {
        // 발생한 예외의 ErrorCode 조회
        ErrorCode errorCode = e.getErrorCode();

        // 오류 코드, 안내 문구, 추가 정보로 ErrorResponse 생성
        ErrorResponse error = ErrorResponse.of(
                errorCode,
                e.getMessage(),
                e.getDetails()
        );

        // 제출한 Access 토큰의 세션 오류와 로그인 및 재발급 실패의 인증 헤더 구분
        HttpHeaders headers = new HttpHeaders();
        if (errorCode.getStatus() == HttpStatus.UNAUTHORIZED) {
            String challenge = errorCode == ErrorCode.AUTH_ACCESS_TOKEN_INVALID
                    ? SecurityExceptionHandler.INVALID_TOKEN_CHALLENGE
                    : SecurityExceptionHandler.BEARER_CHALLENGE;
            headers.set(HttpHeaders.WWW_AUTHENTICATE, challenge);
        }

        // 매개변수 3개의 toResponse() 호출
        return toResponse(
                errorCode,
                headers,
                error
        );
    }

    // MethodArgumentNotValidException: 요청 DTO의 필드 검증 실패 처리
    // @Valid로 검사한 DTO의 필드가 @NotBlank, @NotNull 등의 검증 조건을 위반한 경우 HTTP 400 반환
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<CommonResponse<Void>> handleValidation(MethodArgumentNotValidException e) {
        // 필드명과 오류 메시지를 저장할 Map 생성
        Map<String, String> details = new LinkedHashMap<>();

        // 검증에 실패한 필드 목록을 가져와 details에 저장
        addFieldErrors(details, e.getBindingResult().getFieldErrors());

        // 필드별 오류 정보를 담은 HTTP 400 응답 생성
        return validationResponse(details);
    }

    // HandlerMethodValidationException: Controller 메서드의 입력값 또는 반환값 검증 실패 처리
    // @Min, @NotNull 등 매개변수나 반환값에 선언된 검증 조건을 위반한 경우
    // 입력값 검증 실패는 400, 반환값 검증 실패는 서버 오류로 판단하여 500 반환
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<CommonResponse<Void>> handleMethodValidation(HandlerMethodValidationException e) {

        // 반환값 검증 실패: 서버가 검증 조건에 맞지 않는 값을 반환했으므로 HTTP 500 처리
        if (e.isForReturnValue()) {
            return handleUnexpected(e);
        }

        // 입력값 검증 실패: 매개변수별 오류 정보를 수집하여 HTTP 400 응답 생성
        Map<String, String> details = new LinkedHashMap<>();

        // 검증에 실패한 매개변수들의 결과를 하나씩 확인
        for (ParameterValidationResult result : e.getParameterValidationResults()) {

            // DTO와 같은 객체의 검증 오류인 경우
            if (result instanceof ParameterErrors errors) {
                // 필드별 오류 메시지를 details에 저장
                addFieldErrors(details, errors.getFieldErrors());
            } else {
                // @RequestParam, @PathVariable 등 일반 매개변수의 검증 오류인 경우

                // 현재 매개변수의 첫 번째 오류 메시지를 details에 저장
                result.getResolvableErrors().stream().findFirst().ifPresent(error ->
                        // putIfAbsent(): 동일한 이름으로 저장된 오류가 있으면 기존 메시지 유지
                        details.putIfAbsent(
                                // requestParameterName(): 요청에 사용된 매개변수 이름 조회
                                requestParameterName(result.getMethodParameter()),
                                // validationMessage(): 해당 검증 오류의 안내 메시지 조회
                                validationMessage(error)
                        )
                );
            }
        }

        // 수집한 오류 정보를 담은 HTTP 400 응답 생성
        return validationResponse(details);
    }

    // 요청 형식 오류: 잘못된 JSON, 타입 불일치, 필수 파라미터와 헤더 누락 처리
    // 아래 네 종류의 예외를 REQUEST_INVALID_FORMAT으로 통일하여 HTTP 400 반환
    @ExceptionHandler({
            HttpMessageNotReadableException.class,         // 잘못된 JSON 또는 요청 본문 읽기, 변환 실패
            MethodArgumentTypeMismatchException.class,     // 정수가 필요한 곳에 문자열을 전달하는 등 타입 불일치
            MissingServletRequestParameterException.class, // 필수 @RequestParam 누락
            MissingRequestHeaderException.class            // 필수 @RequestHeader 누락
    })
    public ResponseEntity<CommonResponse<Void>> handleRequestFormat() {
        // 매개변수 1개의 toResponse() 호출
        return toResponse(ErrorCode.REQUEST_INVALID_FORMAT);
    }

    // 존재하지 않는 요청 주소 처리
    // 요청에 해당하는 Controller 또는 정적 리소스를 찾을 수 없는 경우 HTTP 404 반환
    @ExceptionHandler({NoHandlerFoundException.class, NoResourceFoundException.class})
    public ResponseEntity<CommonResponse<Void>> handleNotFound() {
        // 매개변수 1개의 toResponse() 호출
        return toResponse(ErrorCode.ENDPOINT_NOT_FOUND);
    }

    // 지원하지 않는 HTTP 메서드 처리
    // POST만 허용하는 API에 GET 요청을 보내는 등 허용되지 않은 메서드를 사용한 경우 HTTP 405 반환
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<CommonResponse<Void>> handleMethodNotAllowed(HttpRequestMethodNotSupportedException e) {
        ErrorCode errorCode = ErrorCode.REQUEST_METHOD_NOT_ALLOWED;
        // e.getHeaders(): 허용되는 HTTP 메서드를 알려주는 Allow 헤더 등의 정보 조회
        return toResponse(errorCode, e.getHeaders(), ErrorResponse.of(errorCode)); // 매개변수 3개의 toResponse() 호출
    }

    // 지원하지 않는 요청 데이터 형식 처리
    // JSON만 받는 API에 text/plain을 전달하는 등 Content-Type이 지원되지 않는 경우 HTTP 415 반환
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<CommonResponse<Void>> handleUnsupportedMediaType(HttpMediaTypeNotSupportedException e) {
        ErrorCode errorCode = ErrorCode.REQUEST_MEDIA_TYPE_NOT_SUPPORTED;

        // 매개변수 3개의 toResponse() 호출
        return toResponse(
                errorCode,
                e.getHeaders(), // 서버가 지원하는 요청 데이터 형식을 알려주는 Accept 헤더 등의 정보 조회
                ErrorResponse.of(errorCode)
        );
    }

    // 제공할 수 없는 응답 데이터 형식 처리
    // 클라이언트가 XML 응답을 요청했지만 서버가 JSON만 제공할 수 있는 경우 등 HTTP 406 반환
    // 요청한 형식으로 오류 본문을 제공할 수 없으므로 HTTP 상태와 헤더만 반환
    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    public ResponseEntity<Void> handleNotAcceptable(HttpMediaTypeNotAcceptableException e) {
        return ResponseEntity
                .status(e.getStatusCode()) // HTTP 상태 설정 (406)
                .headers(e.getHeaders()) // 응답에 필요한 HTTP 헤더 설정
                .build(); // 본문 없이 최종 HTTP 응답 생성
    }

    // 예상하지 못한 예외 처리
    // 위의 구체적인 예외 처리 메서드에 해당하지 않는 예외를 처리하는 공통 안전망
    // BusinessException과 달리, 예상하지 못한 예외의 message에는 내부 구현 정보가 포함될 수 있음
    // 따라서 실제 예외는 서버 로그에 기록하고, 클라이언트에는 고정된 안전한 안내 문구만 반환
    @ExceptionHandler(Exception.class)
    public ResponseEntity<CommonResponse<Void>> handleUnexpected(Exception e) {
        // 오류 메시지와 스택 트레이스를 서버 로그에 기록
        log.error("예상하지 못한 예외 발생", e);

        // 매개변수 1개의 toResponse() 호출하여 HTTP 500 응답 생성
        return toResponse(ErrorCode.INTERNAL_SERVER_ERROR);
    }


    // === 2. 입력값 검증 보조 메서드: 필드별 오류 정보 수집 및 응답 생성 ===

    // 요청에 사용된 매개변수 이름 조회
    // @RequestParam 또는 @PathVariable에 지정된 이름을 우선 사용하고, 없으면 Java 매개변수명 사용
    private String requestParameterName(MethodParameter parameter) {

        // @RequestParam이 선언되어 있는지 확인
        RequestParam requestParam = parameter.getParameterAnnotation(RequestParam.class);
        if (requestParam != null) {
            // name이 비어 있지 않으면 name 사용, 그렇지 않으면 value 사용
            String name = StringUtils.hasText(requestParam.name()) ? requestParam.name() : requestParam.value();
            if (StringUtils.hasText(name)) {
                return name;
            }
        }

        // @PathVariable이 선언되어 있는지 확인
        PathVariable pathVariable = parameter.getParameterAnnotation(PathVariable.class);
        if (pathVariable != null) {
            // name이 비어 있지 않으면 name 사용, 그렇지 않으면 value 사용
            String name = StringUtils.hasText(pathVariable.name()) ? pathVariable.name() : pathVariable.value();
            if (StringUtils.hasText(name)) {
                return name;
            }
        }

        // 별도로 지정된 이름이 없으면 Java 매개변수명 반환
        return parameter.getParameter().getName();
    }

    // 필드별 검증 오류를 details에 저장
    // FieldError에서 필드명과 안내 메시지를 가져와 Map에 저장
    // 동일한 필드에 여러 오류가 있으면 먼저 저장된 메시지 유지
    private void addFieldErrors(Map<String, String> details, List<FieldError> errors) {
        for (FieldError error : errors) {
            // putIfAbsent(): 동일한 필드명이 없을 때만 메시지 저장
            details.putIfAbsent(
                    error.getField(), // getField(): 검증에 실패한 필드명 조회
                    validationMessage(error)) // validationMessage(): 해당 필드의 오류 메시지 조회
            ;
        }
    }

    // 검증 오류의 안내 메시지 조회
    // 검증 결과의 안내 문구 사용, 결과 메시지가 null이면 VALIDATION_ERROR의 기본 안내 문구 사용
    private String validationMessage(MessageSourceResolvable error) {
        // 검증 오류의 기본 메시지 조회
        String message = error.getDefaultMessage();

        // message가 null이면 기본 안내 문구로 대체
        return message != null ? message : ErrorCode.VALIDATION_ERROR.getMessage();
    }

    // 입력값 검증 실패에 대한 HTTP 400 응답 생성
    // 필드별 오류 정보(details)를 ErrorResponse에 담고, 매개변수 3개의 toResponse() 호출
    private ResponseEntity<CommonResponse<Void>> validationResponse(Map<String, String> details) {
        ErrorCode errorCode = ErrorCode.VALIDATION_ERROR;
        ErrorResponse error = ErrorResponse.of(
                errorCode,
                errorCode.getMessage(), // VALIDATION_ERROR의 기본 안내 문구 사용
                details.isEmpty() ? null : details // details가 비어 있으면 null, 아니면 필드별 오류 정보 사용
        );
        return toResponse(errorCode, HttpHeaders.EMPTY, error); // 매개변수 3개의 toResponse() 호출
    }

    // === 3. HTTP 오류 응답 생성 보조 메서드 ===

    // (1) ErrorCode만 전달받는 메서드
    // ErrorCode의 기본 안내 문구로 오류 정보를 생성하고, 두 번째 toResponse() 호출
    private ResponseEntity<CommonResponse<Void>> toResponse(ErrorCode errorCode) {
        return toResponse(errorCode, HttpHeaders.EMPTY, ErrorResponse.of(errorCode));
    }

    // (2) ErrorCode, 헤더, 오류 정보를 모두 전달받는 메서드
    // HTTP 상태, 헤더, 공통 실패 응답 본문을 결합하여 최종 HTTP 응답 생성
    // 호출 경로 2가지: 첫 번째 toResponse()를 거치거나 다른 예외 처리 메서드에서 직접 호출
    private ResponseEntity<CommonResponse<Void>> toResponse(ErrorCode errorCode, HttpHeaders headers, ErrorResponse error) {
        return ResponseEntity
                .status(errorCode.getStatus()) // HTTP 상태 설정
                .headers(headers) // HTTP 헤더 설정
                .body(CommonResponse.failure(error)); // 공통 실패 응답 생성 및 본문 설정
    }
}
