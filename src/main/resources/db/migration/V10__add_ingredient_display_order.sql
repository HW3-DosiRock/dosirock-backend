-- 기존 재료 식별자와 기준 정보를 유지하는 화면 표시 순서 저장
ALTER TABLE ingredients
    ADD COLUMN display_order SMALLINT;

-- 카테고리마다 1부터 시작하는 확정 재료 선택 화면 순서 지정
UPDATE ingredients AS ingredient
SET display_order = ordered.display_order
FROM (VALUES
    ('양파', 1),
    ('대파', 2),
    ('쪽파', 3),
    ('마늘', 4),
    ('콩나물', 5),
    ('당근', 6),
    ('고구마', 7),
    ('감자', 8),
    ('무', 9),
    ('배추', 10),
    ('양배추', 11),
    ('양상추', 12),
    ('상추', 13),
    ('깻잎', 14),
    ('시금치', 15),
    ('애호박', 16),
    ('오이', 17),
    ('오이맛고추', 18),
    ('꽈리고추', 19),
    ('청양고추', 20),
    ('토마토', 21),
    ('가지', 22),
    ('미나리', 23),
    ('부추', 24),
    ('팽이버섯', 1),
    ('느타리버섯', 2),
    ('새송이버섯', 3),
    ('양송이버섯', 4),
    ('표고버섯', 5),
    ('돼지 앞다리살', 1),
    ('돼지 목살', 2),
    ('삼겹살', 3),
    ('삼겹살(수입)', 4),
    ('소고기(수입)', 5),
    ('닭고기', 6),
    ('마른미역', 1),
    ('맛김', 2),
    ('북어', 3),
    ('달걀', 1),
    ('두부', 2),
    ('우유', 3),
    ('김치', 4),
    ('다진 마늘', 1),
    ('소금', 2),
    ('조미료', 3),
    ('설탕', 4),
    ('간장', 5),
    ('굴소스', 6),
    ('참치액젓', 7),
    ('멸치액젓', 8),
    ('고춧가루', 9),
    ('고추장', 10),
    ('된장', 11),
    ('새우젓', 12),
    ('미림(맛술)', 13),
    ('깨', 14),
    ('건다시마', 15),
    ('마른멸치', 16)
) AS ordered(name, display_order)
WHERE ingredient.name = ordered.name;

-- 표시 순서 필수 입력과 양수 및 같은 카테고리 내 중복 방지 제약
ALTER TABLE ingredients
    ALTER COLUMN display_order SET NOT NULL,
    ADD CONSTRAINT chk_ingredients_display_order CHECK (display_order > 0),
    ADD CONSTRAINT uq_ingredients_category_display_order UNIQUE (category, display_order);

COMMENT ON COLUMN ingredients.display_order IS '카테고리 안의 재료 표시 순서, 작은 값부터 표시';
