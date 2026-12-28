ALTER TABLE agent_connector_binding
    ADD COLUMN origin VARCHAR(16) NOT NULL DEFAULT 'MANUAL' COMMENT '동반 선언으로 자동 설치한 바인딩인지 구분한다.';

CREATE TABLE detached_companion (
    connection_id BIGINT NOT NULL COMMENT '사용자가 직접 뗀 연결의 번호다.',
    agent_id BIGINT NOT NULL COMMENT '그 연결을 직접 뗀 에이전트의 번호다.',
    PRIMARY KEY (connection_id, agent_id),
    KEY idx_detached_companion_agent (agent_id),
    CONSTRAINT fk_detached_companion_connection FOREIGN KEY (connection_id)
        REFERENCES connector_connection (id) ON DELETE CASCADE,
    CONSTRAINT fk_detached_companion_agent FOREIGN KEY (agent_id)
        REFERENCES agent (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci
    COMMENT = '사용자가 직접 뗀 동반 연결을 자동으로 다시 붙이지 않도록 기억한다.';
