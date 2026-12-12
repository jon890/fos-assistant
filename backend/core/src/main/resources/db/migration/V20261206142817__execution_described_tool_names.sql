-- 도구 설명 읽기(tool_describe)가 읽은 도구 이름이다. 칸의 뜻은 backend/docs/data-schema.md 의 execution_event 가 갖는다.
ALTER TABLE execution_event ADD COLUMN described_tool_names TEXT NULL COMMENT 'tool_describe 줄이 설명을 읽은 도구 이름의 JSON 배열 글(10개까지). plugin 의 도구 기록이 TOOL_COMPLETED 줄에 채운다. 그 밖의 줄과 기록이 오지 않은 줄은 NULL, 읽을 이름이 없던 기록은 빈 배열';
