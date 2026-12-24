-- 사용자가 고른 화면의 테마 팩 이름을 적는 칸이다(docs/features/platform/ui-redesign/design.md 의 "저장 API(2단계)").
ALTER TABLE app_user
    ADD COLUMN theme_pack VARCHAR(32) NULL COMMENT '고른 화면의 테마 팩 이름. 소문자 영문, 숫자, 하이픈. 목록에 있는지는 웹이 확인한다. 비면 고른 적이 없다';
