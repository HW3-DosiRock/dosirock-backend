-- 외식 한 끼 기준 금액 추가, 기존 계정과 신규 계정에 기본 12,000원 적용
ALTER TABLE users
    ADD COLUMN dining_out_cost INTEGER NOT NULL DEFAULT 12000,

    -- 외식 기준 금액의 1,000~100,000원 범위 보장
    ADD CONSTRAINT chk_users_dining_out_cost_range CHECK (dining_out_cost BETWEEN 1000 AND 100000);

COMMENT ON COLUMN users.dining_out_cost IS '외식 한 끼 기준 금액 (원), 기본 12000원';
