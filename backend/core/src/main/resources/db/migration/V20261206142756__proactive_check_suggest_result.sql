-- 맡길 일 탭의 비서 제안(계기 TASK_SUGGEST)이 받은 카드 목록을 그 살펴보기 줄에 둔다. 다른 계기의 줄은 비어 있다.
-- 규칙은 docs/features/agent/task-catalog/design.md 의 「제안 결과 받기(PR3)」 가 갖는다.
ALTER TABLE proactive_check ADD COLUMN result_text TEXT NULL COMMENT '비서 제안의 카드 목록 JSON. 사용자 데이터 key 로 봉인한다. TASK_SUGGEST 계기만 채운다';
ALTER TABLE proactive_check ADD COLUMN result_key_id BIGINT NULL COMMENT 'result_text 를 봉인한 user_data_key 번호. KEK 가 없는 설치의 평문 줄은 비어 있다';
