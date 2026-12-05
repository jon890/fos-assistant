-- 맡은 실행이 사람에게 올린 질문 카드와 그 답이다(docs/features/agent/delegated-ask/design.md 의 「질문의 저장」).
-- 물은 실행 하나에 질문 하나라 실행 줄의 칸으로 둔다. 칸의 뜻은 backend/docs/data-schema.md 의 「agent_execution」 이 갖는다.
ALTER TABLE agent_execution ADD COLUMN ask_text MEDIUMTEXT NULL COMMENT '질문과 답의 JSON 글. ask_key_id 가 있으면 암호문이다. 질문을 올리지 않은 실행이거나 대화 purge 로 지웠으면 NULL';
ALTER TABLE agent_execution ADD COLUMN ask_key_id BIGINT NULL COMMENT 'ask_text 암호화에 쓴 사용자 데이터 key 번호. NULL 이면 ask_text 는 평문이거나 비어 있다';
ALTER TABLE agent_execution ADD COLUMN asked_at DATETIME(6) NULL COMMENT '질문을 올린 시각. 비어 있을 때만 한 번 적는다';
ALTER TABLE agent_execution ADD COLUMN ask_notified_at DATETIME(6) NULL COMMENT '질문 알림을 만든 시각. 미룬 알림은 비어 있다가 낼 때 적는다';
ALTER TABLE agent_execution ADD COLUMN ask_answered_at DATETIME(6) NULL COMMENT '답을 저장한 시각. 비어 있을 때만 ask_text 와 함께 한 번 적는다';
