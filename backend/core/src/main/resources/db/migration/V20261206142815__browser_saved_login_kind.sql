-- 저장한 로그인 줄에 종류와 간편인증 본인 정보의 암호문을 더한다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 본인 정보 저장」).
-- 같은 사이트에 로그인 줄과 간편인증 줄이 함께 있을 수 있어 유일 제약을 (user_id, kind, site) 로 바꾼다. 칸의 뜻은 backend/docs/data-schema.md 가 갖는다.
-- 새 유일 색인을 먼저 만든다. 옛 색인이 user_id 외래 키를 받치고 있어, 받칠 색인이 없으면 MySQL 이 옛 색인을 지우지 못한다.
ALTER TABLE browser_saved_login
    ADD COLUMN kind VARCHAR(16) NOT NULL DEFAULT 'LOGIN' COMMENT '줄의 종류. LOGIN 은 아이디와 비밀번호나 로그인 방식, SIMPLE_AUTH 는 간편인증 본인 정보';
ALTER TABLE browser_saved_login
    ADD COLUMN identity_sealed VARCHAR(4096) NULL COMMENT '간편인증 본인 정보 JSON 의 암호문. 주인의 데이터 key 와 AES-GCM. content_key_id 를 함께 쓴다. LOGIN 줄과 지운 줄은 비어 있다';
CREATE UNIQUE INDEX uk_browser_saved_login_user_kind_site ON browser_saved_login (user_id, kind, site);
ALTER TABLE browser_saved_login DROP INDEX uk_browser_saved_login_user_site;
