-- 회원가입 필수 확인 및 약관 동의 이력 저장 테이블
CREATE TABLE terms_agreements (
    id BIGSERIAL,

    -- 동의 이력이 연결되는 사용자 계정
    user_id BIGINT NOT NULL,

    -- 가입자의 만 14세 이상 확인 여부
    age_confirmed BOOLEAN NOT NULL,

    -- 동의한 서비스 이용약관 버전
    service_terms_version VARCHAR(32) NOT NULL,

    -- 동의한 개인정보 수집 및 이용 동의 문서 버전
    privacy_consent_version VARCHAR(32) NOT NULL,

    -- 필수 항목의 확인과 동의를 서버에서 기록한 시각
    agreed_at TIMESTAMPTZ NOT NULL,

    CONSTRAINT pk_terms_agreements PRIMARY KEY (id),

    -- 사용자 계정당 약관 동의 이력 1건으로 제한
    CONSTRAINT uq_terms_agreements_user UNIQUE (user_id),

    -- 사용자 계정 연결 및 계정 삭제 시 동의 이력 연쇄 삭제
    CONSTRAINT fk_terms_agreements_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,

    -- 만 14세 이상 확인을 완료한 경우만 저장
    CONSTRAINT chk_terms_agreements_age_confirmed CHECK (age_confirmed)
);

COMMENT ON TABLE terms_agreements IS '회원가입 필수 확인 및 약관 동의 이력';
COMMENT ON COLUMN terms_agreements.id IS '약관 동의 이력 식별자';
COMMENT ON COLUMN terms_agreements.user_id IS '동의한 사용자 계정의 식별자';
COMMENT ON COLUMN terms_agreements.age_confirmed IS '가입자의 만 14세 이상 확인 여부';
COMMENT ON COLUMN terms_agreements.service_terms_version IS '동의한 서비스 이용약관 버전';
COMMENT ON COLUMN terms_agreements.privacy_consent_version IS '동의한 개인정보 수집 및 이용 동의 문서 버전';
COMMENT ON COLUMN terms_agreements.agreed_at IS '필수 가입 항목 동의 기록 시각';
