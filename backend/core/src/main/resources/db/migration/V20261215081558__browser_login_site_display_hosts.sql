ALTER TABLE browser_login_site_display
    ADD COLUMN name_host VARCHAR(253) COLLATE utf8mb4_bin NULL COMMENT '공개 이름을 대조한 로그인 문서의 호스트다.';

ALTER TABLE browser_login_site_display
    ADD COLUMN icon_host VARCHAR(253) COLLATE utf8mb4_bin NULL COMMENT '공개 파비콘을 대조한 로그인 문서의 호스트다.';
