-- 할 일 판정이 기본 대화의 바로 앞 session 을 찾을 때 그 대화의 루트 실행을 시작 시각 내림차순으로 읽는다(follow-up-confirm-card 설계 「실행 나누기」).
-- 대화 번호로 시작하는 지금 색인((conversation_id), (conversation_id, result_delivered_at, status))은 시작 시각 정렬을 받지 못해,
-- 지우지 않는 기본 대화의 실행을 모두 읽고 정렬한다.
CREATE INDEX idx_agent_execution_conversation_started ON agent_execution (conversation_id, started_at);
