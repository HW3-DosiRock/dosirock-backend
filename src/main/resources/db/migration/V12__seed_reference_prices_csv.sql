-- KAMIS 가공식품 소매가격 CSV 기반 재료 6종의 기준가격, 조사일 2026-07-31
-- 재료와 매핑 ID는 이름으로 조회하며 연결 대상 누락 시 NOT NULL 제약으로 실패

-- CSV 기준가격의 재료 연결, 외부 API 조회 조건은 모두 NULL
INSERT INTO price_mappings (ingredient_id, source)
VALUES
    ((SELECT id FROM ingredients WHERE name = '두부'), 'REFERENCE_CSV'),
    ((SELECT id FROM ingredients WHERE name = '간장'), 'REFERENCE_CSV'),
    ((SELECT id FROM ingredients WHERE name = '고추장'), 'REFERENCE_CSV'),
    ((SELECT id FROM ingredients WHERE name = '된장'), 'REFERENCE_CSV'),
    ((SELECT id FROM ingredients WHERE name = '김치'), 'REFERENCE_CSV'),
    ((SELECT id FROM ingredients WHERE name = '맛김'), 'REFERENCE_CSV');

-- 원본 조사일의 가격과 기준 용량, 제품명 및 CSV 파일명 조사 근거 등록
-- fetched_at은 실제 등록 시각, 지난주 가격과 외부 응답 설명 필드는 NULL
INSERT INTO price_histories (
    mapping_id, survey_date, fetched_at, price, base_quantity, base_unit, product_name, basis
)
VALUES
    (
        (SELECT id FROM price_mappings
         WHERE ingredient_id = (SELECT id FROM ingredients WHERE name = '두부')
           AND source = 'REFERENCE_CSV'),
        DATE '2026-07-31', CURRENT_TIMESTAMP, 5035, 600, 'G',
        '풀무원 국산콩 300g×2',
        '한국농수산식품유통공사_가공식품 소매가격 정보_20260731.csv'
    ),
    (
        (SELECT id FROM price_mappings
         WHERE ingredient_id = (SELECT id FROM ingredients WHERE name = '간장')
           AND source = 'REFERENCE_CSV'),
        DATE '2026-07-31', CURRENT_TIMESTAMP, 16073.939, 1700, 'ML',
        '샘표 양조간장 501 1.7L',
        '한국농수산식품유통공사_가공식품 소매가격 정보_20260731.csv'
    ),
    (
        (SELECT id FROM price_mappings
         WHERE ingredient_id = (SELECT id FROM ingredients WHERE name = '고추장')
           AND source = 'REFERENCE_CSV'),
        DATE '2026-07-31', CURRENT_TIMESTAMP, 11635.484, 1000, 'G',
        '해찬들 우리쌀로만든 태양초고추장 1kg',
        '한국농수산식품유통공사_가공식품 소매가격 정보_20260731.csv'
    ),
    (
        (SELECT id FROM price_mappings
         WHERE ingredient_id = (SELECT id FROM ingredients WHERE name = '된장')
           AND source = 'REFERENCE_CSV'),
        DATE '2026-07-31', CURRENT_TIMESTAMP, 6269.697, 1000, 'G',
        '청정원 재래식 생된장 1kg',
        '한국농수산식품유통공사_가공식품 소매가격 정보_20260731.csv'
    ),
    (
        (SELECT id FROM price_mappings
         WHERE ingredient_id = (SELECT id FROM ingredients WHERE name = '김치')
           AND source = 'REFERENCE_CSV'),
        DATE '2026-07-31', CURRENT_TIMESTAMP, 30166.667, 2800, 'G',
        '대상 종가집 포기김치 2.8kg',
        '한국농수산식품유통공사_가공식품 소매가격 정보_20260731.csv'
    ),
    (
        (SELECT id FROM price_mappings
         WHERE ingredient_id = (SELECT id FROM ingredients WHERE name = '맛김')
           AND source = 'REFERENCE_CSV'),
        DATE '2026-07-31', CURRENT_TIMESTAMP, 8810, 100, 'G',
        '동원에프앤비 양반 들기름김 5g×20봉',
        '한국농수산식품유통공사_가공식품 소매가격 정보_20260731.csv'
    );
