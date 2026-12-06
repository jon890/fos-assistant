ALTER TABLE memory ADD COLUMN service_document_key VARCHAR(128)
    GENERATED ALWAYS AS (CASE WHEN scope = 'SERVICE' THEN document_key ELSE NULL END)
    COMMENT '서비스 공용 문서의 유일 key. 개인과 그룹 항목 또는 문서 key 없는 줄은 NULL';
CREATE UNIQUE INDEX uk_memory_service_document ON memory (service_document_key);
