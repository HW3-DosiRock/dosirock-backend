-- 사용자와 작업별 요청 키 및 성공 응답 저장 테이블
CREATE TABLE idempotency_keys (
    -- 요청 처리 기록의 식별자
    id BIGSERIAL,

    -- 요청을 처리한 사용자 계정
    user_id BIGINT NOT NULL,

    -- 같은 요청 키를 구분할 작업 종류
    operation VARCHAR(32) NOT NULL,

    -- 클라이언트가 재요청 시 유지하는 요청 식별자
    idempotency_key UUID NOT NULL,

    -- 정규화한 요청 내용의 SHA-256 해시값 (64자리 16진수)
    request_hash VARCHAR(64) NOT NULL,

    -- 동일 요청에 그대로 반환할 성공 응답 JSON 본문
    response_body TEXT NOT NULL,

    -- 성공 기록 저장 시각부터 7일 뒤의 만료 시각
    expires_at TIMESTAMPTZ NOT NULL,

    CONSTRAINT pk_idempotency_keys PRIMARY KEY (id),

    -- 사용자와 작업별 동일 요청 키의 중복 기록 방지
    CONSTRAINT uq_idempotency_keys_user_operation_key UNIQUE (user_id, operation, idempotency_key),

    -- 사용자 계정 연결 및 계정 삭제 시 요청 처리 기록 연쇄 삭제
    CONSTRAINT fk_idempotency_keys_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
);

COMMENT ON TABLE idempotency_keys IS '사용자와 작업별 요청 키 및 성공 응답';
COMMENT ON COLUMN idempotency_keys.id IS '요청 처리 기록의 식별자';
COMMENT ON COLUMN idempotency_keys.user_id IS '요청을 처리한 사용자 계정의 식별자';
COMMENT ON COLUMN idempotency_keys.operation IS '요청 키의 적용 범위를 구분하는 작업 종류';
COMMENT ON COLUMN idempotency_keys.idempotency_key IS '재요청 시 유지하는 UUID 요청 식별자';
COMMENT ON COLUMN idempotency_keys.request_hash IS '정규화한 요청 내용의 SHA-256 해시값';
COMMENT ON COLUMN idempotency_keys.response_body IS '동일 요청에 재생할 성공 응답 JSON 본문';
COMMENT ON COLUMN idempotency_keys.expires_at IS '성공 기록의 7일 보관 만료 시각';
