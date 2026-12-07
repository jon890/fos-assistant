-- 저장한 로그인을 끊고 브라우저 쿠키를 지우기 전까지 남기는 표시다.
ALTER TABLE browser_saved_login
    ADD COLUMN cookie_clear_pending BOOLEAN NOT NULL DEFAULT FALSE COMMENT '브라우저의 사이트 쿠키 삭제가 대기 중인가';
