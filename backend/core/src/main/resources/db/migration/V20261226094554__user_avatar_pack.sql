-- 사용자가 고른 비서 모습(아바타 팩)의 이름을 적는 칸이다(docs/features/chat/assistant-avatars/design.md 의 "저장").
ALTER TABLE app_user
    ADD COLUMN avatar_pack VARCHAR(32) NULL COMMENT '고른 비서 아바타 팩의 이름. 소문자 영문, 숫자, 하이픈. 목록에 있는지는 웹이 확인한다. 비면 고른 적이 없다';
