ALTER TABLE connector_action_execution
    ADD COLUMN confirm_finished_at DATETIME(6) NULL COMMENT '확정 단추 누르기가 끝난 시각. 비어 있으면 누르는 중이거나 끝을 적지 못했다';
