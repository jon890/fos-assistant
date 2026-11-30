-- 테스트 DB 는 엔티티로 스키마를 만든다. 실행 기록의 토큰 출처 칸은 엔티티가 매핑하지 않아 생기지 않으므로 여기서 만든다.
-- 칸의 모양은 Flyway 의 V20261105074451__execution_token_source.sql 과 같다.
ALTER TABLE agent_execution ADD COLUMN token_source VARCHAR(20) NULL;
