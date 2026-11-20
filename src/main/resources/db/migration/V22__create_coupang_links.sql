-- 재료별 구매 연결에 사용할 쿠팡 제휴 링크
CREATE TABLE coupang_links (
    -- 구매 링크 식별자
    id BIGSERIAL,
    -- 구매 상품을 연결할 서비스 재료
    ingredient_id BIGINT NOT NULL,
    -- 제휴 추적 정보를 포함한 구매 URL 원문
    url TEXT NOT NULL,

    CONSTRAINT pk_coupang_links PRIMARY KEY (id),
    -- 재료당 구매 링크 한 건으로 제한, 재료별 조회도 같은 인덱스 사용
    CONSTRAINT uq_coupang_links_ingredient UNIQUE (ingredient_id),
    -- 재료 삭제 시 연결된 구매 링크도 삭제
    CONSTRAINT fk_coupang_links_ingredient FOREIGN KEY (ingredient_id)
        REFERENCES ingredients (id) ON DELETE CASCADE,
    -- 비어 있거나 공백으로만 구성된 URL 저장 거부
    CONSTRAINT chk_coupang_links_url CHECK (url ~ '[^[:space:]]')
);

COMMENT ON TABLE coupang_links IS '재료별 쿠팡 구매용 제휴 링크';
COMMENT ON COLUMN coupang_links.id IS '구매 링크 식별자';
COMMENT ON COLUMN coupang_links.ingredient_id IS '구매 상품을 연결할 서비스 재료';
COMMENT ON COLUMN coupang_links.url IS '제휴 추적 정보를 포함한 구매 URL 원문';

-- 2026-11-20 사용자 제공 제휴 링크 16종, 가격 조사 근거와 별도 관리
-- 재료 이름으로 ID 조회, 연결할 재료가 없으면 NOT NULL 제약으로 등록 실패
INSERT INTO coupang_links (ingredient_id, url)
VALUES
    ((SELECT id FROM ingredients WHERE name = '다진 마늘'), 'https://link.coupang.com/a/iPEq34Xh9g'),
    ((SELECT id FROM ingredients WHERE name = '설탕'), 'https://link.coupang.com/a/iPExb9wiDA'),
    ((SELECT id FROM ingredients WHERE name = '조미료'), 'https://link.coupang.com/a/iPE0djzxfg'),
    ((SELECT id FROM ingredients WHERE name = '굴소스'), 'https://link.coupang.com/a/iPEOJ6zO5A'),
    ((SELECT id FROM ingredients WHERE name = '참치액젓'), 'https://link.coupang.com/a/iPFhbEyh8C'),
    ((SELECT id FROM ingredients WHERE name = '미림(맛술)'), 'https://link.coupang.com/a/iPFii4uTmf'),
    ((SELECT id FROM ingredients WHERE name = '소금'), 'https://link.coupang.com/a/iPFjst16ey'),
    ((SELECT id FROM ingredients WHERE name = '멸치액젓'), 'https://link.coupang.com/a/iPFrMnEQAS'),
    ((SELECT id FROM ingredients WHERE name = '새우젓'), 'https://link.coupang.com/a/iPFtHNXqxM'),
    ((SELECT id FROM ingredients WHERE name = '건다시마'), 'https://link.coupang.com/a/iPFy1zzJhA'),
    ((SELECT id FROM ingredients WHERE name = '마른미역'), 'https://link.coupang.com/a/iPFAXR5G4O'),
    ((SELECT id FROM ingredients WHERE name = '양상추'), 'https://link.coupang.com/a/iPFKf0HOYS'),
    ((SELECT id FROM ingredients WHERE name = '콩나물'), 'https://link.coupang.com/a/iPFLQn0rHo'),
    ((SELECT id FROM ingredients WHERE name = '양송이버섯'), 'https://link.coupang.com/a/iPFNaOT4WO'),
    ((SELECT id FROM ingredients WHERE name = '표고버섯'), 'https://link.coupang.com/a/iPFOoDvoXc'),
    ((SELECT id FROM ingredients WHERE name = '북어'), 'https://link.coupang.com/a/iPFQfi2pBk');
