-- 한 사람이 브라우저를 여럿 둘 수 있게 줄마다 자리 번호를 둔다. 이미 있는 줄은 1번 자리가 되고, 로그인이 남은 프로필을 그대로 쓴다.
ALTER TABLE user_browser
    ADD COLUMN seat_no INT NOT NULL DEFAULT 1 COMMENT '사용자 안의 자리 번호다. 1부터 센다.';

ALTER TABLE user_browser
    ADD UNIQUE KEY uk_user_browser_seat (user_id, seat_no);

ALTER TABLE user_browser
    DROP INDEX uk_user_browser_user;

-- 아무도 읽지 않는 옛 칸이다. 사람이 쥔 화면은 열린 카드에서, 조작 스위치는 app_user 에서 읽는다.
ALTER TABLE user_browser
    DROP COLUMN human_held_at;

ALTER TABLE user_browser
    DROP COLUMN agent_control_at;

-- H2 는 표 설명을 바꾸는 문장을 받지 않아 MySQL 만 실행하는 주석으로 적는다. 버전 숫자가 없으면 Flyway 가 건너뛴다.
/*!80000 ALTER TABLE user_browser COMMENT = '자리마다 하나인 격리 브라우저의 실행 상태와 프로필 식별자다. 자리는 사용자와 자리 번호로 구별한다.' */;
