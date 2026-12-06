ALTER TABLE agent_execution ADD COLUMN browser_wait_at DATETIME(6) NULL COMMENT '손자 이어 가기가 브라우저 차례를 기다리며 끝난 시각(UTC)';
