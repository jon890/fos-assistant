-- 사람이 시작하지 않은 실행이 열린 일에 더하거나 다시 하게 했거나, 질문에 대신 답한 하위 작업인지 적는다. 다시 하거나 대신 답하면 뒤에 이어지는 줄에도 적는다.
-- 처음 맡긴 실행은 origin_execution_id 가 가리킨다.
ALTER TABLE delegated_subtask
    ADD COLUMN unattended_edit BOOLEAN NOT NULL DEFAULT FALSE COMMENT '사람이 시작하지 않은 실행이 이 줄을 더하거나 다시 하게 했거나, 이 줄의 질문에 대신 답했는가. 다시 하거나 대신 답하면 뒤에 이어지는 줄에도 적는다. 한 번 참이면 되돌리지 않는다';
