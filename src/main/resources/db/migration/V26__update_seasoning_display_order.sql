-- 기본 재료의 설탕과 조미료 표시 순서 교체, 재료 식별자와 기준 정보 유지
-- 카테고리별 표시 순서 고유 제약이 행 단위로 즉시 검사되어 사용하지 않는 값으로 먼저 이동
UPDATE ingredients SET display_order = 100 WHERE name = '조미료';
UPDATE ingredients SET display_order = 3 WHERE name = '설탕';
UPDATE ingredients SET display_order = 4 WHERE name = '조미료';
