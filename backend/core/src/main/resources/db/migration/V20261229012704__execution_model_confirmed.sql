ALTER TABLE agent_execution
    ADD COLUMN model_confirmed BOOLEAN NOT NULL DEFAULT FALSE COMMENT '실행 또는 세션 조회에서 실제 제공자와 모델을 함께 확인했는가';
