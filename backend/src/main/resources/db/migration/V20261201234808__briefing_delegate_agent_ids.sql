ALTER TABLE proactive_check ADD COLUMN delegate_agent_ids JSON COMMENT '브리핑이 시작할 때 고른 맡길 에이전트 번호 배열. 이전 브리핑과 다른 계기는 NULL';
