-- 알림의 제목과 본문을 암호화한 데이터 key(ADR-20261008 / data-encryption). 옆 칸이 비어 있으면 두 칸은 평문이다.
-- 외래 키를 두지 않는다. 데이터 key 를 지워 본문을 읽지 못하게 하는 길을 막지 않는다.
-- 암호문은 평문 UTF-8 바이트의 약 4/3 에 44자쯤이 붙으므로 칸 길이를 늘린다. 평문 글자 수 상한(제목 200, 본문 500)은 애플리케이션이 지킨다.
ALTER TABLE notification MODIFY COLUMN title VARCHAR(1024) NOT NULL COMMENT '알림 제목. content_key_id 가 있으면 암호문';
ALTER TABLE notification MODIFY COLUMN body VARCHAR(2560) NOT NULL COMMENT '알림 본문. content_key_id 가 있으면 암호문. 빈 글도 암호화한다';
ALTER TABLE notification ADD COLUMN content_key_id BIGINT NULL COMMENT '제목과 본문 암호화에 쓴 사용자 데이터 key 번호. NULL 이면 두 칸은 평문';
