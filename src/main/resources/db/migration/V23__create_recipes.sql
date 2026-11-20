-- 주간 계획의 조리 메뉴별 상세 레시피
CREATE TABLE recipes (
    -- 레시피 식별자
    id BIGSERIAL,
    -- 조리법의 재료와 기준 수량을 보유한 메뉴
    meal_plan_menu_id BIGINT NOT NULL,
    CONSTRAINT pk_recipes PRIMARY KEY (id),
    CONSTRAINT uq_recipes_menu UNIQUE (meal_plan_menu_id),
    -- 다시 제안으로 메뉴가 삭제되면 해당 레시피도 삭제
    CONSTRAINT fk_recipes_menu FOREIGN KEY (meal_plan_menu_id)
        REFERENCES meal_plan_menus (id) ON DELETE CASCADE
);

-- 레시피에 속한 조리 순서와 설명
CREATE TABLE recipe_steps (
    -- 조리 단계 식별자
    id BIGSERIAL,
    -- 소속 레시피
    recipe_id BIGINT NOT NULL,
    -- 서버가 부여한 조리 단계 번호, 1부터 시작
    step_number INTEGER NOT NULL,
    -- 단계별 조리 설명
    instruction TEXT NOT NULL,
    CONSTRAINT pk_recipe_steps PRIMARY KEY (id),
    CONSTRAINT uq_recipe_steps_recipe_number UNIQUE (recipe_id, step_number),
    CONSTRAINT fk_recipe_steps_recipe FOREIGN KEY (recipe_id)
        REFERENCES recipes (id) ON DELETE CASCADE,
    CONSTRAINT chk_recipe_steps_number CHECK (step_number > 0),
    CONSTRAINT chk_recipe_steps_instruction CHECK (instruction ~ '[^[:space:]]')
);

-- 조리 단계에서 사용하는 서비스 재료, 대기 단계는 연결 행 없이 보관
CREATE TABLE recipe_step_ingredients (
    -- 재료를 사용하는 조리 단계
    recipe_step_id BIGINT NOT NULL,
    -- 메뉴 재료와 연결할 서비스 재료
    ingredient_id BIGINT NOT NULL,
    CONSTRAINT pk_recipe_step_ingredients PRIMARY KEY (recipe_step_id, ingredient_id),
    CONSTRAINT fk_recipe_step_ingredients_step FOREIGN KEY (recipe_step_id)
        REFERENCES recipe_steps (id) ON DELETE CASCADE,
    CONSTRAINT fk_recipe_step_ingredients_ingredient FOREIGN KEY (ingredient_id)
        REFERENCES ingredients (id)
);

COMMENT ON TABLE recipes IS '주간 계획의 메뉴별 상세 레시피';
COMMENT ON COLUMN recipes.id IS '레시피 식별자';
COMMENT ON COLUMN recipes.meal_plan_menu_id IS '재료와 기준 수량을 보유한 조리 메뉴';

COMMENT ON TABLE recipe_steps IS '레시피의 조리 단계와 설명';
COMMENT ON COLUMN recipe_steps.id IS '조리 단계 식별자';
COMMENT ON COLUMN recipe_steps.recipe_id IS '조리 단계가 속한 레시피';
COMMENT ON COLUMN recipe_steps.step_number IS '1부터 시작하는 조리 단계 번호';
COMMENT ON COLUMN recipe_steps.instruction IS '단계별 조리 설명';

COMMENT ON TABLE recipe_step_ingredients IS '조리 단계별 사용 재료 연결';
COMMENT ON COLUMN recipe_step_ingredients.recipe_step_id IS '재료를 사용하는 조리 단계';
COMMENT ON COLUMN recipe_step_ingredients.ingredient_id IS '해당 단계에서 사용하는 서비스 재료';
