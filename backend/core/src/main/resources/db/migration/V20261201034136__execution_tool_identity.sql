ALTER TABLE execution_event ADD COLUMN called_tool_name VARCHAR(128) NULL COMMENT '중계 도구 tool_call 이 실제로 부른 도구의 등록 이름. plugin 의 도구 기록이 TOOL_COMPLETED 줄에 채운다. 그 밖의 줄과 기록이 오지 않은 줄은 NULL';
ALTER TABLE execution_context_source ADD COLUMN tool_call_id VARCHAR(128) NULL COMMENT 'MEMORY_READ 줄을 남긴 memory_read 호출의 Hermes 도구 호출 id. 작업 과정의 그 도구 줄과 연결한다. 그 밖의 줄은 NULL';
