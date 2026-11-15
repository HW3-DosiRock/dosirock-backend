-- 냉장고와 레시피 및 가격 연계에서 공통으로 사용할 재료 기준 정보
CREATE TABLE ingredients (
    -- 재료 식별자, 자동 생성 값의 연속성이나 특정 번호에 의존하지 않음
    id BIGSERIAL,

    -- 서비스에서 표시하는 재료 이름
    name VARCHAR(100) NOT NULL,

    -- 재료 분류 코드
    category VARCHAR(20) NOT NULL,

    -- 계산 단위 코드, 외부 표기는 각각 g, ml, 개
    unit VARCHAR(10) NOT NULL,

    -- 수량에 허용할 소수 자리, 0이면 정수만 허용
    decimal_places SMALLINT NOT NULL,

    -- 수량 관리 또는 보유 여부 관리 구분
    management_type VARCHAR(16) NOT NULL,

    -- 권장 사용일 안내용 기본 보관 방법(실온 또는 냉장), 기본 재료는 NULL
    storage_method VARCHAR(24),

    -- 권장 사용일 기본값 계산과 안내에 사용할 보관 일수, 기본 재료는 NULL
    storage_days INTEGER,

    CONSTRAINT pk_ingredients PRIMARY KEY (id),

    -- 고정 재료 목록의 이름 중복 방지
    CONSTRAINT uq_ingredients_name UNIQUE (name),

    -- 서비스에서 사용하는 재료 분류만 허용
    CONSTRAINT chk_ingredients_category CHECK (
        category IN ('VEGETABLE', 'MUSHROOM', 'MEAT', 'SEAFOOD', 'OTHER', 'BASIC')
    ),

    -- 계산 단위를 G(g), ML(ml), PIECE(개) 코드로 제한
    CONSTRAINT chk_ingredients_unit CHECK (unit IN ('G', 'ML', 'PIECE')),

    -- 정수 또는 소수점 1자리 정밀도만 허용
    CONSTRAINT chk_ingredients_decimal_places CHECK (decimal_places IN (0, 1)),

    -- 재료 관리 방식의 허용값 제한
    CONSTRAINT chk_ingredients_management_type CHECK (management_type IN ('QUANTITY', 'PRESENCE')),

    -- 보관 방법이 있는 경우 실온 또는 냉장만 허용
    CONSTRAINT chk_ingredients_storage_method CHECK (storage_method IN ('ROOM_TEMPERATURE', 'REFRIGERATED')),

    -- 기본 재료 분류와 보유 여부 관리 방식의 양방향 일치 보장
    CONSTRAINT chk_ingredients_category_management_type CHECK (
        (category = 'BASIC') = (management_type = 'PRESENCE')
    ),

    -- 기본 재료의 수량 정밀도를 0(정수)으로 제한
    CONSTRAINT chk_ingredients_presence_decimal_places CHECK (
        management_type <> 'PRESENCE' OR decimal_places = 0
    ),

    -- 수량 재료는 보관 기준 필수, 기본 재료는 두 보관 값 모두 NULL
    CONSTRAINT chk_ingredients_storage_by_management_type CHECK (
        (
            management_type = 'QUANTITY'
            AND storage_method IS NOT NULL
            AND storage_days IS NOT NULL
            AND storage_days > 0
        )
        OR
        (
            management_type = 'PRESENCE'
            AND storage_method IS NULL
            AND storage_days IS NULL
        )
    )
);

COMMENT ON TABLE ingredients IS '서비스 공통 재료 기준 정보';
COMMENT ON COLUMN ingredients.id IS '재료 식별자';
COMMENT ON COLUMN ingredients.name IS '서비스 표시용 재료 이름';
COMMENT ON COLUMN ingredients.category IS '재료 분류 코드';
COMMENT ON COLUMN ingredients.unit IS '계산 단위 코드, G: g, ML: ml, PIECE: 개';
COMMENT ON COLUMN ingredients.decimal_places IS '수량의 허용 소수 자리, 0 또는 1';
COMMENT ON COLUMN ingredients.management_type IS 'QUANTITY: 수량 관리, PRESENCE: 보유 여부 관리';
COMMENT ON COLUMN ingredients.storage_method IS '권장 사용일 안내용 기본 보관 방법(실온 또는 냉장), 기본 재료는 NULL';
COMMENT ON COLUMN ingredients.storage_days IS '권장 사용일 기본값 계산과 안내에 사용할 보관 일수, 기본 재료는 NULL';
