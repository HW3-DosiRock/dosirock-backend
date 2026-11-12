-- 사용자별 현재 Refresh 토큰과 로그인 세션 저장 테이블
CREATE TABLE refresh_tokens (
    -- Refresh 토큰 저장 행의 식별자
    id BIGSERIAL,

    -- 현재 로그인 세션이 연결되는 사용자 계정
    user_id BIGINT NOT NULL,

    -- Refresh 토큰 원문 대신 저장하는 SHA-256 해시값 (64자리 16진수)
    token_hash VARCHAR(64) NOT NULL,

    -- 새 로그인 시 교체하고 토큰 재발급 시 유지하는 세션 식별자
    session_id UUID NOT NULL,

    -- Refresh 토큰과 현재 로그인 세션의 만료 시각
    expires_at TIMESTAMPTZ NOT NULL,

    CONSTRAINT pk_refresh_tokens PRIMARY KEY (id),

    -- 사용자 계정당 현재 로그인 세션 1개로 제한
    CONSTRAINT uq_refresh_tokens_user UNIQUE (user_id),

    -- Refresh 토큰 해시 중복 방지 및 해시 조회용 고유 인덱스 생성
    CONSTRAINT uq_refresh_tokens_token_hash UNIQUE (token_hash),

    -- 사용자 계정 연결 및 계정 삭제 시 토큰과 세션 정보 연쇄 삭제
    CONSTRAINT fk_refresh_tokens_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
);

COMMENT ON TABLE refresh_tokens IS '사용자별 현재 Refresh 토큰과 로그인 세션';
COMMENT ON COLUMN refresh_tokens.id IS 'Refresh 토큰 저장 행의 식별자';
COMMENT ON COLUMN refresh_tokens.user_id IS '로그인한 사용자 계정의 식별자';
COMMENT ON COLUMN refresh_tokens.token_hash IS 'Refresh 토큰의 SHA-256 해시값 (원문 미저장)';
COMMENT ON COLUMN refresh_tokens.session_id IS '현재 로그인 세션의 식별자, 토큰 재발급 시 유지';
COMMENT ON COLUMN refresh_tokens.expires_at IS 'Refresh 토큰과 로그인 세션의 만료 시각';
