-- 사이트의 사실은 공용 playbook 하나만 갖고 개인 줄에는 고른 것만 남긴다(docs/features/memory/task-knowledge/spec.md 의 DECISION11).
-- 옛 개인 사이트 요령은 두 가지가 섞인 자유 본문이라 옮기지 않고 지운다. 되살릴 수 없다.
-- 문서 key 는 사이트 요령이 <사이트>--<절>, 주제 요령이 topic-<16자리> 다. 두 자식 테이블에는 외래 키가 없어 먼저 지운다.
-- 화면에서 이미 지운 요령은 memory 줄이 없고 이력과 저장 기록만 남아 있다. 이력은 제 칸으로 찾고, 저장 기록은 이력이 있을 때 그 번호로 먼저 지운다.
DELETE FROM memory_capture
 WHERE memory_id IN (
    SELECT id FROM memory
     WHERE scope = 'USER' AND collection = 'task-knowledge' AND document_key LIKE '%--%')
    OR memory_id IN (
    SELECT memory_id FROM memory_revision
     WHERE scope = 'USER' AND collection = 'task-knowledge' AND document_key LIKE '%--%');

DELETE FROM memory_revision
 WHERE scope = 'USER' AND collection = 'task-knowledge' AND document_key LIKE '%--%';

DELETE FROM memory
 WHERE scope = 'USER' AND collection = 'task-knowledge' AND document_key LIKE '%--%';
