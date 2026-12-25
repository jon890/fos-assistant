-- 사용자마다 하나이던 브라우저를 맡은 일마다 하나로 나눈다. 한 줄이 다시 쓰는 자리 하나다.
-- 기존 줄은 0번 자리로 남기고 일에 배정하지 않는다. 0번의 프로필은 사용자가 모든 사이트에서 로그아웃하거나 사용자를 지울 때 지운다.
ALTER TABLE user_browser
    ADD COLUMN seat_no INT NOT NULL DEFAULT 0 COMMENT '사용자 안의 자리 번호다. 1부터 4까지가 일에 배정하는 자리이고, 0은 일마다 나누기 전에 쓰던 줄이다.';

ALTER TABLE user_browser
    ADD COLUMN work_key VARCHAR(80) DEFAULT NULL COMMENT '지금 이 자리를 쓰는 일의 키다. 빈 자리면 NULL이다.';

ALTER TABLE user_browser
    ADD COLUMN assigned_at DATETIME(6) DEFAULT NULL COMMENT '지금 일에 자리를 배정한 시각(UTC). 빈 자리면 NULL이다.';

ALTER TABLE user_browser
    ADD UNIQUE KEY uk_user_browser_seat (user_id, seat_no);

ALTER TABLE user_browser
    ADD UNIQUE KEY uk_user_browser_work (user_id, work_key);

ALTER TABLE user_browser
    DROP INDEX uk_user_browser_user;

ALTER TABLE user_browser
    DROP COLUMN human_held_at;

ALTER TABLE user_browser
    DROP COLUMN agent_control_at;

ALTER TABLE user_browser
    DROP COLUMN screen_passed_at;

ALTER TABLE user_browser
    MODIFY COLUMN profile_key CHAR(64) NOT NULL COMMENT '브라우저 프로필 디렉터리 키다. 일에 배정할 때마다 새로 만들어 배정 식별자를 겸한다.';

ALTER TABLE agent_execution
    ADD COLUMN browser_work_key VARCHAR(80) DEFAULT NULL COMMENT '앞 일의 브라우저를 이어 쓰는 실행이면 그 일의 키다. 자기 일의 브라우저를 쓰면 NULL이다.';

ALTER TABLE agent_execution
    ADD COLUMN browser_logins TEXT DEFAULT NULL COMMENT '이 실행 트리의 일이 사이트마다 자동 로그인을 어디까지 했는지다. 사이트의 등록 도메인, 단계, 시도 식별자만 두고 로그인 값은 넣지 않는다.';

ALTER TABLE agent_execution
    ADD KEY idx_agent_execution_browser_work (browser_work_key);

ALTER TABLE delegated_subtask
    ADD COLUMN browser_logins TEXT DEFAULT NULL COMMENT '이 하위 작업이 사이트마다 자동 로그인을 어디까지 했는지다. 내용은 agent_execution.browser_logins 와 같다.';
