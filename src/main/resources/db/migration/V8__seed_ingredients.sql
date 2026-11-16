-- 냉장고와 레시피 및 가격 계산에 사용할 재료 58종의 초기 기준 정보
-- 재료 ID는 DB에서 자동 생성하며 이름의 공백과 괄호는 이미지 연결 기준으로 유지
INSERT INTO ingredients (
    name, category, unit, decimal_places, management_type, storage_method, storage_days
) VALUES
    -- 채소 24종, 개 단위 6종은 소수점 첫째 자리까지 허용
    ('양파', 'VEGETABLE', 'G', 0, 'QUANTITY', 'ROOM_TEMPERATURE', 14),
    ('당근', 'VEGETABLE', 'G', 0, 'QUANTITY', 'REFRIGERATED', 14),
    ('애호박', 'VEGETABLE', 'PIECE', 1, 'QUANTITY', 'REFRIGERATED', 5),
    ('배추', 'VEGETABLE', 'PIECE', 1, 'QUANTITY', 'REFRIGERATED', 7),
    ('대파', 'VEGETABLE', 'G', 0, 'QUANTITY', 'REFRIGERATED', 7),
    ('고구마', 'VEGETABLE', 'G', 0, 'QUANTITY', 'ROOM_TEMPERATURE', 14),
    ('감자', 'VEGETABLE', 'G', 0, 'QUANTITY', 'ROOM_TEMPERATURE', 14),
    ('양배추', 'VEGETABLE', 'PIECE', 1, 'QUANTITY', 'REFRIGERATED', 14),
    ('시금치', 'VEGETABLE', 'G', 0, 'QUANTITY', 'REFRIGERATED', 3),
    ('상추', 'VEGETABLE', 'G', 0, 'QUANTITY', 'REFRIGERATED', 4),
    ('오이', 'VEGETABLE', 'PIECE', 1, 'QUANTITY', 'REFRIGERATED', 7),
    ('토마토', 'VEGETABLE', 'G', 0, 'QUANTITY', 'REFRIGERATED', 7),
    ('무', 'VEGETABLE', 'PIECE', 1, 'QUANTITY', 'REFRIGERATED', 14),
    ('오이맛고추', 'VEGETABLE', 'G', 0, 'QUANTITY', 'REFRIGERATED', 7),
    ('꽈리고추', 'VEGETABLE', 'G', 0, 'QUANTITY', 'REFRIGERATED', 7),
    ('청양고추', 'VEGETABLE', 'G', 0, 'QUANTITY', 'REFRIGERATED', 7),
    ('쪽파', 'VEGETABLE', 'G', 0, 'QUANTITY', 'REFRIGERATED', 5),
    ('가지', 'VEGETABLE', 'PIECE', 1, 'QUANTITY', 'REFRIGERATED', 5),
    ('미나리', 'VEGETABLE', 'G', 0, 'QUANTITY', 'REFRIGERATED', 4),
    ('깻잎', 'VEGETABLE', 'G', 0, 'QUANTITY', 'REFRIGERATED', 5),
    ('부추', 'VEGETABLE', 'G', 0, 'QUANTITY', 'REFRIGERATED', 4),
    ('마늘', 'VEGETABLE', 'G', 0, 'QUANTITY', 'REFRIGERATED', 14),
    ('양상추', 'VEGETABLE', 'G', 0, 'QUANTITY', 'REFRIGERATED', 7),
    ('콩나물', 'VEGETABLE', 'G', 0, 'QUANTITY', 'REFRIGERATED', 3),

    -- 버섯 5종
    ('팽이버섯', 'MUSHROOM', 'G', 0, 'QUANTITY', 'REFRIGERATED', 5),
    ('느타리버섯', 'MUSHROOM', 'G', 0, 'QUANTITY', 'REFRIGERATED', 5),
    ('새송이버섯', 'MUSHROOM', 'G', 0, 'QUANTITY', 'REFRIGERATED', 7),
    ('양송이버섯', 'MUSHROOM', 'G', 0, 'QUANTITY', 'REFRIGERATED', 5),
    ('표고버섯', 'MUSHROOM', 'G', 0, 'QUANTITY', 'REFRIGERATED', 7),

    -- 육류 6종
    ('소고기(수입)', 'MEAT', 'G', 0, 'QUANTITY', 'REFRIGERATED', 3),
    ('돼지 앞다리살', 'MEAT', 'G', 0, 'QUANTITY', 'REFRIGERATED', 2),
    ('돼지 목살', 'MEAT', 'G', 0, 'QUANTITY', 'REFRIGERATED', 2),
    ('삼겹살', 'MEAT', 'G', 0, 'QUANTITY', 'REFRIGERATED', 2),
    ('삼겹살(수입)', 'MEAT', 'G', 0, 'QUANTITY', 'REFRIGERATED', 2),
    ('닭고기', 'MEAT', 'G', 0, 'QUANTITY', 'REFRIGERATED', 2),

    -- 수산 3종
    ('마른멸치', 'SEAFOOD', 'G', 0, 'QUANTITY', 'REFRIGERATED', 30),
    ('북어', 'SEAFOOD', 'G', 0, 'QUANTITY', 'REFRIGERATED', 30),
    ('마른미역', 'SEAFOOD', 'G', 0, 'QUANTITY', 'ROOM_TEMPERATURE', 60),

    -- 기타 5종, 달걀은 개 단위의 정수만 허용
    ('달걀', 'OTHER', 'PIECE', 0, 'QUANTITY', 'REFRIGERATED', 21),
    ('두부', 'OTHER', 'G', 0, 'QUANTITY', 'REFRIGERATED', 4),
    ('우유', 'OTHER', 'ML', 0, 'QUANTITY', 'REFRIGERATED', 5),
    ('김치', 'OTHER', 'G', 0, 'QUANTITY', 'REFRIGERATED', 30),
    ('맛김', 'OTHER', 'G', 0, 'QUANTITY', 'ROOM_TEMPERATURE', 60),

    -- 기본 재료 15종, 보유 여부만 관리하고 레시피 및 비용 계산에는 g 또는 ml 정수 사용
    -- 권장 사용일을 관리하지 않으므로 보관 방법과 보관 일수는 모두 NULL
    ('다진 마늘', 'BASIC', 'G', 0, 'PRESENCE', NULL, NULL),
    ('소금', 'BASIC', 'G', 0, 'PRESENCE', NULL, NULL),
    ('고추장', 'BASIC', 'G', 0, 'PRESENCE', NULL, NULL),
    ('고춧가루', 'BASIC', 'G', 0, 'PRESENCE', NULL, NULL),
    ('깨', 'BASIC', 'G', 0, 'PRESENCE', NULL, NULL),
    ('새우젓', 'BASIC', 'G', 0, 'PRESENCE', NULL, NULL),
    ('건다시마', 'BASIC', 'G', 0, 'PRESENCE', NULL, NULL),
    ('설탕', 'BASIC', 'G', 0, 'PRESENCE', NULL, NULL),
    ('된장', 'BASIC', 'G', 0, 'PRESENCE', NULL, NULL),
    ('조미료', 'BASIC', 'G', 0, 'PRESENCE', NULL, NULL),
    ('굴소스', 'BASIC', 'G', 0, 'PRESENCE', NULL, NULL),
    ('참치액젓', 'BASIC', 'G', 0, 'PRESENCE', NULL, NULL),
    ('멸치액젓', 'BASIC', 'G', 0, 'PRESENCE', NULL, NULL),
    ('간장', 'BASIC', 'ML', 0, 'PRESENCE', NULL, NULL),
    ('미림(맛술)', 'BASIC', 'ML', 0, 'PRESENCE', NULL, NULL);
