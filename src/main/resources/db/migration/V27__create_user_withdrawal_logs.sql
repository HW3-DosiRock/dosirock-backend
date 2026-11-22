-- 개인을 식별할 수 없는 회원 탈퇴 통계 저장 테이블
-- 사용자 FK와 이메일, 탈퇴 시각을 두지 않아 탈퇴한 계정과 연결하지 않음
CREATE TABLE user_withdrawal_logs (
    -- 탈퇴 통계의 식별자
    id BIGSERIAL,

    -- 회원 탈퇴 날짜 (한국 기준)
    withdrawn_on DATE NOT NULL,

    -- 탈퇴 시점까지의 전체 조리 완료 횟수
    cooking_completed_count INTEGER NOT NULL,

    CONSTRAINT pk_user_withdrawal_logs PRIMARY KEY (id),

    -- 조리 완료 횟수의 음수 저장 방지
    CONSTRAINT chk_user_withdrawal_logs_count CHECK (cooking_completed_count >= 0)
);

COMMENT ON TABLE user_withdrawal_logs IS '개인을 식별할 수 없는 회원 탈퇴 통계';
COMMENT ON COLUMN user_withdrawal_logs.id IS '탈퇴 통계의 식별자';
COMMENT ON COLUMN user_withdrawal_logs.withdrawn_on IS '회원 탈퇴 날짜 (한국 기준)';
COMMENT ON COLUMN user_withdrawal_logs.cooking_completed_count IS '탈퇴 시점까지의 전체 조리 완료 횟수';
