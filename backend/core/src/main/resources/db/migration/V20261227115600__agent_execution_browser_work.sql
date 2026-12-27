-- 카드 뒤에 이어 가는 답이 앞 일의 브라우저를 그대로 쓰게 한다. 이미 있는 줄은 비워 두고 자기 트리의 열쇠를 쓴다.
ALTER TABLE agent_execution
    ADD COLUMN browser_work_key VARCHAR(80) DEFAULT NULL COMMENT '앞 일의 브라우저를 이어 쓰는 실행이면 그 일의 열쇠다. 자기 일의 브라우저를 쓰면 NULL이다.';

ALTER TABLE agent_execution
    ADD KEY idx_agent_execution_browser_work (browser_work_key);
