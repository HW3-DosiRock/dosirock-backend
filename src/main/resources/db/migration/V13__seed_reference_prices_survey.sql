-- 직접 조사 재료 16종의 기준가격, 조사일 2026-11-03
-- 재료와 매핑 ID는 이름으로 조회하며 연결 대상 누락 시 NOT NULL 제약으로 실패

-- 직접 조사 기준가격의 재료 연결, 외부 API 조회 조건은 모두 NULL
INSERT INTO price_mappings (ingredient_id, source)
VALUES
    ((SELECT id FROM ingredients WHERE name = '다진 마늘'), 'REFERENCE_SURVEY'),
    ((SELECT id FROM ingredients WHERE name = '설탕'), 'REFERENCE_SURVEY'),
    ((SELECT id FROM ingredients WHERE name = '조미료'), 'REFERENCE_SURVEY'),
    ((SELECT id FROM ingredients WHERE name = '굴소스'), 'REFERENCE_SURVEY'),
    ((SELECT id FROM ingredients WHERE name = '참치액젓'), 'REFERENCE_SURVEY'),
    ((SELECT id FROM ingredients WHERE name = '미림(맛술)'), 'REFERENCE_SURVEY'),
    ((SELECT id FROM ingredients WHERE name = '소금'), 'REFERENCE_SURVEY'),
    ((SELECT id FROM ingredients WHERE name = '멸치액젓'), 'REFERENCE_SURVEY'),
    ((SELECT id FROM ingredients WHERE name = '새우젓'), 'REFERENCE_SURVEY'),
    ((SELECT id FROM ingredients WHERE name = '건다시마'), 'REFERENCE_SURVEY'),
    ((SELECT id FROM ingredients WHERE name = '마른미역'), 'REFERENCE_SURVEY'),
    ((SELECT id FROM ingredients WHERE name = '양상추'), 'REFERENCE_SURVEY'),
    ((SELECT id FROM ingredients WHERE name = '콩나물'), 'REFERENCE_SURVEY'),
    ((SELECT id FROM ingredients WHERE name = '양송이버섯'), 'REFERENCE_SURVEY'),
    ((SELECT id FROM ingredients WHERE name = '표고버섯'), 'REFERENCE_SURVEY'),
    ((SELECT id FROM ingredients WHERE name = '북어'), 'REFERENCE_SURVEY');

-- 조사 당시 가격과 기준 수량, 제품명 및 상품 페이지 조사 근거 등록
-- fetched_at은 실제 등록 시각, 지난주 가격과 외부 응답 설명 필드는 NULL
INSERT INTO price_histories (
    mapping_id, survey_date, fetched_at, price, base_quantity, base_unit, product_name, basis
)
VALUES
    (
        (SELECT id FROM price_mappings
         WHERE ingredient_id = (SELECT id FROM ingredients WHERE name = '다진 마늘')
           AND source = 'REFERENCE_SURVEY'),
        DATE '2026-11-03', CURRENT_TIMESTAMP, 8880, 260, 'G',
        '풀무원 다진마늘 용기 260g',
        'https://www.coupang.com/vp/products/1821703987?itemId=3099827851&vendorItemId=71087614651'
    ),
    (
        (SELECT id FROM price_mappings
         WHERE ingredient_id = (SELECT id FROM ingredients WHERE name = '설탕')
           AND source = 'REFERENCE_SURVEY'),
        DATE '2026-11-03', CURRENT_TIMESTAMP, 1780, 400, 'G',
        '백설 하얀설탕 400g',
        'https://www.coupang.com/vp/products/6659187252?itemId=15281505774&vendorItemId=82501996902'
    ),
    (
        (SELECT id FROM price_mappings
         WHERE ingredient_id = (SELECT id FROM ingredients WHERE name = '조미료')
           AND source = 'REFERENCE_SURVEY'),
        DATE '2026-11-03', CURRENT_TIMESTAMP, 3270, 100, 'G',
        '다시다 쇠고기 100g',
        'https://www.coupang.com/vp/products/7322234608?itemId=22962288394&vendorItemId=70388841564'
    ),
    (
        (SELECT id FROM price_mappings
         WHERE ingredient_id = (SELECT id FROM ingredients WHERE name = '굴소스')
           AND source = 'REFERENCE_SURVEY'),
        DATE '2026-11-03', CURRENT_TIMESTAMP, 7250, 500, 'G',
        '청정원 프리미엄 굴소스 500g',
        'https://www.coupang.com/vp/products/7778963710?itemId=10025065159&vendorItemId=3037177060'
    ),
    (
        (SELECT id FROM price_mappings
         WHERE ingredient_id = (SELECT id FROM ingredients WHERE name = '참치액젓')
           AND source = 'REFERENCE_SURVEY'),
        DATE '2026-11-03', CURRENT_TIMESTAMP, 4540, 300, 'G',
        '사조 참치액 300g',
        'https://www.coupang.com/vp/products/1463018080?itemId=25318971279&vendorItemId=94821002886'
    ),
    (
        (SELECT id FROM price_mappings
         WHERE ingredient_id = (SELECT id FROM ingredients WHERE name = '미림(맛술)')
           AND source = 'REFERENCE_SURVEY'),
        DATE '2026-11-03', CURRENT_TIMESTAMP, 5480, 830, 'ML',
        '청정원 맛술 830ml',
        'https://www.coupang.com/vp/products/5760586837?itemId=22422717142&vendorItemId=3037177116'
    ),
    (
        (SELECT id FROM price_mappings
         WHERE ingredient_id = (SELECT id FROM ingredients WHERE name = '소금')
           AND source = 'REFERENCE_SURVEY'),
        DATE '2026-11-03', CURRENT_TIMESTAMP, 4280, 500, 'G',
        '청정원 천일염 가는소금 500g',
        'https://www.coupang.com/vp/products/5115961078?itemId=8166929407&vendorItemId=75455104060'
    ),
    (
        (SELECT id FROM price_mappings
         WHERE ingredient_id = (SELECT id FROM ingredients WHERE name = '멸치액젓')
           AND source = 'REFERENCE_SURVEY'),
        DATE '2026-11-03', CURRENT_TIMESTAMP, 2780, 500, 'G',
        '청정원 대나무숙성 멸치액젓 500g',
        'https://www.coupang.com/vp/products/7728625433?itemId=20772404426&vendorItemId=3000131259'
    ),
    (
        (SELECT id FROM price_mappings
         WHERE ingredient_id = (SELECT id FROM ingredients WHERE name = '새우젓')
           AND source = 'REFERENCE_SURVEY'),
        DATE '2026-11-03', CURRENT_TIMESTAMP, 9260, 500, 'G',
        '외갓집곳간 국내산 싱싱 새우젓 500g',
        'https://www.coupang.com/vp/products/7610925354?itemId=20156971129&vendorItemId=87249641044'
    ),
    (
        (SELECT id FROM price_mappings
         WHERE ingredient_id = (SELECT id FROM ingredients WHERE name = '건다시마')
           AND source = 'REFERENCE_SURVEY'),
        DATE '2026-11-03', CURRENT_TIMESTAMP, 3460, 100, 'G',
        '주일 완도 명품 자른다시마 100g',
        'https://www.coupang.com/vp/products/6592811276?itemId=24679853974&vendorItemId=91689888009'
    ),
    (
        (SELECT id FROM price_mappings
         WHERE ingredient_id = (SELECT id FROM ingredients WHERE name = '마른미역')
           AND source = 'REFERENCE_SURVEY'),
        DATE '2026-11-03', CURRENT_TIMESTAMP, 5460, 100, 'G',
        '오뚜기 옛날 자른 미역 50g×2개',
        'https://www.coupang.com/vp/products/1008978?itemId=19296007053&vendorItemId=86410635294'
    ),
    (
        (SELECT id FROM price_mappings
         WHERE ingredient_id = (SELECT id FROM ingredients WHERE name = '양상추')
           AND source = 'REFERENCE_SURVEY'),
        DATE '2026-11-03', CURRENT_TIMESTAMP, 2480, 300, 'G',
        '양상추 300g 이상 1개입·1봉',
        'https://www.coupang.com/vp/products/2320455474?itemId=16178878198&vendorItemId=83374283292'
    ),
    (
        (SELECT id FROM price_mappings
         WHERE ingredient_id = (SELECT id FROM ingredients WHERE name = '콩나물')
           AND source = 'REFERENCE_SURVEY'),
        DATE '2026-11-03', CURRENT_TIMESTAMP, 2700, 340, 'G',
        '풀무원 특등급 국산콩 무농약 콩나물 340g',
        'https://www.coupang.com/vp/products/5842439886?itemId=10143607855&vendorItemId=77426329061'
    ),
    (
        (SELECT id FROM price_mappings
         WHERE ingredient_id = (SELECT id FROM ingredients WHERE name = '양송이버섯')
           AND source = 'REFERENCE_SURVEY'),
        DATE '2026-11-03', CURRENT_TIMESTAMP, 2980, 140, 'G',
        '국내산 구이용 양송이버섯 140g',
        'https://www.coupang.com/vp/products/4917546752?itemId=19852973866&vendorItemId=86954124319'
    ),
    (
        (SELECT id FROM price_mappings
         WHERE ingredient_id = (SELECT id FROM ingredients WHERE name = '표고버섯')
           AND source = 'REFERENCE_SURVEY'),
        DATE '2026-11-03', CURRENT_TIMESTAMP, 1780, 100, 'G',
        '국내산 표고버섯 100g',
        'https://www.coupang.com/vp/products/5711855327?itemId=19852830424&vendorItemId=86953983082'
    ),
    (
        (SELECT id FROM price_mappings
         WHERE ingredient_id = (SELECT id FROM ingredients WHERE name = '북어')
           AND source = 'REFERENCE_SURVEY'),
        DATE '2026-11-03', CURRENT_TIMESTAMP, 13900, 200, 'G',
        '해맑은푸드 황태채 200g',
        'https://www.coupang.com/vp/products/6415548692?itemId=13777505696&vendorItemId=3274846674'
    );
