-- 그룹 기억의 주인 칸과 그 색인, 그룹 데이터 key 의 주인 칸을 지운다. 줄은 앞 파일이 지웠다.
-- 색인을 먼저 지운다. 칸만 지우면 MySQL 이 남은 칸으로 유일 색인을 줄여 서로 다른 사용자의 같은 문서 이름이 겹친다.
ALTER TABLE memory DROP INDEX uk_memory_group_document;
ALTER TABLE memory DROP INDEX idx_memory_group;
ALTER TABLE memory DROP COLUMN group_id;
ALTER TABLE memory MODIFY COLUMN scope varchar(20) NOT NULL COMMENT '소유 범위 USER 또는 SERVICE';
ALTER TABLE memory MODIFY COLUMN owner_user_id bigint DEFAULT NULL COMMENT 'USER 범위의 소유자 내부 식별자, SERVICE 범위면 NULL';

ALTER TABLE memory_revision DROP COLUMN group_id;
ALTER TABLE memory_revision MODIFY COLUMN scope varchar(20) NOT NULL COMMENT '해당 revision의 소유 범위 USER 또는 SERVICE';
ALTER TABLE memory_revision MODIFY COLUMN owner_user_id bigint DEFAULT NULL COMMENT 'USER 범위 소유자 내부 식별자, SERVICE 범위면 NULL';

ALTER TABLE user_data_key DROP CONSTRAINT ck_user_data_key_owner;
ALTER TABLE user_data_key DROP INDEX uk_user_data_key_group;
ALTER TABLE user_data_key DROP COLUMN group_id;
ALTER TABLE user_data_key MODIFY COLUMN user_id bigint NOT NULL COMMENT '데이터 key를 소유한 사용자 식별자이며 사용자마다 하나다.';
