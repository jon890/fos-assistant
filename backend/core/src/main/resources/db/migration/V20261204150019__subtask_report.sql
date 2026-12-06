-- 맡은 에이전트가 agent_report 로 남긴 마지막 보고와 비서가 붙인 일 이름이다(docs/features/agent/multi-task-card/spec.md 의 REQ11 부터 REQ13).
-- 두 글은 모델이 쓴 글이라 사용자 데이터 key 로 암호화한다. 칸의 뜻과 AAD 는 backend/docs/data-schema.md 의 「delegated_subtask」 가 갖는다.
ALTER TABLE delegated_subtask ADD COLUMN report_text TEXT NULL COMMENT '맡은 에이전트가 남긴 마지막 보고 JSON. 가린 뒤 암호화한다. 보고가 없거나 대화로 고쳐 다시 줄 서면 NULL';
ALTER TABLE delegated_subtask ADD COLUMN report_key_id BIGINT NULL COMMENT 'report_text 를 감싼 사용자 데이터 key. 평문이거나 보고가 없으면 NULL';
ALTER TABLE delegated_subtask ADD COLUMN work_title_text VARCHAR(1024) NULL COMMENT '비서가 agent_delegate_steps 의 title 로 붙인 일 이름. 같은 일의 줄마다 같은 값이고 text_key_id 로 감싼다. 없으면 NULL';
