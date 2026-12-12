-- 아침 브리핑 줄의 서비스 지침과 웹 서비스 목록이다(docs/features/proactive/briefing-personalization/design.md 의 「저장」). 칸의 뜻은 backend/docs/data-schema.md 가 갖는다.
ALTER TABLE task ADD COLUMN briefing_items MEDIUMTEXT NULL COMMENT '아침 브리핑 줄의 서비스 지침과 웹 서비스 JSON 의 암호문. BRIEFING 줄만 쓰고 전용 UPDATE 로만 적는다';
ALTER TABLE task ADD COLUMN briefing_items_key_id BIGINT NULL COMMENT 'briefing_items 를 봉인한 사용자 데이터 key 번호. 비어 있으면 briefing_items 는 평문이다';
