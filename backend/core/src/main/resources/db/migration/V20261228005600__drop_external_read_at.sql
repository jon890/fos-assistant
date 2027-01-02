-- 외부 화면을 먼저 읽은 질문도 구매로 등록한다. 첫 외부 읽기 시각을 더 쓰지 않아 칸을 지운다.
ALTER TABLE agent_execution DROP COLUMN external_read_at;
