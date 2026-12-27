-- 자리를 받은 일을 적는다. 서버가 다시 뜬 뒤 그 일의 카드와 이어 갈 실행이 같은 브라우저로 돌아가게 한다.
ALTER TABLE user_browser
    ADD COLUMN work_key VARCHAR(80) DEFAULT NULL COMMENT '이 자리를 마지막으로 받은 일의 열쇠다. 받은 일이 없으면 NULL이다.';

ALTER TABLE user_browser
    ADD COLUMN assigned_at DATETIME(6) DEFAULT NULL COMMENT '그 일이 자리를 받은 시각(UTC). 받은 일이 없으면 NULL이다.';

ALTER TABLE user_browser
    ADD UNIQUE KEY uk_user_browser_work (user_id, work_key);
