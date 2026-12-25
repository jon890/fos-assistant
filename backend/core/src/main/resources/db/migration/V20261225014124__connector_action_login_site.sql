-- 로그인 카드가 어느 사이트의 로그인인지 적는 칸이다(docs/features/browser/login-card-reopen/design.md 의 "카드의 사이트").
ALTER TABLE connector_action
    ADD COLUMN login_site VARCHAR(253) NULL COMMENT '로그인 카드의 사이트(등록 도메인). 봉인한 인자에 사이트가 없는 카드만 쓴다. 비면 모른다';
