-- 사용자와 한국 날짜 및 집계 구분별 주간 제안 이용 횟수 저장 테이블
CREATE TABLE meal_plan_usage_counts (
    -- 이용 횟수 기록의 식별자
    id BIGSERIAL,

    -- 횟수를 사용한 사용자 계정
    user_id BIGINT NOT NULL,

    -- 이용 횟수의 집계 날짜 (한국 기준)
    usage_date DATE NOT NULL,

    -- 집계 구분 단위 (전체와 주간 전체 다시 제안, 요일별 다시 제안을 구분)
    scope VARCHAR(32) NOT NULL,

    -- 최종 성공한 요청만 집계한 이용 횟수
    success_count INTEGER NOT NULL,

    CONSTRAINT pk_meal_plan_usage_counts PRIMARY KEY (id),

    -- 사용자와 날짜 및 집계 구분당 기록 한 건으로 제한
    -- UNIQUE 인덱스가 같은 조건의 조회도 지원하므로 별도 인덱스를 두지 않음
    CONSTRAINT uq_meal_plan_usage_counts_user_date_scope UNIQUE (user_id, usage_date, scope),

    -- 사용자 삭제 시 이용 이력도 함께 삭제
    CONSTRAINT fk_meal_plan_usage_counts_user FOREIGN KEY (user_id)
        REFERENCES users (id) ON DELETE CASCADE,

    -- 전체 제안과 주간 전체 및 요일별 다시 제안의 집계 구분으로 제한
    CONSTRAINT chk_meal_plan_usage_counts_scope CHECK (
        scope IN (
            'TOTAL',
            'WEEKLY_RESUGGESTION',
            'DAY_RESUGGESTION_MONDAY',
            'DAY_RESUGGESTION_TUESDAY',
            'DAY_RESUGGESTION_WEDNESDAY',
            'DAY_RESUGGESTION_THURSDAY',
            'DAY_RESUGGESTION_FRIDAY'
        )
    ),

    -- 이용 횟수의 음수 저장 방지
    CONSTRAINT chk_meal_plan_usage_counts_count CHECK (success_count >= 0)
);

COMMENT ON TABLE meal_plan_usage_counts IS '사용자와 한국 날짜 및 집계 구분별 주간 제안 이용 횟수';
COMMENT ON COLUMN meal_plan_usage_counts.id IS '이용 횟수 기록의 식별자';
COMMENT ON COLUMN meal_plan_usage_counts.user_id IS '횟수를 사용한 사용자 계정';
COMMENT ON COLUMN meal_plan_usage_counts.usage_date IS '이용 횟수의 집계 날짜 (한국 기준)';
COMMENT ON COLUMN meal_plan_usage_counts.scope IS '집계 구분 단위 (전체와 주간 전체 다시 제안, 요일별 다시 제안을 구분)';
COMMENT ON COLUMN meal_plan_usage_counts.success_count IS '최종 성공한 요청만 집계한 이용 횟수';
