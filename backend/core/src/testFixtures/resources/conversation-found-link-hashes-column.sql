-- 테스트 DB 는 엔티티로 스키마를 만든다. 찾은 주소의 해시 칸은 엔티티가 매핑하지 않아 생기지 않으므로 여기서 만든다(ADR-20261121 / found-link-image-source).
-- 칸의 모양은 Flyway 기준 스냅샷의 V20261215081547__baseline_schema.sql 과 같다.
ALTER TABLE conversation ADD COLUMN found_link_hashes MEDIUMTEXT NULL;
