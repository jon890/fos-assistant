-- 「내 파일」 을 만든 에이전트별로 골라 보려고 만든 에이전트를 적는다(docs/features/agent/workspace/spec.md 의 REQ28).
-- 칸을 더하기만 한다. 이미 있는 줄은 비어 있고 추측으로 채우지 않는다.
ALTER TABLE chat_artifact
    ADD COLUMN agent_id BIGINT NULL COMMENT '파일을 만든 에이전트 번호. 에이전트가 지워져도 남아 외래 키를 두지 않는다. 만든 에이전트를 모르면 NULL';
