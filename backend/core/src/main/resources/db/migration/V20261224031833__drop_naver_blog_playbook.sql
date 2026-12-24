-- 네이버 블로그 플러그인을 없앤 뒤 비서도 화면도 읽지 않는 공용 요령 naver-blog 다섯 파일을 지운다.
-- 관리자 화면에는 사이트를 지우는 기능이 없다. 화면에서 기억을 지울 때처럼 마지막 값을 memory_revision 에 DELETED 로 남긴다.
INSERT INTO memory_revision (memory_id, revision, change_type, scope, owner_user_id, group_id, collection, entry_type,
    document_key, status, title, content, retrieval, changed_by_user_id, reason, changed_at, data_key_id, summary)
SELECT id, revision, 'DELETED', scope, owner_user_id, group_id, collection, entry_type,
    document_key, status, title, content, retrieval, NULL, NULL, CURRENT_TIMESTAMP(6), data_key_id, summary
FROM memory
WHERE scope = 'SERVICE'
  AND collection = 'task-knowledge'
  AND document_key IN ('naver-blog--file--main', 'naver-blog--file--ref-access', 'naver-blog--file--ref-flow',
    'naver-blog--file--ref-blocks', 'naver-blog--file--ref-handoff');

DELETE FROM memory
WHERE scope = 'SERVICE'
  AND collection = 'task-knowledge'
  AND document_key IN ('naver-blog--file--main', 'naver-blog--file--ref-access', 'naver-blog--file--ref-flow',
    'naver-blog--file--ref-blocks', 'naver-blog--file--ref-handoff');
