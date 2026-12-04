-- 사 달라고 맡긴 구매 일 하나의 판정이다(docs/features/memory/task-knowledge/design.md 의 「구매 일 판정(PR1)」).
-- 일의 첫 turn 루트 실행 줄에 판정 작업이 한 번만 적는다. 칸의 뜻은 backend/docs/data-schema.md 의 「agent_execution」 이 갖는다.
ALTER TABLE agent_execution
    ADD COLUMN task_outcome VARCHAR(1024) NULL COMMENT '구매 일 판정 JSON 글. 판정 작업이 비어 있을 때만 한 번 적는다. NULL 이면 판정하지 않았거나 구매 일의 첫 turn 이 아니다';

ALTER TABLE agent_execution
    ADD COLUMN task_ended_at DATETIME(6) NULL COMMENT '판정한 구매 일이 끝난 시각. task_outcome 과 함께 적고 주별 집계가 이 칸으로 찾는다';

CREATE INDEX idx_agent_execution_task_ended ON agent_execution (task_ended_at);

-- 판정 작업이 매시간 찾는 기간의 구매 승인 줄을 읽는다. 승인 줄 전체를 훑지 않게 한다.
CREATE INDEX idx_connector_action_risk_created ON connector_action (risk, created_at);
