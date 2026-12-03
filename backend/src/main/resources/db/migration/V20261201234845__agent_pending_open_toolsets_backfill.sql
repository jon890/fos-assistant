-- 이미 있는 비공개 에이전트에 이번에 주인 등급으로 내려온 도구를 한 번 켜려고 기다리는 목록에 더한다(스펙 open-agent-tools REQ8).
-- 지금 기다리는 이름은 남기고, 없는 이름만 셸, 파일, 코드 실행, 그림 만들기, 동영상 만들기 순서로 뒤에 붙인다.
-- 그룹 공개 에이전트는 PR2 가 채운다. 이 파일은 한 번만 돌므로 주인이 끈 뒤의 배포와 재시작이 다시 켜지 않는다.
-- 이름에 든 _ 를 LIKE 가 아무 글자로 읽지 않게 LOCATE 로 찾는다.
-- 런타임이 Hermes 가 아닌 에이전트도 넣는다. Hermes profile 이 그대로 남아 되돌리면 그 profile 로 돈다.
-- 사람이 저장한 것이 아니어서 updated_at 은 바꾸지 않는다.
UPDATE agent
   SET pending_default_toolsets = CONCAT_WS(',',
       NULLIF(pending_default_toolsets, ''),
       CASE WHEN LOCATE(',terminal,', CONCAT(',', COALESCE(pending_default_toolsets, ''), ',')) > 0 THEN NULL ELSE 'terminal' END,
       CASE WHEN LOCATE(',file,', CONCAT(',', COALESCE(pending_default_toolsets, ''), ',')) > 0 THEN NULL ELSE 'file' END,
       CASE WHEN LOCATE(',code_execution,', CONCAT(',', COALESCE(pending_default_toolsets, ''), ',')) > 0 THEN NULL ELSE 'code_execution' END,
       CASE WHEN LOCATE(',image_gen,', CONCAT(',', COALESCE(pending_default_toolsets, ''), ',')) > 0 THEN NULL ELSE 'image_gen' END,
       CASE WHEN LOCATE(',video_gen,', CONCAT(',', COALESCE(pending_default_toolsets, ''), ',')) > 0 THEN NULL ELSE 'video_gen' END)
 WHERE deleted_at IS NULL
   AND visibility = 'PRIVATE'
   AND owner_user_id IS NOT NULL;
