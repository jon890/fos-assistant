-- 비서 답의 로그인이나 연결을 마친 뒤 서버가 사용자 메시지 없이 이어 간 답이 어느 답을 잇는지 적는다(docs/features/agent/multi-task-card/design.md 의 「비서의 먼저 로그인(PR4)」).
-- 칸의 뜻은 backend/docs/data-schema.md 의 「chat_message」 가 갖는다.
ALTER TABLE chat_message ADD COLUMN continues_message_id BIGINT NULL COMMENT '이어 가는 turn 의 답(ASSISTANT)이 잇는 앞 답의 메시지 번호. 화면이 두 답을 한 답으로 이어 그린다. 그 밖의 줄은 NULL';
