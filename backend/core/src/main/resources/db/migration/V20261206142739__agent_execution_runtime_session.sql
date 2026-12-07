ALTER TABLE agent_execution
    ADD COLUMN runtime_session_id VARCHAR(128) NULL COMMENT '맡긴 실행이 끝나며 반환한 이어 갈 session';
