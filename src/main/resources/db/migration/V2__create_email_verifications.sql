-- 이메일 인증 코드 발송 및 확인 이력 저장 테이블
-- 재발송 시 기존 행을 보존하고 최신 요청을 별도 행으로 추가
CREATE TABLE email_verifications (
    id BIGSERIAL,

    -- 인증 대상 이메일 (서비스에서 정규화한 소문자 이메일)
    email VARCHAR(255) NOT NULL,

    -- 인증 목적: SIGNUP(회원가입), PASSWORD_RESET(비밀번호 재설정)
    purpose VARCHAR(20) NOT NULL,

    -- 인증 코드 원문 대신 저장하는 HMAC-SHA256 해시값
    code_hash VARCHAR(255) NOT NULL,

    -- 인증 코드 만료 시각
    expires_at TIMESTAMPTZ NOT NULL,

    -- 인증 코드 확인 완료 시각, 확인 전에는 NULL
    verified_at TIMESTAMPTZ,

    -- 인증 코드 입력 실패 횟수
    attempt_count INT NOT NULL DEFAULT 0,

    -- 발송 시각, 재발송 대기시간 판단 기준
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT pk_email_verifications PRIMARY KEY (id),

    -- 인증 목적 값 제한
    CONSTRAINT chk_email_verifications_purpose CHECK (purpose IN ('SIGNUP', 'PASSWORD_RESET')),

    -- 사용자 테이블과 동일한 이메일 정규화 형식 보장
    CONSTRAINT chk_email_verifications_email_normalized CHECK (email = LOWER(BTRIM(email)))
);

COMMENT ON TABLE email_verifications IS '이메일 인증 코드 발송 및 확인 이력';
COMMENT ON COLUMN email_verifications.id IS '인증 요청 식별자';
COMMENT ON COLUMN email_verifications.email IS '인증 대상 이메일';
COMMENT ON COLUMN email_verifications.purpose IS '인증 목적 (SIGNUP, PASSWORD_RESET)';
COMMENT ON COLUMN email_verifications.code_hash IS '인증 코드 해시값 (원문 미저장)';
COMMENT ON COLUMN email_verifications.expires_at IS '인증 코드 만료 시각';
COMMENT ON COLUMN email_verifications.verified_at IS '인증 코드 확인 완료 시각, 확인 전에는 NULL';
COMMENT ON COLUMN email_verifications.attempt_count IS '인증 코드 입력 실패 횟수';
COMMENT ON COLUMN email_verifications.created_at IS '발송 시각, 재발송 대기시간 판단 기준';

-- 이메일과 인증 목적별 최신 기록 조회용 인덱스
CREATE INDEX idx_email_verifications_email_purpose_created_at
    ON email_verifications (email, purpose, created_at DESC, id DESC);
