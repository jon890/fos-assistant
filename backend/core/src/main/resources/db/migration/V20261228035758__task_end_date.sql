-- 되풀이하는 예약 작업을 정한 날까지만 돌린다. 이미 있는 작업은 끝이 없어 비워 둔다.
ALTER TABLE task
    ADD COLUMN end_date DATE NULL COMMENT '반복 일정을 끝내는 날(서비스 시간대). 그날의 마지막 시각까지 발화한다. 끝이 없거나 ONCE면 NULL';
