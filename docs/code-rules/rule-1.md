# rule-1

시각은 주입한 Clock에서 얻고, auditing은 허용된 필드와 기존 Clock provider만 쓴다.

검사: [AUDITING_LISTENERS_AND_CLOCK](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [NO_DIRECT_INSTANT_NOW](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java)

시각을 주입받아야 테스트가 시각을 고정하고, 저장 시각의 자동 채움이 업무 시각이나 bulk 갱신 계약을 바꾸지 않는다.

- `Instant.now(Clock)`은 허용한다. 인자 없는 호출만 막는다.
- auditing은 CreatedAtEntity와 AuditedEntity의 순수 저장 시각만 채운다. 엔티티마다의 판정은 [JpaAuditingRules](../../backend/app/src/test/java/com/bifos/assistant/architecture/JpaAuditingRules.java)가, 판정 기준은 [ADR-20261016 / jpa-auditing-base](../../backend/docs/adr/ADR-20261016-jpa-auditing-base.md)가 갖는다.
- callback을 거치지 않는 JPQL/native bulk는 시각을 명시적으로 갱신한다. 실제 callback과 마이크로초 정밀도는 H2와 MySQL 저장 테스트가 함께 확인한다.
