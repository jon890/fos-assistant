ALTER TABLE agent_execution ADD COLUMN result_received_by_execution_id BIGINT NULL COMMENT '위임 결과를 도구로 받은 실행 번호';
