-- 대기 줄에서 합쳐 저장한 사용자 메시지의 글마다 경계다(docs/features/chat/instant-bubble/design.md). 칸의 뜻은 backend/docs/data-schema.md 가 갖는다.
ALTER TABLE chat_message
    ADD COLUMN sent_parts TEXT NULL COMMENT '대기 줄에서 합친 USER 행의 글마다 대기 번호, 길이, 보낸 시각 JSON. 보통 보내기와 다른 역할의 행은 비어 있다';
