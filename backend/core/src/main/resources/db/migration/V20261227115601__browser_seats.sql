-- 브라우저 한 줄을 일에 배정하는 자리로 바꾼다. 이미 있는 줄은 1번 자리가 되고, 로그인이 남은 프로필을 그대로 쓴다.
ALTER TABLE user_browser
    ADD COLUMN seat_no INT NOT NULL DEFAULT 1 COMMENT '사용자 안의 자리 번호다. 1부터 센다.';

ALTER TABLE user_browser
    ADD COLUMN work_key VARCHAR(80) DEFAULT NULL COMMENT '지금 이 자리를 쓰는 일의 열쇠다. 빈 자리면 NULL이다.';

ALTER TABLE user_browser
    ADD COLUMN assigned_at DATETIME(6) DEFAULT NULL COMMENT '지금 일에 자리를 배정한 시각(UTC). 빈 자리면 NULL이다.';

ALTER TABLE user_browser
    ADD UNIQUE KEY uk_user_browser_seat (user_id, seat_no);

ALTER TABLE user_browser
    ADD UNIQUE KEY uk_user_browser_work (user_id, work_key);

ALTER TABLE user_browser
    DROP INDEX uk_user_browser_user;

-- 아무도 읽지 않는 옛 칸이다. 사람이 쥔 화면은 열린 카드에서, 조작 스위치는 app_user 에서 읽는다.
ALTER TABLE user_browser
    DROP COLUMN human_held_at;

ALTER TABLE user_browser
    DROP COLUMN agent_control_at;
