ALTER TABLE memory ADD COLUMN last_used_on DATE NULL COMMENT '개인 요령을 마지막으로 써서 일을 끝낸 날짜';
ALTER TABLE memory ADD COLUMN failure_count INT NOT NULL DEFAULT 0 COMMENT '같은 요령을 읽고 이어서 실패한 횟수';
