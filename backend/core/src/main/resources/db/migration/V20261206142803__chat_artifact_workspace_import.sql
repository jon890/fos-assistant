-- 작업 폴더에서 「내 파일」 로 가져온 보관 줄은 나온 대화가 없다(스펙 workspace REQ21, DECISION24).
-- 그 줄만 conversation_id 를 비운다. 대화 결과물 줄과 그 밖의 보관 줄은 지금처럼 대화 번호를 가진다.
ALTER TABLE chat_artifact MODIFY COLUMN conversation_id BIGINT NULL COMMENT '어느 대화의 폴더인가. 작업 폴더에서 가져온 보관 줄(vault_origin = IMPORT_WORKSPACE)만 비어 있다';
ALTER TABLE chat_artifact MODIFY COLUMN vault_origin VARCHAR(16) NULL COMMENT '보관 줄이 들어온 길. PUT 은 넣기 도구가 대화 폴더에서, PUT_WORKSPACE 는 넣기 도구가 실행 공간에서, IMPORT_WORKSPACE 는 사용자가 작업 폴더에서 가져왔다. NULL 이면 자동 보관이나 보관 단추다';
