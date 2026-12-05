-- 맡긴 일 카드에 보이는 작업 이름이다(docs/features/connectors/purchase-flow/design.md 의 「PR5 진행 표시」).
-- 맡긴 실행 줄에 agent_delegate 의 title 을 한 번만 적는다. 칸의 뜻은 backend/docs/data-schema.md 의 「agent_execution」 이 갖는다.
ALTER TABLE agent_execution ADD COLUMN task_title VARCHAR(1024) NULL COMMENT '맡긴 일 카드의 작업 이름(평문 30자 이하). task_title_key_id 가 있으면 암호문이다. 비어 있을 때만 한 번 적고, 없으면 NULL';
ALTER TABLE agent_execution ADD COLUMN task_title_key_id BIGINT NULL COMMENT 'task_title 암호화에 쓴 사용자 데이터 key 번호. NULL 이면 task_title 은 평문이거나 비어 있다';
