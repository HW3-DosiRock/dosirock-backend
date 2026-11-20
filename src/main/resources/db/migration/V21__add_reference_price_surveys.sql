-- 조미료와 마른미역의 새 기준 상품 가격, 조사일 2026-11-20
-- 기존 가격 이력은 유지하고 같은 재료의 직접 조사 매핑에 새 이력 추가
INSERT INTO price_histories (
    mapping_id, survey_date, fetched_at, price, base_quantity, base_unit, product_name, basis
)
VALUES
    (
        (SELECT id FROM price_mappings
         WHERE ingredient_id = (SELECT id FROM ingredients WHERE name = '조미료')
           AND source = 'REFERENCE_SURVEY'),
        DATE '2026-11-20', CURRENT_TIMESTAMP, 2300, 72, 'G',
        '미원 사탕수수발효 감칠맛 72g',
        'https://www.coupang.com/vp/products/7565161439?itemId=19939830929&vendorItemId=87039173101'
    ),
    (
        (SELECT id FROM price_mappings
         WHERE ingredient_id = (SELECT id FROM ingredients WHERE name = '마른미역')
           AND source = 'REFERENCE_SURVEY'),
        DATE '2026-11-20', CURRENT_TIMESTAMP, 2980, 50, 'G',
        '오뚜기 옛날 자른 미역 50g',
        'https://www.coupang.com/vp/products/7973207616?itemId=22090539243'
    );
