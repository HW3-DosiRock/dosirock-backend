-- 사용자별 주간 도시락 계획 테이블 생성
CREATE TABLE meal_plans (
    -- 주간 계획 식별자
    id BIGSERIAL,

    -- 계획을 보유한 사용자
    user_id BIGINT NOT NULL,

    -- 계획 대상 주의 시작일 (월요일)
    week_start_date DATE NOT NULL,

    -- 계획의 저장 상태 (DRAFT, CONFIRMED)
    status VARCHAR(16) NOT NULL,

    -- 계획 생성 시각
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    -- 계획 마지막 수정 시각
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT pk_meal_plans PRIMARY KEY (id),

    -- 사용자와 대상 주 조합당 계획 한 건으로 제한
    -- UNIQUE 인덱스의 user_id 선행 구성으로 사용자별 조회 지원
    CONSTRAINT uq_meal_plans_user_week UNIQUE (user_id, week_start_date),

    -- 사용자 삭제 시 주간 계획도 함께 삭제
    CONSTRAINT fk_meal_plans_user FOREIGN KEY (user_id)
        REFERENCES users (id) ON DELETE CASCADE,

    -- 대상 주의 시작일을 월요일로 제한
    -- ISODOW는 월요일이 1, 날짜형 인자에서 IMMUTABLE이라 CHECK에 사용 가능
    CONSTRAINT chk_meal_plans_week_start_monday CHECK (
        EXTRACT(ISODOW FROM week_start_date) = 1
    ),

    -- 저장 상태를 초안과 확정 두 가지로 제한
    -- 조회 응답 전용 상태는 저장 대상에서 제외
    CONSTRAINT chk_meal_plans_status CHECK (status IN ('DRAFT', 'CONFIRMED'))
);

COMMENT ON TABLE meal_plans IS '사용자별 주간 도시락 계획';
COMMENT ON COLUMN meal_plans.id IS '주간 계획 식별자';
COMMENT ON COLUMN meal_plans.user_id IS '계획을 보유한 사용자';
COMMENT ON COLUMN meal_plans.week_start_date IS '계획 대상 주의 시작일 (월요일)';
COMMENT ON COLUMN meal_plans.status IS '계획의 저장 상태 (DRAFT, CONFIRMED)';
COMMENT ON COLUMN meal_plans.created_at IS '계획 생성 시각';
COMMENT ON COLUMN meal_plans.updated_at IS '계획 마지막 수정 시각';
