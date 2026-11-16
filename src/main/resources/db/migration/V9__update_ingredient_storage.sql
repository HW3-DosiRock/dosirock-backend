-- 재료별 고정 보관 방법에 냉동 허용
ALTER TABLE ingredients
    DROP CONSTRAINT chk_ingredients_storage_method,
    ADD CONSTRAINT chk_ingredients_storage_method CHECK (
        storage_method IN ('ROOM_TEMPERATURE', 'REFRIGERATED', 'FROZEN')
    );

-- 수량 관리 재료의 보관 방법과 권장 사용일 기본값 변경
UPDATE ingredients AS ingredient
SET storage_method = updated.storage_method,
    storage_days = updated.storage_days
FROM (VALUES
    ('배추', 'REFRIGERATED', 5),
    ('상추', 'REFRIGERATED', 3),
    ('토마토', 'REFRIGERATED', 5),
    ('깻잎', 'REFRIGERATED', 3),
    ('마늘', 'REFRIGERATED', 7),
    ('북어', 'FROZEN', 180),
    ('우유', 'REFRIGERATED', 3),
    ('맛김', 'FROZEN', 30)
) AS updated(name, storage_method, storage_days)
WHERE ingredient.name = updated.name;

-- 맛김: 수산 분류 전환, 수량 관리와 냉동 보관 기준 유지
UPDATE ingredients
SET category = 'SEAFOOD'
WHERE name = '맛김';

-- 마른 멸치: 기본 재료 전환
-- 분류와 관리 방식, 보관 정보를 묶는 두 CHECK 제약 때문에 네 컬럼을 한 UPDATE로 변경
UPDATE ingredients
SET category = 'BASIC',
    management_type = 'PRESENCE',
    storage_method = NULL,
    storage_days = NULL
WHERE name = '마른멸치';

COMMENT ON COLUMN ingredients.storage_method IS '권장 사용일 안내용 기본 보관 방법(실온, 냉장, 냉동), 기본 재료는 NULL';
