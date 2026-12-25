-- 할 일의 "지금 하기" 로 보낼 시작 글을 예약 작업에 저장한다(docs/features/connectors/card-statement/design.md 의 "할 일에서 시작하기").
-- 테스트 서버가 쓰는 H2 는 한 문장에 ADD COLUMN 둘을 받지 못해 문장을 나눈다.
ALTER TABLE task
    ADD COLUMN start_text TEXT NULL COMMENT '이 작업의 발화가 처음 만든 할 일에 붙일 시작 글. key 칸이 있으면 암호문이다. 비면 붙이지 않는다';
ALTER TABLE task
    ADD COLUMN start_text_key_id BIGINT NULL COMMENT '시작 글을 암호화한 데이터 key 번호. 비면 시작 글은 평문이거나 없다';
