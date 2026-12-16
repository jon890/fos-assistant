-- 테스트 DB 는 엔티티로 스키마를 만든다. 기억의 가림 칸은 엔티티가 매핑하지 않아 생기지 않으므로 여기서 만든다.
-- 칸의 모양은 Flyway 기준 스냅샷의 V20261215081547__baseline_schema.sql 과 같다. 엔티티 저장이 옛 값으로 가림을 덮지 않게 전용 쿼리로만 읽고 쓴다.
ALTER TABLE memory ADD COLUMN profile_hold TEXT NULL;
