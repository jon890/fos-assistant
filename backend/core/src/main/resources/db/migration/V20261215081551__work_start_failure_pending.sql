-- 실행을 하나도 시작하지 못한 일은 실행 기록에 전달 표시를 남길 수 없어 첫 줄에 둔다.
ALTER TABLE delegated_subtask
    ADD COLUMN start_failure_pending BOOLEAN NOT NULL DEFAULT FALSE COMMENT '실행 전 실패를 비서에게 전달할 차례인지 여부';
