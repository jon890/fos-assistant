-- 브라우저를 지워도 사용자가 끈 값은 사용자 줄에 남는다.
ALTER TABLE app_user ADD COLUMN browser_agent_off_at DATETIME(6) NULL COMMENT '사용자가 비서의 브라우저 사용을 끈 시각';
