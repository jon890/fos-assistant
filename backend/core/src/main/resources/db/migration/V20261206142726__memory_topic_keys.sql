-- 모든 주제 문서가 key 를 갖게 한다. key 없는 개인 범위의 받아들인 기억 항목에 memory-<번호> 를 넣는다.
-- 같은 주인과 collection 에 그 key 가 이미 있으면 건너뛰고, 그 줄은 다음에 고칠 때 꼬리를 붙인 key 를 받는다.
-- 규칙은 docs/features/memory/memory-capture-rules/design.md 의 「주제 문서 한 꼴(PR2)」 이 갖는다.
-- MySQL 은 고치는 테이블을 같은 문장의 하위 질의로 읽지 못하므로 겹침 검사를 파생 테이블로 감싼다.
UPDATE memory
SET document_key = CONCAT('memory-', id)
WHERE scope = 'USER'
  AND status = 'ACCEPTED'
  AND entry_type = 'MEMORY'
  AND document_key IS NULL
  AND superseded_by_memory_id IS NULL
  AND NOT EXISTS (
    SELECT 1
    FROM (
      SELECT owner_user_id, collection, document_key
      FROM memory
      WHERE document_key LIKE 'memory-%'
    ) taken
    WHERE taken.owner_user_id = memory.owner_user_id
      AND taken.collection = memory.collection
      AND taken.document_key = CONCAT('memory-', memory.id)
  );
