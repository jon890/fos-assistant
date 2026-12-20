ALTER TABLE delegated_subtask
    ADD COLUMN start_failure_receiver_id BIGINT NULL COMMENT '실행 전 실패를 기다리다 도구 응답으로 받은 실행 번호';
