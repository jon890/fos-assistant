-- 이미 있는 그룹 공개 에이전트에 셸, 파일, 코드 실행을 한 번 켜려고 기다리는 목록에 더한다(스펙 open-agent-tools REQ8, DECISION7).
-- 그룹 공개 에이전트는 이제 에이전트 전용 실행 공간(a<에이전트 번호>)에서 셸 계열을 쓴다. 사진 계열은 그룹 공개에서 켜지 못해 넣지 않는다.
-- 지금 기다리는 이름은 남기고, 없는 이름만 셸, 파일, 코드 실행 순서로 뒤에 붙인다.
-- 주인 없는 그룹 공개 에이전트도 넣는다. 이 파일은 한 번만 돌므로 그 뒤 공개 범위를 바꾸거나 주인이 끈 것을 다시 켜지 않는다.
-- 이름에 든 _ 를 LIKE 가 아무 글자로 읽지 않게 LOCATE 로 찾는다.
-- 사람이 저장한 것이 아니어서 updated_at 은 바꾸지 않는다.
UPDATE agent
   SET pending_default_toolsets = CONCAT_WS(',',
       NULLIF(pending_default_toolsets, ''),
       CASE WHEN LOCATE(',terminal,', CONCAT(',', COALESCE(pending_default_toolsets, ''), ',')) > 0 THEN NULL ELSE 'terminal' END,
       CASE WHEN LOCATE(',file,', CONCAT(',', COALESCE(pending_default_toolsets, ''), ',')) > 0 THEN NULL ELSE 'file' END,
       CASE WHEN LOCATE(',code_execution,', CONCAT(',', COALESCE(pending_default_toolsets, ''), ',')) > 0 THEN NULL ELSE 'code_execution' END)
 WHERE deleted_at IS NULL
   AND visibility = 'GROUP';
