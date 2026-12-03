-- 사이트의 로그인 방식이다(docs/features/browser/in-chat-login/design.md 의 「PR7 로그인 방식 저장」). 칸의 뜻은 backend/docs/data-schema.md 가 갖는다.
ALTER TABLE browser_saved_login
    ADD COLUMN login_method VARCHAR(1000) NULL COMMENT '그 사이트의 로그인 방식 JSON. 간편 로그인이면 고른 단추 글과 이름, 고를 때 보인 단추들이다. 비면 방식을 모른다. 값 없이 이것만 있는 줄도 있다';
