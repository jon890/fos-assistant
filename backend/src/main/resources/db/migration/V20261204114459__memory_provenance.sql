-- 기억과 지식 문서를 어디서 알았는지의 표시다(ADR-20261204 / memory-auto-save).
-- 바깥 글을 읽은 대화나 사람의 질문 없는 실행에서 저장하거나 고친 줄에 붙고, 실행에는 넣지 않는다.
-- 모양은 {"version":1,"marks":[{"kind","conversationId","executionId","at"}]} 이고 비어 있으면 NULL 이다.
ALTER TABLE memory ADD COLUMN provenance JSON NULL;
