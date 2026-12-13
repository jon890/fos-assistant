-- 사용자마다 사이트별로 한 번만 보이는 안내를 app_user 의 JSON 컬럼으로 둔다. 새 테이블을 만들지 않는다(docs/features/browser/login-keep/design.md 「사이트마다 한 번의 기록」).
-- 컬럼의 뜻과 쓰는 규칙은 backend/docs/data-schema.md 의 「app_user」 가 갖는다.
ALTER TABLE app_user ADD COLUMN site_notices TEXT NULL COMMENT '사이트마다 한 번 보인 안내 JSON. keep 은 로그인 상태 유지를 켰다고 알린 등록 도메인, terms 는 약관 안내를 보인 등록 도메인. NULL 이면 보인 안내가 없다';
