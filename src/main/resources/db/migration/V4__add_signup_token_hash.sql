-- 회원가입용 코드 확인에 성공한 인증 이력에 발급 토큰의 해시 저장
ALTER TABLE email_verifications
    ADD COLUMN signup_token_hash VARCHAR(255);

COMMENT ON COLUMN email_verifications.signup_token_hash IS '가입 토큰 해시값 (미발급 시 NULL)';
