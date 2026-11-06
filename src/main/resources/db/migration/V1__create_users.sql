-- 사용자 계정과 이메일 인증 상태 저장 테이블
CREATE TABLE users (
    id BIGSERIAL,

    -- 로그인과 이메일 인증에 사용하는 소문자 이메일
    email VARCHAR(255) NOT NULL,

    -- BCrypt 비밀번호 해시
    password_hash VARCHAR(255) NOT NULL,

    -- 서비스에서 표시하는 사용자 이름
    nickname VARCHAR(10) NOT NULL,

    -- 회원가입에 사용한 이메일의 인증 완료 시각
    email_verified_at TIMESTAMPTZ NOT NULL,

    -- 계정 생성 및 마지막 수정 시각
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT pk_users PRIMARY KEY (id),

    -- 사용자 이메일 중복 방지
    CONSTRAINT uq_users_email UNIQUE (email),

    -- 애플리케이션 정규화 누락 시 대소문자 중복 계정 저장 방지
    CONSTRAINT chk_users_email_normalized CHECK (email = LOWER(BTRIM(email)))
);

COMMENT ON TABLE users IS '서비스 사용자 계정';
COMMENT ON COLUMN users.id IS '사용자 식별자';
COMMENT ON COLUMN users.email IS '로그인 및 이메일 인증용 이메일';
COMMENT ON COLUMN users.password_hash IS 'BCrypt 비밀번호 해시';
COMMENT ON COLUMN users.nickname IS '서비스 표시용 사용자 이름';
COMMENT ON COLUMN users.email_verified_at IS '이메일 인증 완료 시각';
COMMENT ON COLUMN users.created_at IS '계정 생성 시각';
COMMENT ON COLUMN users.updated_at IS '계정 마지막 수정 시각';
