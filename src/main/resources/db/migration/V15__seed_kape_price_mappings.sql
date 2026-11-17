-- KAPE 가격을 조회할 재료 8종의 연결과 코드 조건
-- 재료명으로 ID를 조회하며 연결 대상 누락 시 NOT NULL 제약으로 실패
-- 가격 구분명은 응답 grdNm과 비교할 문자열, 구분없음도 그대로 저장
INSERT INTO price_mappings (
    ingredient_id, source,
    kape_judge_kind, kape_item_code, kape_grade_name
)
VALUES
    ((SELECT id FROM ingredients WHERE name = '돼지 앞다리살'),
     'KAPE', '4304', '25', '구분없음'),
    ((SELECT id FROM ingredients WHERE name = '삼겹살'),
     'KAPE', '4304', '27', '구분없음'),
    ((SELECT id FROM ingredients WHERE name = '돼지 목살'),
     'KAPE', '4304', '68', '구분없음'),
    ((SELECT id FROM ingredients WHERE name = '소고기(수입)'),
     'KAPE', '4401', '62', '미국산'),
    ((SELECT id FROM ingredients WHERE name = '삼겹살(수입)'),
     'KAPE', '4402', '27', '구분없음'),
    ((SELECT id FROM ingredients WHERE name = '닭고기'),
     'KAPE', '9901', '99', '구분없음'),
    ((SELECT id FROM ingredients WHERE name = '달걀'),
     'KAPE', '9903', '23', '일반란'),
    ((SELECT id FROM ingredients WHERE name = '우유'),
     'KAPE', '9908', '01', '구분없음');
