-- 완료 당시 하루 구성과 금액을 보관하는 조리 기록
CREATE TABLE cooking_records (
    -- 조리 기록 식별자
    id BIGSERIAL,
    -- 조리를 완료한 사용자
    user_id BIGINT NOT NULL,
    -- 완료한 계획의 요일 구성
    meal_plan_day_id BIGINT NOT NULL,
    -- 실제 완료일과 구분하는 계획 날짜
    plan_date DATE NOT NULL,
    -- 실제 조리 완료 시각
    completed_at TIMESTAMPTZ NOT NULL,
    -- 완료한 도시락 인분 (1인분)
    servings INTEGER NOT NULL,
    -- 하루 전체 필요량으로 계산한 원 단위 예상 재료비
    estimated_cost NUMERIC NOT NULL,
    -- 완료 당시 재료비 산정 상태 (COMPLETE, PARTIAL, UNAVAILABLE)
    estimation_status VARCHAR(16) NOT NULL,
    -- 완료 당시 외식 기준 금액
    dining_out_cost INTEGER NOT NULL,
    -- 외식 기준 금액에서 재료비를 뺀 예상 절약액, 미산정이면 null
    estimated_savings NUMERIC,

    CONSTRAINT pk_cooking_records PRIMARY KEY (id),
    -- 계획의 요일당 조리 기록 한 건으로 제한
    CONSTRAINT uq_cooking_records_day UNIQUE (meal_plan_day_id),
    -- 사용자 삭제 시 조리 기록도 함께 삭제
    CONSTRAINT fk_cooking_records_user FOREIGN KEY (user_id)
        REFERENCES users (id) ON DELETE CASCADE,
    -- 계획 요일 삭제 시 조리 기록도 함께 삭제 (지난 계획은 보관하므로 사용자 삭제 외에는 요일이 삭제되지 않음)
    CONSTRAINT fk_cooking_records_day FOREIGN KEY (meal_plan_day_id)
        REFERENCES meal_plan_days (id) ON DELETE CASCADE,
    -- 계획 날짜를 월~금으로 제한 (ISODOW는 월요일이 1, 날짜형 인자에서 IMMUTABLE이라 CHECK에 사용 가능)
    CONSTRAINT chk_cooking_records_plan_date CHECK (EXTRACT(ISODOW FROM plan_date) BETWEEN 1 AND 5),
    -- 인분을 1인분으로 제한
    CONSTRAINT chk_cooking_records_servings CHECK (servings = 1),
    -- 재료비를 0 이상 원 단위 정수로 제한 (Infinity 상한 비교로 양의 무한대와 그보다 크게 취급되는 NaN도 거부)
    CONSTRAINT chk_cooking_records_cost CHECK (
        estimated_cost >= 0 AND estimated_cost < 'Infinity'::NUMERIC
        AND estimated_cost = trunc(estimated_cost)
    ),
    -- 산정 상태를 전체 산정, 부분 산정, 미산정으로 제한
    CONSTRAINT chk_cooking_records_status CHECK (
        estimation_status IN ('COMPLETE', 'PARTIAL', 'UNAVAILABLE')
    ),
    -- 외식 기준 금액을 users와 같은 1,000~100,000원으로 제한
    CONSTRAINT chk_cooking_records_dining_out_cost CHECK (dining_out_cost BETWEEN 1000 AND 100000),
    -- 미산정은 재료비 0과 절약액 null, 나머지는 외식 기준 금액에서 재료비를 뺀 값으로 제한
    -- 절약액은 음수를 보존하되 무한대와 NaN은 거부
    CONSTRAINT chk_cooking_records_savings CHECK (
        (estimation_status = 'UNAVAILABLE' AND estimated_cost = 0 AND estimated_savings IS NULL)
        OR (estimation_status IN ('COMPLETE', 'PARTIAL') AND estimated_savings IS NOT NULL
            AND estimated_savings > '-Infinity'::NUMERIC AND estimated_savings < 'Infinity'::NUMERIC
            AND estimated_savings = dining_out_cost - estimated_cost)
    )
);

-- 사용자별 한국 기준 월간 집계의 완료 시각 범위 조회
CREATE INDEX idx_cooking_records_user_completed_at ON cooking_records (user_id, completed_at);

-- 조리 완료 당시 메뉴 이름과 표시 순번
CREATE TABLE cooking_record_menus (
    -- 메뉴가 속한 조리 기록
    cooking_record_id BIGINT NOT NULL,
    -- 0부터 시작하는 메뉴 표시 순번
    display_order INTEGER NOT NULL,
    -- 완료 당시 메뉴 이름
    name TEXT NOT NULL,
    -- 국 또는 찌개 여부
    soup BOOLEAN NOT NULL,
    CONSTRAINT pk_cooking_record_menus PRIMARY KEY (cooking_record_id, display_order),
    CONSTRAINT fk_cooking_record_menus_record FOREIGN KEY (cooking_record_id)
        REFERENCES cooking_records (id) ON DELETE CASCADE,
    CONSTRAINT chk_cooking_record_menus_order CHECK (display_order >= 0),
    CONSTRAINT chk_cooking_record_menus_name CHECK (name ~ '[^[:space:]]')
);

-- 국과 조리 요리, 상비 반찬의 재료별 합산 사용 내역
CREATE TABLE cooking_record_ingredients (
    -- 재료 사용 내역이 속한 조리 기록
    cooking_record_id BIGINT NOT NULL,
    -- 사용한 서비스 공통 재료
    ingredient_id BIGINT NOT NULL,
    -- 완료 당시 재료 이름
    name TEXT NOT NULL,
    -- 완료 당시 계산 단위 코드 (G, ML, PIECE)
    unit VARCHAR(16) NOT NULL,
    -- 완료 당시 재료 관리 방식 (QUANTITY, PRESENCE)
    management_type VARCHAR(16) NOT NULL,
    -- 하루 전체 재료 필요량
    required_quantity NUMERIC NOT NULL,
    -- 실제 재고 차감량, 기본 재료는 0
    deducted_quantity NUMERIC NOT NULL,
    -- 조리 완료 당시 부족량
    shortage_quantity NUMERIC NOT NULL,
    -- 완료 당시 재료 가격 누락 여부
    price_missing BOOLEAN NOT NULL,

    CONSTRAINT pk_cooking_record_ingredients PRIMARY KEY (cooking_record_id, ingredient_id),
    CONSTRAINT fk_cooking_record_ingredients_record FOREIGN KEY (cooking_record_id)
        REFERENCES cooking_records (id) ON DELETE CASCADE,
    CONSTRAINT fk_cooking_record_ingredients_ingredient FOREIGN KEY (ingredient_id)
        REFERENCES ingredients (id),
    CONSTRAINT chk_cooking_record_ingredients_name CHECK (name ~ '[^[:space:]]'),
    CONSTRAINT chk_cooking_record_ingredients_unit CHECK (unit IN ('G', 'ML', 'PIECE')),
    CONSTRAINT chk_cooking_record_ingredients_type CHECK (management_type IN ('QUANTITY', 'PRESENCE')),
    -- 필요량은 양수, 차감량과 부족량은 0 이상으로 제한
    -- 하루 합산값이라 99,999 상한 대신 Infinity 비교로 무한대와 NaN 거부
    CONSTRAINT chk_cooking_record_ingredients_quantities CHECK (
        required_quantity > 0 AND required_quantity < 'Infinity'::NUMERIC
        AND deducted_quantity >= 0 AND deducted_quantity < 'Infinity'::NUMERIC
        AND shortage_quantity >= 0 AND shortage_quantity < 'Infinity'::NUMERIC
    ),
    -- 수량 재료는 필요량을 차감량과 부족량으로 나눠 보관
    -- 기본 재료는 차감하지 않고 보유 여부에 따라 부족량 0 또는 필요량 전체
    CONSTRAINT chk_cooking_record_ingredients_allocation CHECK (
        (management_type = 'QUANTITY' AND required_quantity = deducted_quantity + shortage_quantity)
        OR (management_type = 'PRESENCE' AND deducted_quantity = 0
            AND (shortage_quantity = 0 OR shortage_quantity = required_quantity))
    )
);

COMMENT ON TABLE cooking_records IS '완료 당시 하루 구성과 금액을 보관하는 조리 기록';
COMMENT ON COLUMN cooking_records.id IS '조리 기록 식별자';
COMMENT ON COLUMN cooking_records.user_id IS '조리를 완료한 사용자';
COMMENT ON COLUMN cooking_records.meal_plan_day_id IS '완료한 계획의 요일 구성';
COMMENT ON COLUMN cooking_records.plan_date IS '실제 완료일과 구분하는 계획 날짜';
COMMENT ON COLUMN cooking_records.completed_at IS '실제 조리 완료 시각';
COMMENT ON COLUMN cooking_records.servings IS '완료한 도시락 인분 (1인분)';
COMMENT ON COLUMN cooking_records.estimated_cost IS '하루 전체 필요량으로 계산한 원 단위 예상 재료비';
COMMENT ON COLUMN cooking_records.estimation_status IS '완료 당시 재료비 산정 상태 (COMPLETE, PARTIAL, UNAVAILABLE)';
COMMENT ON COLUMN cooking_records.dining_out_cost IS '완료 당시 외식 기준 금액';
COMMENT ON COLUMN cooking_records.estimated_savings IS '외식 기준 금액에서 재료비를 뺀 예상 절약액, 미산정이면 null';

COMMENT ON TABLE cooking_record_menus IS '조리 완료 당시 메뉴 이름과 표시 순번';
COMMENT ON COLUMN cooking_record_menus.cooking_record_id IS '메뉴가 속한 조리 기록';
COMMENT ON COLUMN cooking_record_menus.display_order IS '0부터 시작하는 메뉴 표시 순번';
COMMENT ON COLUMN cooking_record_menus.name IS '완료 당시 메뉴 이름';
COMMENT ON COLUMN cooking_record_menus.soup IS '국 또는 찌개 여부';

COMMENT ON TABLE cooking_record_ingredients IS '국과 조리 요리, 상비 반찬의 재료별 합산 사용 내역';
COMMENT ON COLUMN cooking_record_ingredients.cooking_record_id IS '재료 사용 내역이 속한 조리 기록';
COMMENT ON COLUMN cooking_record_ingredients.ingredient_id IS '사용한 서비스 공통 재료';
COMMENT ON COLUMN cooking_record_ingredients.name IS '완료 당시 재료 이름';
COMMENT ON COLUMN cooking_record_ingredients.unit IS '완료 당시 계산 단위 코드 (G, ML, PIECE)';
COMMENT ON COLUMN cooking_record_ingredients.management_type IS '완료 당시 재료 관리 방식 (QUANTITY, PRESENCE)';
COMMENT ON COLUMN cooking_record_ingredients.required_quantity IS '하루 전체 재료 필요량';
COMMENT ON COLUMN cooking_record_ingredients.deducted_quantity IS '실제 재고 차감량, 기본 재료는 0';
COMMENT ON COLUMN cooking_record_ingredients.shortage_quantity IS '조리 완료 당시 부족량';
COMMENT ON COLUMN cooking_record_ingredients.price_missing IS '완료 당시 재료 가격 누락 여부';
