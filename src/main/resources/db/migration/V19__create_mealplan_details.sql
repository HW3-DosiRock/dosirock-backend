-- 주간 계획의 추천 조건과 재고 버전, 요일별 구성과 메뉴 및 재료 사용량 추가
ALTER TABLE meal_plans
    -- 기존 계획은 국물 제외와 초기 재고 버전으로 유지
    ADD COLUMN include_soup BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN inventory_version BIGINT NOT NULL DEFAULT 0,
    ADD CONSTRAINT chk_meal_plans_inventory_version CHECK (inventory_version >= 0);

-- 이후 생성에서는 입력 확보 시점의 조건과 버전을 명시적으로 전달
ALTER TABLE meal_plans
    ALTER COLUMN include_soup DROP DEFAULT,
    ALTER COLUMN inventory_version DROP DEFAULT;

COMMENT ON COLUMN meal_plans.include_soup IS '생성에 사용한 국물 포함 조건';
COMMENT ON COLUMN meal_plans.inventory_version IS 'AI 입력 확보 시점의 냉장고 변경 버전';

-- 주간 계획에 속한 월~금 요일별 구성
CREATE TABLE meal_plan_days (
    -- 요일 구성 식별자
    id BIGSERIAL,
    -- 소속 주간 계획
    meal_plan_id BIGINT NOT NULL,
    -- 대상 요일 (월요일부터 금요일)
    weekday VARCHAR(9) NOT NULL,
    -- 하루 구성 유형
    type VARCHAR(16) NOT NULL,
    CONSTRAINT pk_meal_plan_days PRIMARY KEY (id),
    CONSTRAINT uq_meal_plan_days_plan_weekday UNIQUE (meal_plan_id, weekday),
    CONSTRAINT fk_meal_plan_days_plan FOREIGN KEY (meal_plan_id)
        REFERENCES meal_plans (id) ON DELETE CASCADE,
    CONSTRAINT chk_meal_plan_days_weekday CHECK (
        weekday IN ('MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY')
    ),
    CONSTRAINT chk_meal_plan_days_type CHECK (type IN ('ONE', 'SIDE', 'SOUP'))
);

-- 국과 조리 요리의 메뉴 정보, 상비 반찬은 별도 저장
CREATE TABLE meal_plan_menus (
    -- 상세 레시피와 연결할 메뉴 식별자
    id BIGSERIAL,
    -- 소속 요일 구성
    meal_plan_day_id BIGINT NOT NULL,
    -- 검증을 통과한 조리 메뉴 이름
    name TEXT NOT NULL,
    -- 예상 조리 시간 (분)
    estimated_minutes INTEGER NOT NULL,
    -- 국 또는 찌개 여부
    soup BOOLEAN NOT NULL,
    -- 같은 날의 표시 순서 (0부터 시작)
    display_order INTEGER NOT NULL,
    CONSTRAINT pk_meal_plan_menus PRIMARY KEY (id),
    CONSTRAINT uq_meal_plan_menus_day_order UNIQUE (meal_plan_day_id, display_order),
    CONSTRAINT fk_meal_plan_menus_day FOREIGN KEY (meal_plan_day_id)
        REFERENCES meal_plan_days (id) ON DELETE CASCADE,
    CONSTRAINT chk_meal_plan_menus_name CHECK (name ~ '[^[:space:]]'),
    CONSTRAINT chk_meal_plan_menus_minutes CHECK (estimated_minutes > 0),
    CONSTRAINT chk_meal_plan_menus_order CHECK (display_order >= 0)
);

-- 메뉴별 실제 재료 사용량, 기본 재료도 양수 필요량 보관
CREATE TABLE meal_plan_menu_ingredients (
    -- 소속 조리 메뉴
    meal_plan_menu_id BIGINT NOT NULL,
    -- 단위와 정밀도의 기준이 되는 서비스 공통 재료
    ingredient_id BIGINT NOT NULL,
    -- 입력값의 반올림 방지를 위해 고정 소수 자릿수 없는 수량 사용
    quantity NUMERIC NOT NULL,
    CONSTRAINT pk_meal_plan_menu_ingredients PRIMARY KEY (meal_plan_menu_id, ingredient_id),
    CONSTRAINT fk_meal_plan_menu_ingredients_menu FOREIGN KEY (meal_plan_menu_id)
        REFERENCES meal_plan_menus (id) ON DELETE CASCADE,
    CONSTRAINT fk_meal_plan_menu_ingredients_ingredient FOREIGN KEY (ingredient_id)
        REFERENCES ingredients (id),
    -- 99,999 상한으로 무한대와 NaN도 거부, 재료별 허용 정밀도는 애플리케이션에서 검증
    CONSTRAINT chk_meal_plan_menu_ingredients_quantity CHECK (quantity > 0 AND quantity <= 99999)
);

-- 메뉴 식별자를 만들지 않는 요일별 상비 반찬 사용량
CREATE TABLE meal_plan_ready_sides (
    -- 소속 요일 구성
    meal_plan_day_id BIGINT NOT NULL,
    -- 상비 반찬 재료
    ingredient_id BIGINT NOT NULL,
    -- 재료 기준 단위의 필요량
    quantity NUMERIC NOT NULL,
    CONSTRAINT pk_meal_plan_ready_sides PRIMARY KEY (meal_plan_day_id, ingredient_id),
    CONSTRAINT fk_meal_plan_ready_sides_day FOREIGN KEY (meal_plan_day_id)
        REFERENCES meal_plan_days (id) ON DELETE CASCADE,
    CONSTRAINT fk_meal_plan_ready_sides_ingredient FOREIGN KEY (ingredient_id)
        REFERENCES ingredients (id),
    CONSTRAINT chk_meal_plan_ready_sides_quantity CHECK (quantity > 0 AND quantity <= 99999)
);

-- 생성에 사용한 우선 재료 선택 목록
CREATE TABLE meal_plan_priority_ingredients (
    -- 추천 조건이 속한 주간 계획
    meal_plan_id BIGINT NOT NULL,
    -- 먼저 사용할 재료
    ingredient_id BIGINT NOT NULL,
    CONSTRAINT pk_meal_plan_priority_ingredients PRIMARY KEY (meal_plan_id, ingredient_id),
    CONSTRAINT fk_meal_plan_priority_ingredients_plan FOREIGN KEY (meal_plan_id)
        REFERENCES meal_plans (id) ON DELETE CASCADE,
    CONSTRAINT fk_meal_plan_priority_ingredients_ingredient FOREIGN KEY (ingredient_id)
        REFERENCES ingredients (id)
);

-- 생성에 사용한 희망 재료 선택 목록
CREATE TABLE meal_plan_preferred_ingredients (
    -- 추천 조건이 속한 주간 계획
    meal_plan_id BIGINT NOT NULL,
    -- 먹고 싶은 재료
    ingredient_id BIGINT NOT NULL,
    CONSTRAINT pk_meal_plan_preferred_ingredients PRIMARY KEY (meal_plan_id, ingredient_id),
    CONSTRAINT fk_meal_plan_preferred_ingredients_plan FOREIGN KEY (meal_plan_id)
        REFERENCES meal_plans (id) ON DELETE CASCADE,
    CONSTRAINT fk_meal_plan_preferred_ingredients_ingredient FOREIGN KEY (ingredient_id)
        REFERENCES ingredients (id)
);

COMMENT ON TABLE meal_plan_days IS '주간 계획의 요일별 구성';
COMMENT ON COLUMN meal_plan_days.id IS '요일 구성 식별자';
COMMENT ON COLUMN meal_plan_days.meal_plan_id IS '소속 주간 계획';
COMMENT ON COLUMN meal_plan_days.weekday IS '대상 요일 (월요일부터 금요일)';
COMMENT ON COLUMN meal_plan_days.type IS '하루 구성 유형 (ONE, SIDE, SOUP)';

COMMENT ON TABLE meal_plan_menus IS '요일별 국과 조리 요리';
COMMENT ON COLUMN meal_plan_menus.id IS '조리 메뉴 식별자';
COMMENT ON COLUMN meal_plan_menus.meal_plan_day_id IS '소속 요일 구성';
COMMENT ON COLUMN meal_plan_menus.name IS '조리 메뉴 이름';
COMMENT ON COLUMN meal_plan_menus.estimated_minutes IS '메뉴별 예상 조리 시간 (분)';
COMMENT ON COLUMN meal_plan_menus.soup IS '국 또는 찌개 여부';
COMMENT ON COLUMN meal_plan_menus.display_order IS '같은 날의 메뉴 표시 순서 (0부터 시작)';

COMMENT ON TABLE meal_plan_menu_ingredients IS '조리 메뉴별 재료 사용량';
COMMENT ON COLUMN meal_plan_menu_ingredients.meal_plan_menu_id IS '소속 조리 메뉴';
COMMENT ON COLUMN meal_plan_menu_ingredients.ingredient_id IS '사용 재료';
COMMENT ON COLUMN meal_plan_menu_ingredients.quantity IS '재료 기준 단위의 필요량';

COMMENT ON TABLE meal_plan_ready_sides IS '요일별 상비 반찬 사용량';
COMMENT ON COLUMN meal_plan_ready_sides.meal_plan_day_id IS '소속 요일 구성';
COMMENT ON COLUMN meal_plan_ready_sides.ingredient_id IS '상비 반찬 재료';
COMMENT ON COLUMN meal_plan_ready_sides.quantity IS '재료 기준 단위의 필요량';

COMMENT ON TABLE meal_plan_priority_ingredients IS '주간 계획의 우선 사용 재료 선택';
COMMENT ON COLUMN meal_plan_priority_ingredients.meal_plan_id IS '추천 조건이 속한 주간 계획';
COMMENT ON COLUMN meal_plan_priority_ingredients.ingredient_id IS '먼저 사용할 재료';

COMMENT ON TABLE meal_plan_preferred_ingredients IS '주간 계획의 희망 재료 선택';
COMMENT ON COLUMN meal_plan_preferred_ingredients.meal_plan_id IS '추천 조건이 속한 주간 계획';
COMMENT ON COLUMN meal_plan_preferred_ingredients.ingredient_id IS '먹고 싶은 재료';
