-- 봉인한 글은 JSON 이 아니라 글 칸에 둔다. 사실을 상한까지 채운 보고의 암호문이 TEXT 를 넘을 수 있어 MEDIUMTEXT 다.
ALTER TABLE proactive_check
    MODIFY COLUMN report_json MEDIUMTEXT NULL COMMENT 'Control Plane이 검증해 저장한 요약 보고 JSON. report_key_id 가 있으면 암호문이다. 보고가 없거나 사용자가 대화를 지웠으면 NULL이다.';
ALTER TABLE proactive_check
    ADD COLUMN report_key_id BIGINT NULL COMMENT 'report_json 을 봉인한 user_data_key 번호. KEK 가 없는 설치의 평문 줄은 비어 있다';
