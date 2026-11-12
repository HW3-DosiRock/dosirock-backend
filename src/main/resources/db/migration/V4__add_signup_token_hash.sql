-- 회원가입용 코드 확인에 성공한 인증 이력에 발급 토큰의 해시 저장
ALTER TABLE email_verifications
    -- 인증 코드 해시(code_hash)와 별개인 회원가입 토큰의 HMAC-SHA256 해시, 발급 전 NULL
    -- 회원가입 토큰 원문 미저장
    ADD COLUMN signup_token_hash VARCHAR(255);

COMMENT ON COLUMN email_verifications.signup_token_hash IS '가입 토큰 해시값 (미발급 시 NULL)';
