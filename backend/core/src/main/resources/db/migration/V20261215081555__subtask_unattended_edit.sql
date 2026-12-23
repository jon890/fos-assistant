-- 사람이 시작하지 않은 실행이 열린 일에 더하거나 다시 하게 한 하위 작업인지 적는다. 처음 맡긴 실행은 origin_execution_id 가 가리킨다.
ALTER TABLE delegated_subtask
    ADD COLUMN unattended_edit BOOLEAN NOT NULL DEFAULT FALSE COMMENT '사람이 시작하지 않은 실행이 이 줄을 더하거나 다시 하게 했는가. 한 번 참이면 되돌리지 않는다';
