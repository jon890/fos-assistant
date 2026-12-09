-- 브라우저 서비스의 열쇠 파일을 넘겨받고 뜬 컨테이너의 번호다. container_id 와 같을 때만 그 컨테이너가 지금 열쇠를 갖고 있다.
-- 뜻은 backend/docs/data-schema.md 의 「user_browser」 가, 설계는 docs/features/browser/browser-service/design.md 의 「열쇠」 가 갖는다. 새 테이블을 만들지 않는다.
ALTER TABLE user_browser ADD COLUMN service_container_id VARCHAR(80) NULL COMMENT '서비스 열쇠 파일을 넘긴 컨테이너 번호. 넘기지 않았으면 NULL';
