-- 실패한 도구 호출의 가린 인자다. 칸의 뜻은 backend/docs/data-schema.md 의 execution_event 가 갖는다.
ALTER TABLE execution_event ADD COLUMN failed_arguments TEXT NULL COMMENT '실패한 TOOL_COMPLETED 줄의 도구 인자를 비밀값, 토큰 모양, 식별자, 개인 식별 값 형식을 가린 뒤 2000자로 자른 글. plugin 의 도구 기록이 채운다. 성공한 줄과 막힌 줄은 NULL. 대화를 지우면 비운다';
