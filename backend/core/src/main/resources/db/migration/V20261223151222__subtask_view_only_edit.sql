-- 바깥 서비스를 보기만 하는 실행이 하위 작업을 더하거나 다시 하게 했거나, 질문에 대신 답했는지 적는다.
-- unattended_edit 와 나눈다. 사용자가 단추로 연 살펴보기에서 이어 간 답은 그 칸이 참이어도 보기만 하는 실행이 아니다.
ALTER TABLE delegated_subtask
    ADD COLUMN view_only_edit BOOLEAN NOT NULL DEFAULT FALSE COMMENT '바깥 서비스를 보기만 하는 실행이 이 줄을 더하거나 다시 하게 했거나, 이 줄의 질문에 대신 답했는가. 다시 하거나 대신 답하면 뒤에 이어지는 줄에도 적는다. 한 번 참이면 되돌리지 않는다';
