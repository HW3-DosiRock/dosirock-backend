-- 서비스에서 제공하지 않는 가격 이력의 원산지 설명 컬럼 삭제
-- 초기 데이터와 aT 수집 모두 값을 넣지 않아 저장된 값은 NULL만 존재
ALTER TABLE price_histories
    DROP COLUMN origin_label;
