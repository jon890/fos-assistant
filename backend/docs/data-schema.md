# 저장 모델

Control Plane 의 표에서 칸 이름과 타입으로 알 수 없는 칸의 뜻을 갖는다. 표는 주제별로 아래 절에 나눠 적는다.
MySQL 에 둔다. 운영과 CI 의 MySQL 버전은 `scripts/checks/check-mysql-migration.ts` 의 이미지가 갖는다. 표와 칸, 타입, 색인(index)은 마이그레이션 `backend/core/src/main/resources/db/migration/` 이 소유하고, 상태 값은 엔티티의 enum 이 갖는다.
2026-12-15 까지의 칸은 그 폴더의 기준 스냅샷 스키마 파일에 있다. 이 문서가 그 전 버전 번호(`V20261102074312` 처럼)로 적은 옛 마이그레이션은 기준 스냅샷으로 합쳐 지운 파일이라 git 이력에만 있다. 찾는 커밋은 [ADR-20261216 / migration-baseline](adr/ADR-20261216-migration-baseline.md) 이 적는다.
이 문서는 비었을 때의 뜻, 유일 제약과 FK 를 두거나 두지 않는 까닭, 지울 때 함께 지워지는 것처럼 코드만으로 알 수 없는 것만 적는다.

비밀값은 어느 표에도 넣지 않는다. 어디에 두는지는 [`docs/code-architecture.md`](../../docs/code-architecture.md) 의 「비밀값을 두는 곳」 이 갖는다.

## 관리 원칙

### 테이블을 추가하는 기준

사용자, 그룹, 에이전트에 1:1로 붙는 단순한 값은 `app_user`, `agent` 같은 본체의 컬럼에 둔다.
동의, 기본값, 스위치, 현재 설정을 따로 나누면 같은 수명의 값을 읽고 바꾸는 데 조인과 별도 저장 흐름이 늘어난다.
새 테이블은 본체와 1:N 관계이거나, 바뀌지 않아야 하는 감사 기록이거나, 본체와 수명이 다를 때만 만든다.
예를 들어 사용자당 참/거짓 하나인 값은 `app_user` 컬럼에 둔다.
`server_secret` 은 사용자, 그룹, 에이전트 어디에도 속하지 않는 서버 비밀값이라 예외로 더했다(서버 비밀값 스펙 DECISION5, 사용자 2026-11-20).
이런 컬럼은 전용 `UPDATE`로 바꾸고 일반 엔티티 저장에서 제외해, 먼저 읽어 둔 엔티티가 나중에 저장될 때 옛 값으로 덮지 않게 한다.

**예외: 웹 푸시 기기는 사용자와 1:N 이지만 `app_user.push_devices` 의 JSON 컬럼에 둔다.** 사용자가 새 테이블 대신 고른 것이다(2026-11-20). 사용자가 몇 명뿐이라 다른 사용자 줄에서 같은 주소를 `LIKE` 로 찾아도 몇 줄이고, 같은 주소가 두 사용자에게 남지 않는 것은 DB 의 유일 제약 대신 서버 안의 등록 잠금이 지킨다(서버 한 대 전제). 근거와 버린 대안은 [ADR-20261120 / web-push](../../docs/adr/ADR-20261120-web-push.md) 가 갖는다.

개인 구독 토큰 항목도 같은 까닭으로 `app_user.provider_credentials` 의 JSON 컬럼에 둔다. 사용자 하나와 provider 선언 몇 개의 관계이고 사용자 정리가 사용자 줄과 함께 지운다([Claude 구독 설계](../../docs/features/admin/claude-subscription/design.md) DECISION2).

사이트마다 한 번 보인 안내도 같은 까닭으로 `app_user.site_notices` 의 JSON 컬럼에 둔다. 사용자 하나에 사이트 몇십 개뿐이고 사용자와 수명이 같으며 SQL 로 안을 찾지 않는다([로그인 상태 오래 유지하기 설계](../../docs/features/browser/login-keep/design.md) 의 "사이트마다 한 번의 기록").

맡은 구매가 사이트마다 이른 단계도 같은 까닭으로 `app_user.purchase_reach` 의 JSON 컬럼에 둔다([구매 단계 기록 설계](../../docs/features/connectors/purchase-site-reach/design.md) DECISION1).

공통 지침의 절별 최근 20 버전 이력도 절과 1:N 이지만 `group_setting` 의 절별 줄(`INSTRUCTION.<열쇠>`) JSON 에 둔다. 버전 수가 20개로 묶여 줄이 끝없이 늘지 않고, 테이블을 늘리지 않는다는 결정(2026-11-01)을 따랐다([공통 지침 설계](../../docs/features/admin/shared-instructions/design.md) DECISION1).

아침 브리핑이 짚은 멈춘 일도 브리핑 줄과 1:N 이지만 `proactive_check.resume_items` 의 JSON 컬럼에 둔다. 답을 남긴 브리핑만 짚은 것으로 친다는 규칙이 브리핑 줄의 끝 저장과 한 번에 맞고, 항목은 결과 블록 상한(50)으로 묶인다([어제 멈춘 일 설계](../../docs/features/proactive/resume-yesterday/design.md) DECISION1).

아침 브리핑의 서비스 지침과 웹 서비스 목록도 사용자와 1:N 이지만 `task.briefing_items` 의 봉인 JSON 컬럼에 둔다. 브리핑 줄과 수명이 같아 사용자 정리가 함께 지우고, 사용자마다 몇 개뿐이며 SQL 로 안을 찾을 일이 없다([브리핑 맞춤 지침 설계](../../docs/features/proactive/briefing-personalization/design.md) DECISION1).

### 마이그레이션 작성 규칙

H2 로 도는 검사를 모두 통과해도 운영 MySQL 에서 실패할 수 있어 아래 규칙을 둔다.

#### 새 버전은 UTC 작성 시각으로 정한다

새 마이그레이션은 UTC 작성 시각으로 `V<YYYYMMDDHHMMSS>__<설명>.sql` 을 만든다. 작성 시각은 `date -u +%Y%m%d%H%M%S` 로 얻는다.
이미 main 에 있는 숫자 버전은 그대로 두며, 합칠 때 다음 숫자로 옮기지 않는다.
같은 시각이 겹치면 아직 적용하지 않은 새 파일의 시각을 다시 정한다.
`orch queue reserve` 로 예약해 받은 번호도 맞는 버전이다. 예약한 시각이 작성 시각보다 앞서도 다시 정하지 않는다. 리뷰는 예약 번호를 작성 시각과 어긋난다고 지적하지 않는다.
운영과 테스트는 `spring.flyway.out-of-order=true` 로 낮은 시각 버전이 나중에 머지되어도 적용한다.
서로 의존하는 마이그레이션은 한 PR 에 두고, 의존하는 파일의 시각을 더 크게 정한다. 다른 PR 의 미적용 스키마에 기대는 SQL 은 만들지 않는다.
적용된 파일을 고치지 않는 규칙은 [rule-50](../../docs/code-rules/rule-50.md) 이 갖는다.
검사는 `node scripts/checks/check-migration-versions.mjs [기준 ref]` 가 하고, 무엇을 어느 기준과 비교하는지는 그 스크립트와 CI 가 갖는다. 결정 근거는 [ADR-20261007 / numbering-scheme](../../docs/adr/ADR-20261007-numbering-scheme.md) 에 있다.

#### 기준 스냅샷

옛 마이그레이션 전체를 기준 스냅샷 두 파일로 합쳤다. 결정과 운영 순서는 [ADR-20261216 / migration-baseline](adr/ADR-20261216-migration-baseline.md) 이 갖는다.

- 스냅샷은 `db/migration/` 의 `V20261215081547__baseline_schema.sql`(스키마, DDL)과 `V20261215081548__baseline_playbooks.sql`(공용 playbook 줄, DML)이다. 빈 DB 는 이 두 파일부터 돈다.
- 운영 설정은 `spring.flyway.baseline-on-migrate: true` 와 `baseline-version` 이다. 이력 테이블이 없는데 테이블이 있는 DB(이력 테이블을 옮긴 운영 DB)에는 그 버전의 기준 줄을 만들고 그보다 큰 마이그레이션만 돌린다. 빈 DB 에는 쓰이지 않는다.
- **새 마이그레이션의 버전은 기준 버전보다 커야 한다.** 기준 버전은 스냅샷 데이터 파일의 버전과 `baseline-version` 가운데 큰 쪽이다. 그 이하의 새 파일은 운영에서 기준 아래라 돌지 않아 새 설치와 갈린다. `check-migration-versions.mjs` 가 거절하고, 그 이하로 예약해 둔 번호는 다시 예약한다.
- 스냅샷은 적용된 마이그레이션처럼 고치지 않는다. `migration-immutable.test.ts` 가 잠근다.
- `BaselineSnapshotTest` 가 H2 에서, `BaselineSnapshotMysqlTest` 가 실제 MySQL 에서 새 설치와 운영 이력을 새로 시작하는 순서를 본다. `BaselineFlywayBehaviorTest` 가 되돌리기까지 포함한 Flyway 판정을 작은 파일로 본다.

#### DDL 과 DML 을 한 파일에 섞지 않는다

MySQL 의 DDL 은 되돌려지지 않는다.
`ALTER TABLE` 뒤의 `INSERT` 가 실패하면 칸은 더해진 채 남고 Flyway 에는 실패한 줄이 남아, 이전 버전의 애플리케이션도 뜨지 못한다.
칸과 표와 색인을 바꾸는 파일과 줄을 넣고 고치는 파일을 나눈다. `V56__subagent_usage_ledger.sql` 과 `V57__subagent_usage_backfill.sql` 이 본보기다.
기준 스냅샷도 스키마 파일과 공용 playbook 파일을 나눈다.
나누면 DML 이 실패해도 앞의 DDL 파일은 성공한 것으로 남아, 실패한 줄 하나만 고쳐 다시 올릴 수 있다.

#### 모든 표의 정렬 규칙은 `utf8mb4_0900_ai_ci` 하나다

**문자열 칸은 모두 `utf8mb4_0900_ai_ci` 다.** Flyway 가 스스로 만드는 `flyway_schema_history` 만 예외다.
운영 서버의 기본 정렬 규칙은 `utf8mb4_unicode_ci` 라, `CREATE TABLE` 에 정렬 규칙을 적지 않은 표는 서버 기본값을 따른다.
두 정렬 규칙의 칸을 `=`, `<>`, `IN`, 조인 조건으로 비교하면 MySQL 이 오류 1267 로 거절한다. 줄이 하나도 없어도 거절한다.
정렬 규칙을 적지 않고 만든 옛 표는 V58 부터 V65 까지가 맞췄다.

- **새 표에는 `ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci` 를 적는다.** 검사는 `test/repo/migration-collation.test.ts` 와 실제 MySQL 의 `MysqlMigrationTest` 가 한다
- 문자열 비교는 대소문자와 악센트를 구분하지 않고 끝의 공백은 구분한다. 구분해야 하는 식별자 비교는 양쪽을 `CAST(... AS BINARY)` 로 감싼다
- `COLLATE` 구절로 비교식의 정렬 규칙을 바꾸지 않는다. H2 가 받지 않아 H2 로 도는 검사가 실패한다
- 숫자 키로 조인할 수 있으면 문자열 비교를 쓰지 않는다
- 정렬 규칙을 바꾸는 마이그레이션은 **표마다 파일을 나눈다.** `CONVERT TO` 는 표를 다시 만드는 DDL 이고 되돌려지지 않는다. 나누면 실패한 표 하나만 옛 정렬 규칙으로 남는다
- **유일 색인이 걸린 문자열 칸은 새 정렬 규칙에서 같아지는 값이 있는지 운영에서 먼저 센다.** 그런 줄이 있으면 그 표의 문장이 오류 1062 로 실패한다. 세는 방법은 운영 저장소가 갖는다. 다시 만드는 동안 그 표에 쓰기가 막힌다

#### 테이블과 컬럼에 한국어 COMMENT를 단다

새 테이블과 컬럼에는 뜻을 설명하는 한국어 `COMMENT`를 함께 단다.
단위, 암호문과 해시 여부, `NULL`의 뜻, 저장하는 enum 값의 뜻을 먼저 적는다.
운영 환경의 값과 비밀값을 COMMENT에 넣지 않는다.
이미 적용된 설명을 고칠 때도 새 마이그레이션을 만든다.

기존 스키마의 설명은 기준 스냅샷의 `CREATE TABLE` 에 들어 있다.
운영과 CI 의 MySQL 에서는 CHECK 제약이 참조하는 컬럼의 COMMENT 변경도 `INPLACE`를 거절할 수 있다.
알고리즘은 MySQL이 고르며 `COPY`로 처리하는 테이블은 데이터를 복사하는 동안 쓰기가 막힌다.
운영 반영 전에 테이블별 행 수와 장기 트랜잭션을 확인한다.

`MysqlMigrationTest`는 Flyway 적용 뒤 `INFORMATION_SCHEMA`에서 설명 누락을 검사한다.
Flyway가 관리하는 `flyway_schema_history`만 제외하며 새 테이블과 컬럼도 자동으로 검사한다.
적용 전후 컬럼 정의와 데이터를 보던 `SchemaCommentsMigrationTest`는 운영 적용 뒤 아래 「실제 MySQL 검사를 통과해야 한다」 의 규칙대로 지웠다.

#### 실제 MySQL 검사를 통과해야 한다

```bash
# cwd: 저장소 root
node scripts/checks/check-mysql-migration.ts
```

Docker 로 일회용 MySQL 을 운영과 같은 버전으로 `--collation-server=utf8mb4_unicode_ci` 로 띄우고 `@Tag("mysql")` 이 붙은 검사를 모두 돌린다. CI 의 `backend-tests` 의 `mysql` 갈래도 이 스크립트를 돌린다.
저장소 쿼리 검사는 [rule-50](../../docs/code-rules/rule-50.md)이 갖는다.
**H2 에서 도는 검사를 MySQL 에서 되풀이하지 않는다.** MySQL 은 행 잠금, 정렬 규칙, 마이그레이션 DDL 처럼 H2 와 다르게 동작하는 것만 본다.
그런 H2 검사만 `@MysqlCase` 로 표시하고, 근거와 이유 목록은 [ADR-20261007 / test-context-base](adr/ADR-20261007-test-context-base.md) 의 「MySQL 검사」 가 갖는다.
**줄을 넣거나 고치는 마이그레이션을 쓰면 그 검사를 실제 MySQL 에서도 돌린다.**
H2 용 `*MigrationTest` 가 데이터베이스를 만드는 메서드를 열어 두고, `mysql` 태그를 단 하위 클래스가 `MysqlTestDatabase` 로 바꿔 끼운다. 하위 클래스는 `createDatabase()` 하나만 덮어쓴다. 같은 모양의 스키마 검사 `MediaObservationSchemaMysqlTest` 를 본보기로 본다.

**운영에 적용된 지 14일이 지난 마이그레이션의 데이터 검사는 지운다.**
적용된 파일은 `test/repo/migration-immutable.test.ts` 와 Flyway checksum 이 바뀌지 않게 막는다. 그 파일의 데이터 변환은 운영에서 이미 한 번 돌았고, 새로 설치하는 DB 에는 옮길 줄이 없다. 이 검사가 새로 잡는 것은 H2, MySQL, Flyway 버전을 올렸을 때의 동작 차이뿐이라 오래 둘 값이 작다.

- 지우는 기준은 **운영 적용 뒤 14일**이다. 기준 버전은 운영 저장소의 Flyway 적용 기록에서 읽는다. 적용 시각이 14일 전보다 앞선 마지막 버전이 기준 버전이고, 그 버전 이하 마이그레이션의 `*MigrationTest` 와 `*MysqlMigrationTest` 가 지울 대상이다. 버전 칸은 문자열이라 옛 정수 버전(`V9`, `V54`)과 날짜 버전을 숫자로 비교한다
- 전체 마이그레이션을 적용한 뒤 스키마를 보는 검사는, 그 검사가 보는 칸이나 제약을 만든 마이그레이션까지 모두 기준 버전 이하일 때만 지운다. 이름의 마이그레이션이 기준 이하여도 뒤 마이그레이션이 만든 칸을 보면 남긴다
- 지우는 PR 에는 기준 버전과 지운 목록을 적는다. 이 저장소는 운영 적용 기록을 볼 수 없으므로 기준 버전은 운영 저장소를 맡은 쪽이 읽어 알려 준다
- 후보는 `scripts/checks/migration-test-prune.ts` 가 마이그레이션 버전의 날짜(번호를 받은 날이라 머지 날짜와 가깝다)로 뽑는다. CI 의 `backend-mysql` job 이 후보를 경고로 알리고 실패시키지 않는다. 버전 날짜는 운영 적용 날짜가 아니므로 경고가 떠도 바로 지우지 않는다. 지우는 PR 에서 코디네이터가 운영 Flyway 적용 기록과 대조해 기준 버전을 정하고, 기준보다 늦은 후보는 남긴다
- 오래돼도 지우지 않을 검사는 파일에 `// migration-test-prune: keep <까닭>` 줄을 두어 후보에서 뺀다. 그 클래스를 상속한 클래스도 빠진다. 이 표시는 아래 「지우지 않는 것」 에 든 검사에만 붙인다. 옛 버전까지 올린 뒤 줄을 넣는 데이터 검사에는 붙이지 않는다. 지금 스키마의 제약을 보려면 전체 마이그레이션 뒤에 줄을 넣는 스키마 검사(`MediaObservationSchemaTest` 처럼)로 쓰면 버전을 적지 않아 후보가 되지 않는다
- 다른 검사가 그 클래스를 상속하거나 도우미, fixture 를 쓰면 지우지 않고 PR 에 적는다. MySQL 하위 클래스와 그 H2 부모는 함께 지운다
- **지우지 않는 것.** 스키마와 정렬 규칙을 대조하는 `MysqlMigrationTest` 와 기준 스냅샷의 `BaselineSnapshotTest` 는 마이그레이션이 얼마나 오래됐는지와 상관없이 지금 스키마와 운영 MySQL 설정의 차이를 잡는다. 장애나 리뷰 지적에서 생긴 검사도 그 교훈이 이 검사들이나 이 절의 규칙으로 일반화돼 있을 때만 지운다

### 본문 칸과 운영 조회

사용자가 쓴 글이나 모델이 만든 글을 담는 칸이다. 저장 시 암호화의 대상이고, 운영 조회 계정이 읽지 않는 칸이다.
근거는 [ADR-20261008 / data-encryption](adr/ADR-20261008-data-encryption.md) 에 있다.

| 표 | 칸 | 암호화 |
| --- | --- | --- |
| `chat_message` | `content` | 함. 옆 칸 `content_key_id`. 이 결정 앞의 줄은 평문이고 옛 줄 배치가 암호화한다 |
| `media_observation` | `body` | 함. 옆 칸 `body_key_id`. 신규 저장은 암호화 필수이며 null-key 본문은 호환 읽기만 허용한다 |
| `conversation` | `title` | 함. 옆 칸 `title_key_id`. 빈 제목은 평문 빈 글이고 옆 칸이 비어 있다. 이 결정 앞의 줄과 KEK 가 없는 설치의 줄은 평문이다. 앞의 것은 옛 줄 배치가 암호화한다 |
| `conversation` | `pending_messages` | 아직 |
| `server_secret` | `sealed_value` | 함. 데이터 key 없이 KEK 로 바로 감싼다. 값이 비면 NULL 이다([ADR-20261120 / server-secret](../../docs/adr/ADR-20261120-server-secret.md)) |
| `agent_execution` | `output_text` | 함. 옆 칸 `output_key_id`. 이 결정 앞의 줄과 KEK 가 없는 설치의 줄은 평문이다. 앞의 것은 옛 줄 배치가 암호화한다. 주인(`user_id`)이 없는 실행의 답은 배치 대상이 아니라 평문으로 남는다 |
| `agent_execution` | `progress_line` | 함. 옆 칸 `progress_key_id`. KEK 가 없는 설치의 줄은 평문이다 |
| `agent_execution` | `task_title` | 함. 옆 칸 `task_title_key_id`. KEK 가 없는 설치의 줄은 평문이다 |
| `agent_execution` | `ask_text` | 함. 옆 칸 `ask_key_id`. KEK 가 없는 설치의 줄은 평문이다 |
| `execution_event` | `detail` | 아직 |
| `execution_event` | `failed_arguments` | 아직. `detail` 과 같은 가린 도구 내용이다 |
| `execution_event` | `purpose_text` | 함. 옆 칸 `purpose_key_id`. AAD 는 `execution_event:<id>:purpose:user:<실행 주인>` 이다. KEK 가 없는 설치의 줄은 평문이다 |
| `hermes_session_binding` | `goal_preview` | 함. 옆 칸 `result_key_id`. KEK 가 없는 설치의 줄은 평문이다 |
| `hermes_session_binding` | `result_text` | 함. 옆 칸 `result_key_id`. KEK 가 없는 설치의 줄은 평문이다 |
| `connector_action` | `args_json`, `result_text` | 함. 옆 칸은 각각 `args_key_id`, `result_key_id`. 금융은 암호화 필수 |
| `connector_action` | `payment_flow` | 함. 옆 칸 `payment_flow_key_id`. AAD 는 `connector_action:<id>:column:payment_flow:user:<user_id>` 다. KEK 가 없는 설치의 줄은 평문이다 |
| `connector_action_execution` | `execution_args_json`, `summary_json`, `scope_json`, `resubmit_evidence` | 함. 네 칸이 같은 `content_key_id`를 사용하며 key가 없던 줄은 평문이다 |
| `delegated_subtask` | `name_text`, `task_text`, `work_title_text`, `work_plan_text` | 함. 네 칸이 같은 `text_key_id` 를 쓴다. KEK 가 없는 설치의 줄은 평문이다 |
| `delegated_subtask` | `report_text` | 함. 옆 칸 `report_key_id`. KEK 가 없는 설치의 줄은 평문이다 |
| `product_offer` | `snapshot`, `checkout_draft` | 함. 각 암호문 옆에 사용자 key 번호를 둔다 |
| `notification` | `title`, `body` | 함. 두 칸이 같은 `content_key_id` 를 쓰고 빈 본문도 암호화한다. 이 결정 앞의 줄과 KEK 가 없는 설치의 줄은 평문이다. 앞의 것은 옛 줄 배치가 암호화한다 |
| `follow_up` | `title` | 아직 |
| `follow_up` | `detail_json` | 함. 옆 칸 `detail_key_id`. AAD 는 `follow_up_detail:user:<user_id>:id:<public_id>` 다. KEK 가 없는 설치의 줄은 평문이다 |
| `task` | `title`, `instruction` | 함. 옆 칸은 각각 `title_key_id`, `instruction_key_id`. 점검 작업의 지시문은 없어 옆 칸도 비어 있다. 이 결정 앞의 줄과 KEK 가 없는 설치의 줄은 평문이다. 앞의 것은 옛 줄 배치가 암호화한다 |
| `task` | `start_text` | 함. 옆 칸 `start_text_key_id`. 시작 글이 없으면 두 칸이 모두 비어 있다. KEK 가 없는 설치의 줄은 평문이고, 옛 줄 배치가 제목, 지시문과 함께 암호화한다 |
| `task` | `briefing_items` | 함. 옆 칸 `briefing_items_key_id`. AAD 는 `task:<id>:briefing_items:user:<owner_user_id>` 다. `BRIEFING` 줄만 쓰고, KEK 가 없는 설치의 줄은 평문이다. 사용자가 쓴 서비스 지침이 있어 운영 조회 계정에서 뺀다([브리핑 맞춤 지침 설계](../../docs/features/proactive/briefing-personalization/design.md) "저장") |
| `proactive_check` | `report_json` | 함. 옆 칸 `report_key_id`. AAD 는 `proactive_check:<id>:report:user:<user_id>` 다. KEK 가 없는 설치의 줄은 평문이다. 봉인하지 못하면 저장하지 않는다. 메일에서 읽은 사실이 들 수 있어 운영 조회 계정에서 뺀다 |
| `proactive_check` | `result_text` | 함. 옆 칸 `result_key_id`. AAD 는 `proactive_check:<id>:result:user:<user_id>` 다. KEK 가 없는 설치의 줄은 평문이다. 운영 조회 계정의 칸 권한에서 빼는 일은 운영 저장소가 한다 |
| `memory`, `memory_revision` | `title`, `content` | 함. 옆 칸 `data_key_id`([ADR-20261103 / memory-encryption](adr/ADR-20261103-memory-encryption.md)). KEK 가 없는 설치의 줄과 암호화 전에 만들고 고치지 않은 줄은 평문이다 |
| `memory` | `profile_hold` | 함. 기억의 `data_key_id` 로 봉인하고 AAD 는 `memory:<id>:profile_hold:<범위>:<주인>` 이다. 평문 기억과 KEK 가 없는 설치의 줄은 평문이다. 봉인하지 못하면 저장하지 않는다. 호칭, 생일, 직업 같은 칸 구절이 있어 운영 조회 계정에서 뺀다([사용자 프로필 설계](../../docs/features/memory/user-profile/design.md) "저장", "가린 글로 읽기") |
| `browser_saved_login` | `username_sealed`, `password_sealed`, `identity_sealed` | 함. 한 줄의 칸이 같은 `content_key_id` 를 쓴다. KEK 를 쓸 수 없으면 줄을 만들지 않아 평문 줄이 없다([ADR-20261201 / saved-login](../../docs/adr/ADR-20261201-saved-login.md)) |
| `app_user` | `provider_credentials` | 함. 항목마다 `keyId` 와 `sealed` 를 둔다. KEK 나 데이터 key 를 쓸 수 없으면 저장하지 않아 평문 항목이 없다. 토큰 앞부분이 있어 운영 조회 계정에서도 뺀다([Claude 구독 설계](../../docs/features/admin/claude-subscription/design.md) "토큰 보관") |
| `app_user` | `push_devices` | 안 함. 모델이 만든 글은 아니지만 웹 푸시 기기의 주소와 인증 값이 있어 운영 조회 계정에서 뺀다. 이 값만으로는 보낼 수 없고 VAPID 비밀 키는 데이터베이스 밖에 있다([ADR-20261120 / web-push](../../docs/adr/ADR-20261120-web-push.md)) |
| `app_user` | `site_notices` | 안 함. 사용자 글이 아니라 로그인 유지와 약관 안내를 보인 사이트의 등록 도메인 목록이다. 어느 사이트에 로그인했는지는 같은 사용자의 저장한 로그인 줄(`browser_saved_login.site`)이 이미 평문으로 갖고 있어 운영 조회 계정에서 가리지 않는다 |
| `app_user` | `purchase_reach` | 안 함. 사용자 글이 아니라 등록 도메인마다 구매가 이른 단계와 시각이다. 상품과 금액이 없어 운영 조회 계정에서 가리지 않는다. 그룹의 단계를 읽을 때마다 다른 사용자의 키를 열지 않으려고 암호화하지 않는다([구매 단계 기록 설계](../../docs/features/connectors/purchase-site-reach/design.md) "저장") |
| `app_user` | `user_profile_text` | 함. 옆 칸 `user_profile_key_id`. AAD 는 `app_user:<id>:user_profile:user:<id>` 다. KEK 가 없는 설치는 평문이다. 켜져 있는데 봉인하지 못하면 저장하지 않는다. 호칭, 생일, 사는 곳, 직업이 있어 운영 조회 계정에서 뺀다([사용자 프로필 설계](../../docs/features/memory/user-profile/design.md) "저장(PR1)") |

**운영 조회 계정의 계약.** 운영자가 데이터베이스를 살피는 계정에는 위 칸의 SELECT 를 주지 않는다.
MySQL 의 칸 단위 권한(`GRANT SELECT (칸, ...) ON 표`)으로 위 칸을 뺀 칸만 준다.
Control Plane 이 쓰는 애플리케이션 계정과 운영 조회 계정을 나눈다. 애플리케이션 계정의 비밀번호는 운영 조회에 쓰지 않는다.
본문 칸을 읽어야 하는 장애 대응은 따로 둔 계정으로 하고, 그 계정을 쓴 기록을 데이터베이스 밖에 남긴다.
계정과 권한, 기록을 만드는 일은 운영 저장소 `fos-home-infra` 가 맡는다.
**이 표에 칸을 더하면 운영 조회 계정의 권한도 함께 고친다.** 새 표는 처음부터 본문 칸을 뺀 권한으로 준다.
관리자의 실행 화면이 가린 도구 원문(`execution_event.detail`)을 보이는 예외는 [ADR-038](../../docs/adr/ADR-038-도구의-명령-원문은-관리자에게만-보내고-사용자에게는-사람-말로-보인다.md) 이 갖는다.

### 지울 때

사용자가 에이전트를 지우면 `deleted_at` 을 적고 `enabled` 를 내린다. 행은 7일 동안 남는다.
`profile_managed` 가 참이면 그 Hermes profile 과 올린 스킬 디렉터리를 지우고 그 profile 의 MCP 토큰을 폐기한다.
거짓이면 운영에서 만든 profile 이라 profile 은 남긴다.
`profile_managed` 와 상관없이 그 에이전트에 붙은 바인딩은 뗀다.
지운 지 `assistant.agents.purge-after` 가 지나면 정리 작업이 에이전트 행과 그 에이전트의 설정, 권한, 살펴보기 기록을 지우고 플러그인 줄의 `agent_id` 는 비운다.
대화와 실행 기록과 스킬 호출 이력, 예약 작업은 남고 「지운 에이전트」 로 보인다. 무엇을 지우고 무엇을 기다리는지는 [ADR-20261009 / agent-purge](adr/ADR-20261009-agent-purge.md) 가 갖는다.

대화 줄은 지우지 않는다. 사용자가 지우면 `conversation.deleted_at` 을 적고 목록에서 숨긴다.
같은 트랜잭션에서 아래를 함께 지운다.
아직 보내지 않은 대기 메시지(`conversation.pending_messages`)는 지운 대화에 보낼 곳이 없어 비운다.
비서가 찾은 주소의 해시(`conversation.found_link_hashes`)도 비운다. 사용자 정리처럼 이 길을 거치지 않고 지운 대화는 정리 작업이 비운다.
판단 피드백 사건(`decision_feedback_event`)은 그 대화의 사건과, 그 사건이 가리키는 제안의 다른 사건까지 지운다. 사용자의 기록이라 대화와 함께 없앤다. 「참고한 기억」 단추 사건은 그 대화의 것만 지우고 넓히지 않는다.
까닭과 예외는 [`docs/features/proactive/proactive/flow.md`](../../docs/features/proactive/proactive/flow.md) 의 "보관과 삭제" 가 갖는다.
그 뒤 정리 작업이 메시지, 첨부와 결과물의 파일과 행, 실행의 답 본문과 질문 메시지 번호, 사건의 `detail`, Hermes session 을 지우고 `purged_at` 을 적는다.
승인 줄과 금융 실행 원장의 본문도 지우되 실행과 복구에 필요한 열린 줄은 본문 삭제를 미룬다.
이미 purge한 대화도 주기적으로 다시 찾아 지울 수 있는 승인 본문을 정리하므로 `purged_at`과 승인 본문 삭제 시각은 다를 수 있다.
실행 줄과 사건 줄은 본문 없이 남는다. 사용량 화면은 지운 대화의 실행도 센다. 돈은 이미 나갔다.
무엇을 언제 지우고 무엇을 기다리는지는 [ADR-20261008 / conversation-purge](adr/ADR-20261008-conversation-purge.md) 가 갖는다.

관리자가 끈 사용자를 "정리 예약" 하면 30일 뒤 사용자 정리(`UserPurger`)가 그 사용자의 데이터를 지운다. 표마다 무엇을 지우고 남기는지는 [ADR-20261101 / user-purge](adr/ADR-20261101-user-purge.md) 와 `backend/core/src/testFixtures/resources/purge/tables.tsv` 가 갖는다.
페르소나는 이 데이터베이스에 없다. 본문은 그 profile 의 `SOUL.md` 가 갖는다([ADR-019](adr/ADR-019-페르소나는-hermes-가-갖고-control-plane-은-화면만-준다.md)).

첨부는 보관 기간이 지나면 파일만 지우고 `deleted_at` 을 적는다. 행은 대화를 지운 뒤 정리 작업이 지운다.
결과물(`chat_artifact`)도 같다.
그 자리에 사진이 있었다는 것이 남아야 지난 대화를 읽을 수 있다.
하위 에이전트 session 등록(`hermes_session_binding`)도 줄은 지우지 않는다. 실행 기록과 함께 남고, 내장 위임 결과의 맡긴 일과 결과 글과 그 key(`goal_preview`, `result_text`, `result_key_id`)만 비운다.

Memory 는 줄을 지운다. 화면에서 지우면 마지막 값을 `memory_revision` 에 `DELETED` 로 남기므로 본문은 그 표에 남는다. KEK 가 있는 설치는 암호문이다. 대화의 기억 지우기는 줄을 지우기 대기(`status = FORGOTTEN`)로 두었다가 확정할 때 줄을 지우고 그 기억의 모든 버전의 제목과 본문을 빈 글로 바꾼다(`memory_revision.erased_at`). 이 동작 전에 남은 기억 지우기 승인 줄(`connector_action.args_json`)에는 카드에 보인 제목과 본문 앞부분이 남고 그 대화를 정리할 때 지워진다.
그 항목의 벡터는 줄의 `embedding_*` 컬럼이라 줄과 함께 지워진다. 대신한 새 항목을 지우면 그 항목이 대신한 옛 항목도 함께 지운다. 합친 옛 항목은 지우기 대기를 거쳐 확정할 때 지운다.
화면의 삭제는 목록과 주입에서 빼는 것이고, 본문을 완전히 없애는 길은 아직 없다.
기억 기록(`memory_capture`)은 항목을 지워도 남는다. 대화는 항목이 없는 기록을 그리지 않는다. 지우기 기록(`FORGOTTEN`, `FORGOTTEN_PART`)만 항목이 없어도 제목 없이 그린다. 되돌린 기록은 `undone_at` 을 적고 남긴다.
에이전트를 지워도 `agent_memory_collection` 의 줄은 에이전트 행과 함께 7일 동안 남는다. 지운 에이전트는 실행되지 않으므로 그 줄을 읽는 자리가 없다.
그 변경 기록(`agent_memory_collection_change`)도 그동안 남는다. 누가 언제 collection 을 붙이고 뗐는지가 남아야 한다. 에이전트 행을 정리할 때 둘을 함께 지운다.
허용 목록에서 빼는 것도 지우지 않고 `enabled` 를 내리며 그 사람의 브라우저는 멈춘다.
그 사람의 `app_user` 와 실행 기록은 그대로 둔다.
그 사람의 Hermes profile 도 지우지 않는다. 다시 들일 때 그것을 다시 만들지 않아도 된다.

예약 작업은 지우면 `task.state` 를 `ARCHIVED` 로 둔다. 작업과 시각과 발화 기록의 줄은 남는다. 작업이 만든 대화와 그 실행 기록이 이 줄을 가리킨다.

저장한 로그인(`browser_saved_login`)은 사용자가 지우면 암호문(간편인증 줄은 `identity_sealed`)과 key 번호만 비우고 줄, 스위치, 기록은 남긴다. "내 브라우저" 를 지워도 남는다. 지우기는 로그인 방식(`login_method`)도 함께 비운다. 기록의 날짜별 항목은 사용자를 지울 때까지 남고, 값도 방식도 기록도 없고 스위치가 켜진 줄은 주기 정리가 지운다.

작업 기록(`work_log`)은 시간으로 지우지 않는다. 대화를 지우면 그 대화 줄의 원문만 지우고, 사용자 정리가 줄을 지운다.

알림(`notification`)은 보관 기간이 지나면 줄을 지운다. 알림은 다른 표의 사실을 알리는 사본이라, 원인이 된 승인 줄과 실행 기록이 남아 있다.

#### 삭제 경로의 테이블 분류와 검사

모든 테이블의 소유 범위와 삭제 경로별 기대값은 [`purge/tables.tsv`](../core/src/testFixtures/resources/purge/tables.tsv)가 갖는다.
주된 소유 범위는 `USER`, `CONVERSATION`, `AGENT`, `GLOBAL`이다.
각 삭제 경로의 기대값과 여러 범위·FK 없는 연결의 보존 근거도 같은 행에 적는다.
`flyway_schema_history`는 Flyway 내부 이력이라 분류에서 뺀다.

`DELETE`는 0행, `KEEP`는 근거가 있는 보존, `GAP`은 별도 결정할 알려진 공백이다.
`SCRUB`은 본문·session 제거, `DETACH`는 에이전트나 지운 점검의 참조 해제다.
`GONE`은 원고 생성 상태를 바꾸고 재생에 쓰는 참조를 비우는 계약이다.

새 테이블을 더하면 분류와 [`purge/fixture.sql`](../core/src/testFixtures/resources/purge/fixture.sql)의 데이터를 함께 더한다.
`PurgeClassificationTest`는 Flyway가 만든 전체 스키마와 분류를 대조한다.
분류 없이 테이블을 추가했을 때 실패 메시지가 수정할 파일과 테이블 이름을 알려주는지도 확인한다.

`PurgeCoverageMysqlTest`는 Flyway로 만든 실제 MySQL에서 모든 분류 테이블에 행을 넣는다.
삭제 전 대상과 다른 사용자의 행이 모두 있어야 한다.
사용자 접근 해제, 예약 30일 뒤 `UserPurger`(대화 정리를 기다린 뒤 `ConversationPurger`, `AgentPurgeWriter.purge`까지), `ChatService.delete` 뒤 `ConversationPurger`, `AgentPurgeWriter.purge`를 실행한다.
행 삭제, 본문 제거, 참조 해제와 원고 tombstone을 확인하며 `KEEP` 대상과 다른 사용자의 모든 칸이 같은지도 비교한다.
Hermes는 대역을 쓰며 실제 파일 원본과 외부 서비스는 이 검사의 범위 밖이다.

실행은 `backend/`에서 `./gradlew test --tests '*PurgeClassificationTest'`,
저장소 root에서 `node scripts/checks/check-mysql-migration.ts --tests '*PurgeCoverageMysqlTest'`다.

사용자 물리 삭제는 사용자 정리([ADR-20261101 / user-purge](adr/ADR-20261101-user-purge.md))가 맡고, 표마다 기대값은 `tables.tsv`의 user 칸이 갖는다. 현재 알려진 공백은 없다.
접근 해제만으로는 사용자와 개인 데이터를 지우지 않는다.

`proactive_check` 의 보고(`report_json`, `report_key_id`)는 사용자가 대화를 지우는 트랜잭션에서 `CheckReports` 가 비운다. 상태와 셈은 남긴다.
살펴보기가 끝나 정리기가 스스로 지우는 점검 자리(`CHECK_RUN`)의 보고는 비우지 않는다. 다음 살펴보기가 그 보고로 이미 알린 소식을 가리기 때문이다. 암호문으로 남고 사용자 정리와 에이전트 정리가 줄째 지운다.

새 공백은 분류에 `GAP`과 근거를 명시해야 한다. 본문 없는 사용량·전달·원고 snapshot 이력은 `KEEP`다.

`connector_action`과 `connector_action_execution`은 대화에 묶인 `SCRUB` 대상이다.
두 줄의 본문과 key 참조만 지우고 상태·시각·도구·위험도·해시·ticket과 중복 방지 식별자는 남긴다.
로그인 카드가 처음 고른 공개 표시(`login_site_display`)와 카드의 사이트(`login_site`)도 지운다. 공개 표시는 카드를 닫을 때도 비우고, 사이트는 닫힌 카드를 다시 열 수 있는지 볼 때 쓰므로 남긴다.
결제 묶음 상태(`payment_flow`, `payment_flow_key_id`)와 다시 누르기 증거(`resubmit_evidence`)도 본문으로 지우고, 묶음 상태가 없으면 일정이 그 줄을 풀지 못하므로 `payment_wait_since` 를 함께 비운다. 묶음 번호(`payment_root_id`)와 두 claim 시각은 남긴다.
검사는 삭제 전 본문과 key가 모두 있었는지 확인하고 나머지 모든 칸과 다른 사용자의 줄을 비교한다.
`PENDING`, `EXECUTING`, `UNKNOWN`, `WAITING` 줄은 본문을 보존한다. 성공한 금융 주문의 본문은 대화 삭제 때 지운다.
지연한 본문과 기존 purge의 남은 본문은 다음 주기에 같은 사용자·대화 잠금과 트랜잭션으로 다시 검사한다.
상태와 KST 날짜 경계, 롤백도 실제 MySQL 검사가 확인한다.
자세한 지연 조건은 [플러그인 도구 정책과 승인](../../docs/features/connectors/connector-policy/flow.md#대화-삭제-뒤-승인-본문-정리)이 갖는다.

보관 기간 정리는 `AttachmentCleaner`, `ArtifactCleaner`, `MediaObservationCleaner`, `ContentDraftCleaner`가 파일과 관찰·원고 본문을 다룬다.
`NotificationCleaner`, `DecisionFeedbackCleaner`는 기간이 지난 기록을 지운다.
주기 정리와 예약 만료는 사용자 삭제를 대신하지 않는다.

### 옛 문서 경로

이미 적용된 마이그레이션의 주석은 Flyway 체크섬에 들어 고칠 수 없다. 그 주석이 가리키는 옛 경로가 어디로 갔는지 둔다.

| 옛 경로 | 지금 자리 |
| --- | --- |
| `docs/backend/schema/README.md` | 이 파일의 머리와 「마이그레이션 작성 규칙」 | <!-- ref-ignore: 적용된 마이그레이션 주석이 가리키는 옛 경로다 -->
| `docs/backend/schema/attention.md` | 이 파일 「할 일과 먼저 알리기 표」 | <!-- ref-ignore: 적용된 마이그레이션 주석이 가리키는 옛 경로다 -->
| `docs/backend/schema/browser.md` | 이 파일 「사용자 브라우저 표」 | <!-- ref-ignore: 적용된 마이그레이션 주석이 가리키는 옛 경로다 -->
| `docs/backend/schema/chat.md` | 이 파일 「대화 표」 | <!-- ref-ignore: 적용된 마이그레이션 주석이 가리키는 옛 경로다 -->
| `docs/backend/schema/execution.md` | 이 파일 「실행 표」 | <!-- ref-ignore: 적용된 마이그레이션 주석이 가리키는 옛 경로다 -->
| `docs/backend/schema/feedback.md` | 이 파일 「판단 피드백 표」 | <!-- ref-ignore: 적용된 마이그레이션 주석이 가리키는 옛 경로다 -->
| `docs/backend/schema/notification.md` | 이 파일 「알림 표」 | <!-- ref-ignore: 적용된 마이그레이션 주석이 가리키는 옛 경로다 -->
| `docs/backend/schema/proactive.md` | 이 파일 「먼저 살펴보기 표」 | <!-- ref-ignore: 적용된 마이그레이션 주석이 가리키는 옛 경로다 -->
| `docs/backend/schema/task.md` | 이 파일 「예약 작업 표」 | <!-- ref-ignore: 적용된 마이그레이션 주석이 가리키는 옛 경로다 -->
| `docs/backend/schema/users-agents.md` | 이 파일 「사용자와 에이전트 표」 | <!-- ref-ignore: 적용된 마이그레이션 주석이 가리키는 옛 경로다 -->
| `docs/backend/user-browser.md` | [`docs/features/browser/user-browser/flow.md`](../../docs/features/browser/user-browser/flow.md) "사용자 브라우저" | <!-- ref-ignore: 적용된 마이그레이션 주석이 가리키는 옛 경로다 -->

## 저장 형식 목차

표와 칸, 타입, 색인은 마이그레이션 폴더 `backend/core/src/main/resources/db/migration/` 이, 그것을 읽고 쓰는 모양은 아래 엔티티가 갖는다. 코드로 알 수 없는 칸의 뜻은 이 문서 아래의 같은 이름 절에 있다.

| 담는 것 | 정의 |
| --- | --- |
| 사용자, 로그인 허용, 그룹 설정 | [app_user](../user/src/main/java/com/bifos/assistant/user/domain/AppUser.java), [allowed_person](../user/src/main/java/com/bifos/assistant/user/domain/AllowedPerson.java), [group_setting](../user/src/main/java/com/bifos/assistant/user/domain/GroupSetting.java) |
| 에이전트와 그 토큰 | [agent](../core/src/main/java/com/bifos/assistant/agent/domain/Agent.java), [agent_token](../core/src/main/java/com/bifos/assistant/mcp/domain/AgentToken.java) |
| 대화와 메시지 | [conversation](../core/src/main/java/com/bifos/assistant/chat/conversation/domain/Conversation.java), [chat_message](../core/src/main/java/com/bifos/assistant/chat/conversation/domain/ChatMessage.java) |
| 첨부와 관찰 | [chat_attachment](../core/src/main/java/com/bifos/assistant/chat/attachment/domain/ChatAttachment.java), [media_observation](../core/src/main/java/com/bifos/assistant/chat/attachment/domain/MediaObservation.java) |
| 결과물과 결과 전달 | [chat_artifact](../core/src/main/java/com/bifos/assistant/chat/artifact/domain/entity/ChatArtifact.java), [result_delivery](../core/src/main/java/com/bifos/assistant/chat/delivery/domain/ResultDelivery.java) |
| 원고와 그 판, preview, 생성 재시도 | [content_draft](../core/src/main/java/com/bifos/assistant/chat/contentdraft/domain/entity/ContentDraft.java), [content_draft_revision](../core/src/main/java/com/bifos/assistant/chat/contentdraft/domain/entity/ContentDraftRevision.java), [content_draft_snapshot](../core/src/main/java/com/bifos/assistant/chat/contentdraft/domain/entity/ContentDraftSnapshot.java), [content_draft_creation_request](../core/src/main/java/com/bifos/assistant/chat/contentdraft/domain/entity/ContentDraftCreationRequest.java), [content_draft_creation_call](../core/src/main/java/com/bifos/assistant/chat/contentdraft/domain/entity/ContentDraftCreationCall.java) |
| 실행과 사건, 실은 문맥 | [agent_execution](../core/src/main/java/com/bifos/assistant/usage/execution/domain/AgentExecution.java), [execution_event](../core/src/main/java/com/bifos/assistant/usage/execution/domain/ExecutionEvent.java), [execution_context_source](../core/src/main/java/com/bifos/assistant/usage/execution/domain/ExecutionContextSource.java) |
| 하위 에이전트와 맡긴 일 | [subagent_usage_job](../core/src/main/java/com/bifos/assistant/usage/subagent/domain/SubagentUsageJob.java), [hermes_session_binding](../core/src/main/java/com/bifos/assistant/orchestration/trace/domain/entity/HermesSessionBinding.java), [delegated_subtask](../core/src/main/java/com/bifos/assistant/orchestration/subtask/domain/DelegatedSubtask.java) |
| 스킬 사용 | [execution_skill_use](../core/src/main/java/com/bifos/assistant/skill/usage/domain/entity/ExecutionSkillUse.java) |
| 기억과 그 판, 에이전트가 받는 영역 | [memory](../core/src/main/java/com/bifos/assistant/memory/domain/entity/Memory.java), [memory_revision](../core/src/main/java/com/bifos/assistant/memory/domain/entity/MemoryRevision.java), [memory_capture](../core/src/main/java/com/bifos/assistant/memory/domain/entity/MemoryCapture.java), [agent_memory_collection](../core/src/main/java/com/bifos/assistant/agent/domain/AgentMemoryCollection.java), [agent_memory_collection_change](../core/src/main/java/com/bifos/assistant/agent/domain/AgentMemoryCollectionChange.java) |
| 플러그인 연결과 바인딩 | [connector_connection](../core/src/main/java/com/bifos/assistant/connector/connection/domain/ConnectorConnection.java), [agent_connector_binding](../core/src/main/java/com/bifos/assistant/connector/connection/domain/ConnectorBinding.java) |
| 도구 호출의 판정과 승인, 상품 고르기 | [connector_action](../core/src/main/java/com/bifos/assistant/connector/action/domain/ConnectorAction.java), [connector_action_execution](../core/src/main/java/com/bifos/assistant/connector/action/domain/ConnectorActionExecution.java), [product_offer](../core/src/main/java/com/bifos/assistant/connector/offer/domain/ProductOffer.java) |
| 사용자 브라우저와 저장한 로그인 | [user_browser](../core/src/main/java/com/bifos/assistant/browser/domain/UserBrowser.java), [browser_saved_login](../core/src/main/java/com/bifos/assistant/browser/login/domain/entity/BrowserSavedLogin.java), [browser_login_site_display](../core/src/main/java/com/bifos/assistant/browser/login/domain/entity/BrowserLoginSiteDisplay.java) |
| 작업 기록, 할 일, 알림 | [work_log](../core/src/main/java/com/bifos/assistant/worklog/domain/entity/WorkLog.java), [follow_up](../core/src/main/java/com/bifos/assistant/followup/domain/FollowUp.java), [notification](../core/src/main/java/com/bifos/assistant/notification/domain/Notification.java) |
| 예약 작업 | [task](../core/src/main/java/com/bifos/assistant/task/domain/Task.java), [task_run](../core/src/main/java/com/bifos/assistant/task/domain/TaskRun.java) |
| 먼저 살펴보기 | [proactive_check](../core/src/main/java/com/bifos/assistant/proactive/check/domain/ProactiveCheck.java), [knowledge_seed](../core/src/main/java/com/bifos/assistant/proactive/seed/domain/entity/KnowledgeSeed.java) |
| 제안에 대한 반응 | [decision_feedback_event](../core/src/main/java/com/bifos/assistant/feedback/domain/entity/FeedbackEvent.java) |
| 품질 확인 | [quality_run](../quality/src/main/java/com/bifos/assistant/quality/domain/QualityRun.java), [quality_model_call](../quality/src/main/java/com/bifos/assistant/quality/domain/QualityModelCall.java) |
| 배포 받지 않기 | [deploy_pause](../core/src/main/java/com/bifos/assistant/deploy/domain/entity/DeployPause.java) |
| 암호화 key 와 서버 비밀값 | [user_data_key](../shared/src/main/java/com/bifos/assistant/crypto/domain/entity/UserDataKey.java), [server_secret](../shared/src/main/java/com/bifos/assistant/crypto/domain/entity/ServerSecret.java) |

## 첨부 삭제 요청

`chat_attachment.deletion_requested_at`이 비어 있으면 미요청이고 값이 있으면 접근을 차단한다.
최초 요청 시각은 실패, 재시작과 재요청에서 유지한다.
`deleted_at`은 원본과 사본의 실제 삭제 완료 시각이다.
칸과 재시도 색인은 기준 스냅샷의 스키마 파일이 갖는다.

사전 트랜잭션은 요청을 커밋하고 파일 작업은 트랜잭션 밖에서 수행한다.
관찰 줄도 삭제 요청과 같은 트랜잭션에서 물리 삭제한다.
파일 작업 성공 뒤 별도 트랜잭션에서 완료 시각을 기록한다.
파일이 이미 없으면 멱등 성공이며 파일 삭제 뒤 완료 기록 전 종료도 복구한다.
실패는 요청 상태와 완료 시각의 빈 값을 보존한다.
첨부 cleaner는 삭제 미완료이고 요청이 있거나 만료된 후보를 기동과 기존 주기에 다시 처리한다.
사용자 잠금 뒤 대상 상태를 재검사하며 한 건의 실패가 나머지를 되돌리지 않는다.
기존 보관 기간은 늘리지 않는다.
원본 조회와 삭제 잠금의 흐름은 [사진 첨부](../../docs/features/chat/attachment/flow.md#삭제-요청과-접근-차단)가 갖는다.

## 원고 snapshot과 저장 링크

`content_draft_snapshot`은 기존 암호화 revision의 참조, 최초 내부 origin 실행, 에이전트와 연결·바인딩 판, 정책 지문과 compiler의 두 지문을 보존한다.
본문·canonical 블록·compiled payload·관찰 설명·사진 byte는 저장하지 않는다. 기존 `content_draft_revision`의 암호화 본문 한 곳만 사용한다.
칸과 제약, 아래 job 칸은 기준 스냅샷의 스키마 파일이 갖는다.
snapshot의 시각 칸(job 칸 포함)은 MySQL에서 `DATETIME(6)`이며, 엔티티의 `Instant`는 기존 원고처럼 dialect의 기본 매핑을 사용한다.
H2에서도 Flyway 스키마와 `ddl-auto: validate`로 실제 JPA 기동을 검사한다.
snapshot의 원래 칸은 모두 필수이며(아래 job 칸은 NULL 허용) 공개 UUID와 `(revision_id,binding_id,snapshot_hash,authorization_fingerprint)`는 각각 유일하다.
`authorization_fingerprint`는 서버가 캡처한 권한 맥락의 SHA-256 지문이다. compiler의 두 지문과 별개이며 서명이나 ACL을 대신하지 않는다.
`policy_fingerprint`는 잠금 밖에서 준비한 compile 전용 선언과 도구 정책의 SHA-256이다. 연결·바인딩 수정 시각과 함께 현재 판을 대조한다.
기한은 원고와 참조 첨부 중 가장 이른 기한이다.

저장 요청의 job 은 그 snapshot 줄의 칸이다. preview 는 job 칸을 채우지 않아 저장 요청 전 snapshot 은 job 칸이 모두 NULL 이다.
칸은 `action_id`, `job_id`, `job_status`, `job_created_at`, 승인자, 승인 시각, 확인 시각, 두 claim 시각, `job_stage`, `save_clicked`, `error_code`, `error_reason` 이고 기준 스냅샷의 스키마 파일이 소유한다.
`action_id`와 `job_id`는 값이 있으면 각각 유일하다. 저장 요청은 `action_id`, `job_status`, `job_created_at`, `save_clicked`(false)를 함께 채운다.
저장 요청 전 snapshot 은 job 칸이 모두 비어 있으므로 NOT NULL 로 바꾸지 않는다. 칸을 채우는 규칙은 코드가 지킨다.
job ID는 예약 전 NULL이다. 승인자·승인 시각·확인 시각·두 claim 시각·stage·error code·error reason도 처음에는 NULL이다.
`error_reason`은 worker가 status 응답에 `error_reason`으로 알린 실패 사유의 고정 코드(`[a-z][a-z_]{0,63}`)다. 매 조회가 error code와 함께 덮어써 사유가 없으면 비운다. 화면의 글과 요소 이름은 담지 않는다.
저장 상태는 `ContentDraftJobStatus`가 소유하며 기존 revision 상태와 분리한다. 엔티티에서는 snapshot 에 끼운 `@Embedded` `ContentDraftJob` 이다.
job 칸은 저장 요청의 PENDING 승인 줄과 같은 트랜잭션에서 snapshot 줄을 잠근 뒤 채우고, job ID는 승인 때 소문자 정규 UUID로 한 번 예약한다.
`start_claimed_at`·`save_claimed_at`은 NULL 조건 갱신 결과 1에서만 MICROS 시각으로 채우며, 현재 권한·실행 잠금과 같은 트랜잭션에서 커밋한다.
저장 목록은 `job_created_at` 역순이고 같은 시각이면 snapshot 번호 역순이다.
옛 `content_draft_job` 테이블은 지웠다. `V20261102074317__ContentDraftJobAssetBackfill` 이 그 줄을 snapshot 칸으로 옮겼고, 배포를 확인한 뒤 `V20261102074320__ContentDraftJobAssetRemigrate` 가 직전 이미지가 옛 테이블에만 쓴 job 을 다시 옮긴 다음 `V20261102074324` 가 테이블을 지웠다. 순서는 [ADR-20261202 / table-drop-steps](adr/ADR-20261202-table-drop-steps.md)가 갖는다.
다시 옮길 때 이미 job 칸이 찬 snapshot 은 덮어쓰지 않는다. 같은 snapshot 에 새 코드와 직전 이미지가 job 을 따로 만들었다면 어느 승인 줄이 맞는지 가릴 수 없어 새 칸을 지키고 옛 줄은 버린다. 되돌림이라는 예외 상황이라 값이 다르다고 배포를 멈추지 않는다.
ticket과 본문은 snapshot 줄 어디에도 저장하지 않는다. worker 상태의 조회와 stage·save_clicked 반영은 아직 구현하지 않았다.

snapshot 은 `(owner_user_id,conversation_id,id)` 색인을 갖는다.
삭제 가능한 원고·첨부·binding·connection·대화·origin과 이력용 action·snapshot에는 물리 FK와 삭제 cascade를 두지 않는다.
원고 만료·삭제·purge 뒤에도 참조와 terminal 이력은 남고, 본문을 복구하거나 권한을 우회하는 데 쓰지 않는다.
같은 snapshot의 저장 요청 경합은 snapshot 줄 잠금이 먼저 막고, 유일 제약에 걸린 경우는 실패 트랜잭션이 끝난 뒤 새 트랜잭션에서 owner·conversation 범위의 기존 행을 읽는다.
없는 기존 행이나 공개 UUID만 충돌한 경우는 안전한 실패로 끝내며 실패한 트랜잭션을 다시 쓰지 않는다.
흐름과 현재 권한 검사는 [원고 기능](../../docs/features/chat/content-draft/flow.md#불변-preview-snapshot)에 있다.

## 사용자와 에이전트 표

### app_user

`browser_agent_off_at` 은 사용자가 비서의 브라우저 사용을 끈 시각이다. 비어 있으면 켜져 있다. 브라우저를 지워도 남고 전용 갱신으로만 바뀐다.

실제로 들어온 적이 있는 사용자다. 그룹의 첫 사용자가 `ADMIN` 이 되고 그 뒤로는 `MEMBER` 다. `model_default_tier` 가 비면 그룹 기본값을 따른다. `model_default_category` 는 사용자가 마지막으로 고른 모델 범주의 provider 선언 id 다. 이 칸만 비면 공용 범주를 고른 것이고, 두 칸이 모두 비면 고른 적이 없어(모두 빈 공용 범주를 골라도 칸 이름을 남긴다) 그룹 기본 범주와 칸을 따른다. 두 칸은 대화에서 고를 때 `updateModelDefault` 한 문장으로 짝을 맞춰 바꾼다(근거는 [Claude 구독 설계](../../docs/features/admin/claude-subscription/design.md) 의 "대화와 사용자 기본의 범주").

#### 저장 감사 시각

`agent`, `app_user`, `allowed_person`의 `updated_at`은 `DATETIME(6) NULL`이다.
기록을 시작하기 전 행은 마지막 변경 시점을 모르므로 NULL을 보존하며 생성 시각이나 배포 시각으로 채우지 않는다.
새 행과 첫 실제 변경부터 JPA auditing 또는 명시적인 bulk 시각이 채운다. 조회와 no-op은 바꾸지 않는다.
기존 `created_at`은 변경하지 않고 DB 기본값과 ON UPDATE도 두지 않는다.
순수 저장 시각의 전체 범위와 업무 시각의 제외 목록은
[ADR-20261016 / jpa-auditing-base](adr/ADR-20261016-jpa-auditing-base.md)가 갖는다.

#### 결과물 자동 보관 컬럼

`artifact_auto_vault` 는 지웠다(2026-12-15 사용자 결정). "결과물 자동 보관" 스위치를 없애 자동 보관이 늘 돌고([파일 공간 스펙](../../docs/features/agent/workspace/spec.md) REQ16), 엔티티 매핑을 먼저 지워 배포한 뒤 컬럼을 지웠다([설계](../../docs/features/agent/workspace/design.md) DECISION11).

#### 평가 전용 사용자 컬럼

`daily_quota_micros` 는 BIGINT NULL 이고 관리자가 정한 공용 계정의 하루 한도다. 단위는 백만분의 1달러다. 비면 서버 설정의 기본값을 쓴다. `AppUser` 는 넣기와 고치기에서 빼고 `DailyQuotaRepository.changeLimit` 만 바꾼다([하루 한도 설계](../../docs/features/admin/usage-daily-quota/design.md) 의 "저장").

`evaluation` 은 BOOLEAN NOT NULL DEFAULT FALSE 다. 참이면 배포 뒤 확인과 품질 평가가 쓰는 평가 전용 사용자다. 그룹마다 많아야 하나다.
이 사용자는 구글 로그인만 하지 않고(운영 쪽이 만든 일반 토큰과 웹 세션으로는 들어온다) 일반 화면과 집계에서 빠진다. 뜻과 숨기는 곳은 [`docs/features/admin/agent-quality/design.md`](../../docs/features/admin/agent-quality/design.md) 의 "평가 전용 사용자" 가 갖는다.
`AppUser` 엔티티는 이 컬럼을 넣기와 고치기에서 빼고 `AppUserRepository.markEvaluation` 의 전용 `UPDATE` 로만 켠다. 끄는 길은 두지 않는다.

#### 푸시 기기와 설정 컬럼

`provider_credentials` 는 TEXT NULL 이고 사용자가 넣은 개인 구독 토큰 항목의 JSON 글이다. 비면 항목이 없다.
모양은 `{"version":1,"items":[{"provider","keyId","sealed","prefix","savedAt","revision","state","rejectedNoticeAt","expiryNoticeAt"}]}` 이고 읽고 쓰는 일은 `ProviderCredentialsCodec` 과 `ProviderCredentialRepository` 가 한다. `AppUser` 는 넣기와 고치기에서 빼고, 쓰는 쪽은 사용자 행을 잠그고 다시 읽은 뒤 그 항목만 바꾼다. 칸의 뜻은 [Claude 구독 설계](../../docs/features/admin/claude-subscription/design.md) 의 "토큰 보관" 이 갖는다.

`site_notices` 는 TEXT NULL 이고 사이트마다 한 번 보인 안내의 JSON 글이다. 비면 보인 안내가 없다.
모양은 `{"keep":["<등록 도메인>"],"terms":["<등록 도메인>"]}` 이고 읽고 쓰는 일은 `SiteNotices` 와 `SiteNoticeRepository` 가 한다. `AppUser` 는 넣기와 고치기에서 빼고, 쓰는 쪽은 사용자 행을 잠그고 다시 읽은 뒤 없는 사이트만 더한다. 모르는 칸은 그대로 둔다. 사용자 정리가 줄과 함께 지운다.

`purchase_reach` 는 TEXT NULL 이고 맡은 구매가 사이트마다 가장 멀리 간 단계의 JSON 글이다. 비면 기록이 없다.
모양은 `{"<등록 도메인>":{"stage","at"}}` 이고 읽고 쓰는 일은 `PurchaseReach` 와 `PurchaseReachRepository` 가 한다. `AppUser` 는 넣기와 고치기에서 빼고, 쓰는 쪽은 사용자 행을 잠그고 다시 읽은 뒤 뒤 단계일 때만 바꾼다. 읽지 못하는 글은 경고를 남기고 그대로 둔다. 사용자 정리가 줄과 함께 지운다. 단계의 뜻은 [구매 단계 기록 스펙](../../docs/features/connectors/purchase-site-reach/spec.md) 의 "단계" 가 갖는다.

`theme_pack` 은 VARCHAR(32) NULL 이고 사용자가 고른 화면의 테마 팩 이름이다. 비면 고른 적이 없다.
소문자 영문, 숫자, 하이픈만 쓰며 읽고 쓰는 일은 `ThemePackService` 와 `AppUserRepository` 가 한다. `AppUser` 를 저장할 때는 고치지 않는다. 이름이 팩 목록에 있는지는 서버가 보지 않고 웹이 확인한다. 저장 규칙은 [화면 테마 설계](../../docs/features/platform/ui-redesign/design.md) 의 "저장 API(2단계)" 가 갖는다.

`push_settings` 는 TEXT NULL 이고 그 사용자의 알림 설정 JSON 글이다. 비면 처음 값(조용한 시간 켜짐, 22:00~07:00)이다.
모양은 `{"version":1,"quiet":{"enabled","start","end"}}` 이고 시각은 서비스 시간대의 `HH:mm` 이다. 읽고 쓰는 일은 `PushSettingsCodec` 과 `PushSettingsRepository` 가 하고 `AppUser` 는 넣기와 고치기에서 뺀다. 읽지 못하는 글은 경고를 남기고 처음 값으로 본다.

`push_devices` 는 TEXT NULL 이고 웹 푸시 기기(브라우저 구독) 목록의 JSON 글이다([ADR-20261120 / web-push](../../docs/adr/ADR-20261120-web-push.md)). 비면 기기가 없다.
모양은 `{"version":1,"devices":[{"id","endpoint","endpointHash","p256dh","auth","name","timeZone","registeredAt"}]}` 이고 읽고 쓰는 일은 `PushDevicesCodec` 과 `PushDeviceRepository` 가 한다.

- `endpointHash` 는 주소의 SHA-256 소문자 hex 다. 다른 사용자 줄에서 같은 주소를 찾는 `LIKE` 와 화면의 「이 기기」 판정에 쓴다
- 한 사용자의 기기는 `assistant.push.max-devices`(10)대까지다. 넘으면 `registeredAt` 이 가장 이른 기기를 뺀다
- 주문 상한 컬럼처럼 엔티티의 넣기와 고치기에서 빼고 전용 쿼리로만 읽고 쓴다. 쓰는 쪽은 서버 안의 등록 잠금을 잡고 새 트랜잭션에서 바꿀 사용자 줄을 번호 순으로 잠그고 다시 읽은 뒤 쓴다
- 이 칸만 바꾸는 쓰기는 일반 감사 `updated_at` 을 바꾸지 않는다. 백그라운드의 끊긴 구독 정리가 사용자의 마지막 변경 시각을 바꾸지 않게 한다
- 모르는 버전이거나 깨진 글은 기기 없음으로 보지 않고 오류로 올린다. 없음으로 보면 다음 쓰기가 기기를 지운다
- 관리자가 접근을 끄면 비운다. 사용자 정리는 줄째 지우므로 함께 사라진다

#### 사용자 프로필 컬럼

`user_profile_text` 는 TEXT NULL 이고 사용자 프로필 다섯 칸(부를 이름, 말투, 지역과 시간대, 생일과 기념일, 직업과 회사)의 값과 칸마다의 상태 JSON 이다. 비면 모든 칸이 비었다. `user_profile_key_id` 는 그 글을 암호화한 `user_data_key` 번호이고 평문이면 비어 있다.
`user_profile_progress` 는 TEXT NULL 이고 처음 나누기, 온보딩, 물어본 칸의 진행 상태 JSON 이다. 개인 사실이 없어 평문이다. 비면 처음 나누기를 아직 시작하지 않았고, `seed.state` 가 `DONE` 이어야 그 사용자의 프로필이 켜진다.
두 모양과 칸의 뜻은 [사용자 프로필 설계](../../docs/features/memory/user-profile/design.md) 의 "저장(PR1)" 과 "켜지는 때(PR1, PR2)" 가 갖고, 읽고 쓰는 일은 `UserProfileCodec` 과 `UserProfileRepository` 가 한다.

- 푸시 기기 컬럼처럼 `AppUser` 의 넣기와 고치기에서 빼고 전용 쿼리로만 읽고 쓴다. 쓰는 쪽은 사용자 줄을 잠그고 다시 읽은 뒤 칸 전체를 쓴다
- 이 칸만 바꾸는 쓰기는 일반 감사 `updated_at` 을 바꾸지 않는다
- 모르는 버전이거나 깨진 글은 빈 값으로 보지 않고 오류로 올린다. 실행 지시문과 알림은 그 사용자의 프로필이 없는 것으로 보고 이어 간다
- 사용자 정리는 줄째 지우므로 함께 사라진다

### allowed_person

로그인할 수 있는 사람의 목록이다. **여기 없는 주소는 토큰을 받지 못한다.**
`app_user` 와 나누어 둔다. `allowed_person` 은 들어와도 된다고 정한 사람이고, `app_user` 는 실제로 들어온 적이 있는 사람이다.
**둘을 잇는 것은 `email` 이다.** 외래 키를 두지 않는다. 허용한 시점에는 `app_user` 가 없고, 지운 뒤에도 실행 기록은 `app_user` 를 가리켜야 한다.
`hermes_profile` 이 유일한 이유는 두 사람이 같은 profile 을 쓰면 격리가 깨지기 때문이다. `agent` 표의 `hermes_profile` 도 유일하므로 같은 제약이 두 곳에 있다.
`last_login_at` 은 웹 로그인 성공만 적는다. 이 칸이 생기기 전의 로그인은 비어 있다.
`purge_scheduled_at` 은 관리자가 정리를 예약한 시각이다. 비어 있으면 예약이 없고, 이 시각에서 30일이 지나면 정리 작업이 사용자 데이터를 지운다([ADR-20261101 / user-purge](adr/ADR-20261101-user-purge.md)). 꺼진 사람에게만 적을 수 있고 다시 켜면 비워진다. 정리 작업이 그 사람의 사용자를 모두 지우면 비우고 줄은 꺼진 채 남긴다. 새 표를 만들지 않고 이 칸으로 예약 상태를 갖는다.

#### 비어 있으면 아무도 들어오지 못한다

이 표가 로그인의 유일한 근거다. **넣는 절차는 비공개 저장소가 소유한다.** 이 저장소에 주소를 적지 않는다.

### agent

기본 대화의 기본 비서와 위임 대상으로 쓰는 실행 단위다. 에이전트 하나가 Hermes profile 하나를 가리키고, 공개 범위가 누가 쓸 수 있는지 정한다([ADR-20261204 / agent-profile-binding](adr/ADR-20261204-agent-profile-binding.md)).

- `hermes_profile` 은 호스트의 key 파일 이름과 같다
- `api_base_url` 을 설정 하나가 아니라 에이전트마다 둔다. 공유 listener 에서도 profile 마다 접두가 다르고, profile 마다 다른 노드를 가리킬 수 있어야 하기 때문이다
- `profile_managed` 가 참이면 Control Plane 이 그 profile 을 만들었고, 에이전트를 지울 때 profile 까지 지운다
- `runtime` 은 새 실행이 도는 Agent Runtime 이다. 기본은 `HERMES` 이고 관리자만 바꾼다. 운영 값은 `HERMES` 만 쓴다(런타임 추상화 스펙 DECISION25). 옛 `ZEROCLAW` 줄은 `V20261105074452` 가 `HERMES` 로 되돌렸다. Hermes 가 아니어도 `hermes_profile` 과 `api_base_url` 은 그대로 두어 되돌리면 그 값으로 다시 돈다([ADR-20261121 / acp-runtime](../../docs/adr/ADR-20261121-acp-runtime.md))
- `description`, `icon`, `color` 는 화면과 위임 도구 `agent_list` 가 쓰는 한 줄 소개와 이름표다. Hermes 는 읽지 않는다. 비면 화면이 할 수 있는 일, 이름 첫 글자, `code` 로 정한 자동 색으로 대신 그린다. 고를 수 있는 값과 상한은 `AgentIntroduction` 과 `AgentColor` 가 갖는다([에이전트 팀](../../docs/features/agent/agent-team/README.md))
- 첫 로그인에 만든 에이전트(기본 비서)는 이름이 「비서」 다. `V20261105074407` 이 이미 있던 첫 에이전트 가운데 이름이 사용자 표시 이름 그대로이고 주인이 그 사람인 줄만 「비서」 로 바꾸고 소개를 채웠다. 사람이 저장한 것이 아니어서 `updated_at` 은 바꾸지 않았다
- `pending_default_toolsets` 는 Control Plane 이 스스로 켜려고 기다리는 기본 도구 이름을 쉼표로 이은 글이다. 지금은 `image_gen` 만 들어간다. `V20261105074418` 이 이미 있던 기본 비서에 한 번 넣었고 새 기본 비서는 첫 로그인이 넣는다. 켜졌거나 관리자가 그 도구를 끄면 NULL 이다. 그룹에 공개했거나 지운 에이전트도 비운다. 엔티티 저장은 이 컬럼을 쓰지 않고 `AgentRepository` 의 전용 쿼리만 쓴다([ADR-20261119 / image-gen-defaults](../../docs/adr/ADR-20261119-image-gen-defaults.md))
- `sandbox_check_pending` 은 Control Plane 기동 작업이 local 로 켜졌을 수 있는 셸을 한 번 점검해야 하는 에이전트다. `V20261105074434` 가 그때 있던 에이전트에 한 번 참을 넣었고, 새 에이전트는 거짓으로 만든다. 점검을 끝내면 거짓이다. 참인 에이전트만 실행 공간 정책 밖일 때 셸 계열이 꺼진다. 엔티티 저장은 이 컬럼을 쓰지 않고 `AgentRepository` 의 전용 쿼리만 쓴다([ADR-20261120 / no-local-shell](../../docs/adr/ADR-20261120-no-local-shell.md))
- 에이전트는 모델을 갖지 않는다. 옛 기본 모델 세 컬럼(`default_model_provider`, `default_model`, `default_reasoning_effort`)은 `V20261031171510` 이 지웠고 값은 옮기지 않았다

**에이전트는 모델을 정하지 않는다.** 모델은 그룹 설정(`group_setting` 의 `MODEL`)의 칸이 정하고, 대화가 고르지 않으면 사용자 기본, 그룹 기본, 채운 첫 칸 차례로 돈다. 칸이 모두 비었으면 그 profile 의 실제 기본 모델을 적어 보내고, 그것도 없으면 보내지 않고 거절한다. 막힌 계정을 쉬게 하는 것은 Hermes 가 한다([ADR-20261101 / model-setting](../../docs/adr/ADR-20261101-model-setting.md)).
**주인과 공개 범위는 따로다.** 그룹에 공개해도 만든 사람(`owner_user_id`)이 계속 관리하고, `PRIVATE` 에서는 주인이 꼭 있어야 한다. 이 결정 전에 운영에서 등록한 `GROUP` 에이전트는 주인이 비어 있어 `ADMIN` 만 관리한다([ADR-033](adr/ADR-033-사용자가-에이전트를-만들고-공개해도-만든-사람이-관리한다.md)).
추천 질문은 데이터베이스에 두지 않고 backend 메모리에만 둔다([ADR-036](adr/ADR-036-추천-질문은-사용자의-대화-이력으로-모델이-만들고-메모리에만-둔다.md)).

### group_setting

그룹 설정이다. 그룹과 설정 종류(`setting_key`)마다 줄 하나를 두고 값은 JSON 문자열(`setting_value`)이다. 기본 키는 (`group_id`, `setting_key`) 다.
설정 성격의 그룹 데이터는 새 테이블 대신 여기에 새 키로 둔다. 결정과 컬럼의 뜻은 [ADR-20261101 / model-setting](../../docs/adr/ADR-20261101-model-setting.md) 의 「데이터 모델」 이 갖는다.

`MODEL` 은 그룹의 모델 설정이다. 칸 다섯의 provider, 모델, effort 와 그룹 기본 칸, 숨김 목록을 버전 번호와 함께 담는다. 읽고 쓰는 일은 `ModelSettingStore` 가 한다.
버전 2 는 범주를 담는다([ADR-20261201 / personal-subscription](../../docs/adr/ADR-20261201-personal-subscription.md)). 공용 범주는 `shared.name`(관리자가 정한 이름, 없으면 null)과 `shared.tiers`(버전 1 의 `tiers` 와 같은 칸 다섯)이고, 개인 구독 범주는 `personal.<선언 id>` 마다 `enabled` 와 칸 다섯, `addedModels`(관리자가 추가한 모델 이름 목록)다. `addedModels` 가 없는 옛 줄은 빈 목록으로 읽는다. `defaultCategory` 는 그룹 기본 범주의 선언 id 이고 `defaultTier` 와 한 쌍이다. 공용 범주면 적지 않고, 이 칸이 없는 옛 줄도 공용 범주로 읽는다. 개인 구독 범주의 칸은 provider 를 비우고 모델과 effort 만 둔다. 모델이 있는데 effort 가 null 이면 강도를 보내지 않는 모델이다. 늘 버전 2 로 쓰고, 버전 1 은 공용 범주 하나로 읽기만 한다.

- 줄이 없는 그룹은 다섯 칸이 모두 비었고 숨김도 없다
- 칸의 provider 가 비면 요청한 에이전트 profile 의 provider 로, 세 값이 모두 비면 그룹 기본 칸이나 채운 첫 칸으로 돈다. 선택 순서는 [모델 단계와 실행 기록](../../docs/features/admin/model-usage/README.md) 이 정한다
- 숨김 항목의 `model` 이 null 이면 그 provider 전체를 숨긴 것이다
- 모르는 버전이거나 형식이 깨진 JSON 은 설정이 없는 것으로 보지 않고 오류로 올린다. 없는 것으로 보면 숨김이 풀린 채 실행된다
- 칸과 숨김을 따로 저장해도 줄 전체를 다시 쓰므로 잠그고 읽는다
- `updated_at` 은 옮겨 온 줄에서 비어 있다. 바꾼 시각을 모른다

`MEMORY_CONTEXT` 는 그룹의 기억 조립 예산이다. `{"version":1,"summaryMaxChars":4000,"maxChars":10000}` 이고 읽고 쓰는 일은 `MemoryContextSettings` 가 한다. 줄이 없으면 이 기본값이고, 모르는 버전이나 깨진 JSON 은 오류로 올리지 않고 기본값으로 돈다. 그 까닭과 허용 범위는 [기억](../../docs/features/memory/memory/flow.md) 의 "기억 예산 설정" 이 갖는다

`DEPLOY_CHECK_MODEL` 은 배포 뒤 확인이 돌 개인 구독 범주와 단계다. `{"version":1,"category":"<선언 id>","tier":"MEDIUM"}` 이고 읽고 쓰는 일은 `CheckModelSettings` 가 한다. 줄이 없거나 두 칸이 null 이면 공용 단계로 돌고, 읽지 못하는 값이면 공용으로 돌지 않고 확인이 실패한다.

`BROWSER_AGENT_CONTROL` 은 관리자가 그룹 전체의 에이전트 브라우저 조작을 켰는지다. `{"version":1,"enabled":false}` 이고 읽고 쓰는 일은 `BrowserAgentControl` 이 한다. 줄이 없으면 허용이고, 모르는 버전이나 깨진 JSON 은 끈 것으로 본다. 끄려던 값을 잃고 허용하는 쪽으로 틀리지 않게 하려는 것이다

`BROWSER_BLOCKED_SITES` 는 관리자가 그룹에 더하던 "내 브라우저" 의 막는 사이트였다. 설정과 그 줄을 지웠고 새 마이그레이션 하나가 남은 줄을 지운다. 2026-12-09 사용자 재확인: 기존 차단 목록은 전환 없이 지운다. 되돌려도 옛 목록은 되살아나지 않는다([서비스 연결 설계](../../docs/features/connectors/chat-service-connection/design.md#pr6-남은-사이트-목록-지우기))

`TOOLSET` 은 그룹이 일반 에이전트 도구 화면에서 숨긴 toolset 이다. `{"version":1,"hidden":["<toolset 이름>", ...]}` 이고 이름은 이름 순에 중복이 없다. 읽고 쓰는 일은 `ToolsetVisibilityService` 가 한다.

- 줄이 없는 그룹은 숨김이 없어 모두 보인다
- 모르는 버전이거나 형식이 깨진 JSON 은 숨김이 없는 것으로 보지 않고 오류로 올린다. 없는 것으로 보면 관리자가 숨긴 toolset 이 화면과 요청 검증에서 풀린다
- 저장은 줄 전체를 바꾼다. 활성 도구는 Hermes profile 이 갖고 이 줄은 활성 상태를 저장하거나 바꾸지 않는다([ADR-20261008 / tool-catalog-visibility](../../docs/adr/ADR-20261008-tool-catalog-visibility.md))
- `updated_at` 은 옮겨 온 줄에서 비어 있다

`MEMORY_COLLECTIONS` 는 그룹이 쓰는 Memory collection 목록이다. `{"version":1,"collections":[{"key":"<key>","name":"<화면 이름>"}, ...]}` 이고 배열 순서가 화면 순서다. 읽는 일은 `MemoryCollectionService` 가 한다.

- 줄이 없는 그룹은 코드의 기본 목록(`MemoryCollection.DEFAULTS`)을 쓰고 읽을 때 줄을 만들지 않는다. 기본 목록과 같은 그룹은 줄을 갖지 않는다
- 이 목록을 바꾸는 화면과 API 는 아직 없다. 기본과 다른 목록은 줄을 직접 써서 정한다
- 모르는 버전이거나 형식이 깨진 JSON, 비었거나 key 가 겹치는 목록은 기본 목록으로 대신하지 않고 오류로 올린다. 대신하면 그룹이 정한 목록이 화면과 에이전트 접근 설정에서 조용히 바뀐다
- 에이전트가 받는 collection(`agent_memory_collection`)은 이 목록과 따로 저장한다. 목록에서 빠진 key 를 이미 받고 있어도 그대로 둔다
- 옛 `memory_collection` 테이블은 지웠다. `V20261102074313` 이 기본 목록과 다른 그룹만 이 줄로 옮겼고, 배포를 확인한 뒤 `V20261102074319` 가 직전 이미지가 옛 테이블에만 쓴 그룹을 다시 옮긴 다음 `V20261102074323` 이 테이블을 지웠다([ADR-20261202 / table-drop-steps](adr/ADR-20261202-table-drop-steps.md)). 이미 이 줄이 있는 그룹은 옮긴 값인지 새 코드가 쓴 값인지 구별할 수 없어 덮어쓰지 않으므로, 되돌린 동안 직전 이미지가 그 그룹의 목록을 바꿨다면 그 값은 버려진다
- `updated_at` 은 옮겨 온 줄에서 비어 있다

`INSTRUCTION.<열쇠>` 는 그룹이 고친 공통 지침 절이다. 열쇠는 `InstructionSectionKey` 의 이름이고 절마다 줄 하나다. 읽고 쓰는 일은 `SharedInstructions`(실행 조립)와 `SharedInstructionEditor`(관리자 API)가 한다. 모양과 쓰기 규칙은 [공통 지침 설계](../../docs/features/admin/shared-instructions/design.md) 의 "저장" 이 갖는다. "선택을 바꿀 사실 알리기"(`CONNECTED_FACTS`) 절은 `memory` 로 옮겨 이 줄이 없다. 글은 아래 `memory` 의 `instructions` collection 이 갖고 이력은 `memory_revision` 에 모두 남는다.

- `{"version":1,"revision":7,"body":"지금 글","baseDefault":"마지막 저장 때의 기본값","versions":[{"revision":7,"body":"...","savedBy":12,"savedAt":"...","restoredFrom":null,"reason":null}]}` 이다. `body` 가 null 이면 기본값을 따르고 그때 `baseDefault` 도 null 이다. `versions` 는 새것부터 최대 20개다
- 줄이 없는 절은 코드의 기본값을 쓴다. 처음 저장할 때 줄이 생기고, 기본값으로 되돌려도 이력이 남아야 해서 줄을 지우지 않는다
- 실행은 `versions` 앞에서 읽기를 멈추므로 칸 순서를 바꾸지 않는다
- 모르는 버전이거나 깨진 JSON 이면 실행은 그 절만 기본값으로 조립한다. 보호 문장은 기본값에 있고, 실행을 멈추면 그룹의 모든 대화가 멈춘다. 관리자 읽기와 그 절의 쓰기는 오류로 올려 되돌린 배포의 옛 코드가 이력을 덮지 않게 한다
- 이력 때문에 `setting_value` 가 TEXT(65,535바이트)를 넘을 수 있어 `V20261201234849` 가 `MEDIUMTEXT` 로 넓혔다. 다른 설정 종류의 값은 바뀌지 않는다
- **절 열쇠를 지우거나 이름을 바꾸는 PR 은 남은 줄을 옮기거나 지우는 마이그레이션을 함께 낸다.** 열쇠가 절 목록에서 빠지면 그 줄은 읽히지 않고 남는다

옛 표 `model_tier_definition`, `model_tier_group_setting`, `model_hidden` 은 `V20261031171501` 부터 `V20261031171503` 이 이 표로 옮기고 지웠다. 기본 단계 표의 이름을 바꿔 넓혔으므로 표 수는 둘 줄었다.
옛 단계 코드 `FAST`, `BALANCED`, `DEEP` 은 같은 이관에서 `INSTANT`, `MEDIUM`, `HIGH` 로 바뀌었다. `app_user.model_default_tier`, `conversation.model_tier`, `task.model_tier` 가 대상이고, `agent_execution.model_tier` 는 그때 고른 값의 기록이라 옛 이름 그대로다.

### toolset_hidden

그룹이 숨긴 toolset 은 `group_setting` 의 `TOOLSET` 줄이 갖는다. 옛 `toolset_hidden` 테이블은 지웠다.
`V20261102074304` 가 그 테이블의 줄을 그룹마다 `TOOLSET` 줄 하나로 옮겼고, 배포를 확인한 뒤 `V20261102074307` 이 직전 이미지가 옛 테이블에만 쓴 그룹을 다시 옮겼다.
이미 `TOOLSET` 줄이 있는 그룹은 `V20261102074304` 가 옮긴 값인지 새 코드가 쓴 값인지 구별할 수 없어 덮어쓰지 않는다. 직전 이미지로 되돌린 동안 이미 옮겨진 그룹의 숨김을 바꿨다면 옛 테이블의 그 값은 버려진다. `V20261102074311` 이 옛 테이블을 지웠다([ADR-20261202 / table-drop-steps](adr/ADR-20261202-table-drop-steps.md)).

### agent_token

Hermes 가 Control Plane 의 MCP 도구를 부를 때 쓰는 장기 토큰이다. 원문은 발급 응답에서 한 번만 내고 해시만 저장한다.
**토큰은 어느 profile 이 부르는지만 증명한다. 사용자를 정하지 않는다.** 요청자는 서명한 `_fos_ctx` 로 찾은 origin 실행의 `user_id` 다([ADR-032](adr/ADR-032-mcp-토큰은-profile-을-증명하고-실제-사용자는-부모-실행에서-정한다.md)).
`profile_name` 이 빈 줄은 profile 을 묶기 전에 폐기된 옛 토큰뿐이고 인증에서 거절한다. 바꿔 끼우는 동안 옛 토큰과 새 토큰이 함께 쓰여 `profile_name` 에 유일 제약을 두지 않는다.
한 번 묶은 profile 은 바꾸지 않는다. 다른 profile 에 쓰려면 새로 발급한다.
profile 만들기의 결과를 모른 채 끝나거나 만들다 만 profile 을 지우지 못하면 그 토큰을 폐기하고 `label` 을 `unconfirmed profile create` 로 바꾼다. 같은 이름의 다음 만들기가 이 줄을 보고 남은 profile 을 거두며, 거두면 `label` 을 되돌린다.

## 대화 표

### conversation

- `hermes_session_id` 는 다음 turn 에 보낼 Hermes session 이고 특정 profile 안의 값이다. 그래서 대화의 에이전트는 중간에 바뀌지 않는다. 새 대화는 첫 turn 을 보내기 전에 Control Plane 이 `fos-<uuid>` 로 정하고, 압축 교체로 Hermes 가 다른 session 을 돌려주면 그 값으로 바뀐다
- `hermes_root_session_id` 는 처음의 session 이고 압축 교체에도 바뀌지 않는다. MCP `agent_*` 호출이 들고 오는 서명한 루트 session 이 이 값이다. 이 칸이 생기기 전의 대화는 비어 있다
- `model_selection_mode` 가 비면 사용자와 그룹 기본값을 따른다. 값은 `TIER` 뿐이다. 옛 `DEFAULT`(에이전트 기본값으로 돌아가기)는 `V20261031171509` 가, 옛 `CUSTOM`(provider, 모델, effort 를 직접 고르기)은 `V20261031171514` 가 선택 없음으로 바꿨다. `CUSTOM` 이 쓰던 `model_provider`, `model`, `reasoning_effort` 세 컬럼은 운영에서 모든 줄이 비어 있음을 확인한 뒤 `V20261102025856` 이 지웠다
- `model_category` 는 대화가 고른 모델 범주다. 비면 공용 범주이고 아니면 provider 선언 id 다. `model_tier` 와 짝으로 `chooseModelIfActive` 한 문장으로만 바꾸고, 바꾸는 요청은 대화 줄을 잠그고 다시 읽는다. 예약 작업 발화(`chooseTierForTask`)는 이 칸을 건드리지 않는다
- `found_link_hashes` 는 비서가 그 대화에서 웹 검색과 페이지 읽기로 찾은 주소의 해시다([ADR-20261121 / found-link-image-source](../../docs/adr/ADR-20261121-found-link-image-source.md)). 정해진 꼴로 바꾼 주소의 SHA-256 앞 16바이트를 16진수 32자로 적어 구분 문자 없이 이어 붙인다. 상품 사진을 읽은 페이지와 고른 사진에는 주소 해시의 첫 글자를 각각 `p`, `i`로 바꾼 표시도 둔다([비서가 찾은 사진 기술 설계](../../docs/features/chat/agent-found-image/design.md)의 「상품 페이지에서 대표 사진 고르기」). 주소 원문은 두지 않는다. 엔티티가 매핑하지 않고 `ConversationRepository` 의 전용 질의로만 읽고 쓴다. 더하기는 뒤에 붙이고 뒤에서 640,000자만 남기는 `UPDATE` 한 문장이다. 테스트 스키마에는 `conversation-found-link-hashes-column.sql` 이 이 칸을 만든다
- `purged_at` 은 정리 작업이 본문을 실제로 지운 시각이다. 이때 `title` 과 `title_key_id`, 두 session 칸을 비우고, 그 뒤로는 메시지를 저장하지 않는다
- `hidden_at` 은 목록에서만 뺀 시각이다. 예약 작업이 「보고할 것 없음」 으로 끝난 `NEW_PER_RUN` 대화에 적고, 사용자가 질문을 보내면 비운다([`docs/features/proactive/schedule/README.md`](../../docs/features/proactive/schedule/README.md)). 목록 색인에 이 칸이 없어 읽은 뒤 거른다. 이런 대화는 하루 발화 상한(`assistant.task.max-runs-per-day`)을 넘지 않아 색인에 더하지 않았고, 다른 경로가 대화를 숨기게 되면 더한다
- `title_key_id` 가 비어 있으면 `title` 은 평문이다. 있으면 그 데이터 key 의 암호문이고 AAD 는 `conversation:<id>:title:user:<user_id>` 다. 외래 키를 두지 않는다. 칸은 암호문이 들어가도록 `VARCHAR(1024)` 이고 글자 수 상한(200자)은 평문에 대해 요청 검사가 지킨다. 읽는 곳은 `Conversation.title()` 이고 풀지 못하면 읽을 수 없다는 글을 받는다. 제목을 질의로 직접 쓰는 곳(`fillTitleIfBlank`, `markPurged`)은 암호문과 key 번호를 함께 적는다. 설정 「지난 대화」 보관함의 제목 찾기는 브라우저가 받은 평문 제목으로 목록을 좁히므로 서버가 이 칸을 비교하지 않는다
- `purpose` 의 `CHECK` 는 먼저 살펴보기의 점검 대화다. 사용자와 에이전트마다 지우지 않은 점검 대화 가운데 `id` 가 가장 큰 것을 쓴다. `ROOM` 은 기본 비서와 늘 이어지는 대화방이고 사용자마다 그렇게 하나를 쓴다. 목록 질의가 `ROOM` 을 뺀다([`docs/features/agent/agent-team/flow.md`](../../docs/features/agent/agent-team/flow.md) 의 "대화방"). 칸에 값 제약이 없어 새 값에 마이그레이션이 들지 않았다
- `pending_messages` 는 응답 중에 보내 아직 다음 turn 으로 보내지 않은 대기 줄의 JSON 이다. 모양과 멈춤, 동시성은 [ADR-048](../../docs/adr/ADR-048-응답-중에-보낸-메시지는-control-plane-이-쌓아-두고-다음-turn-으로-합쳐-보낸다.md) 의 "저장 자리 개정" 이 갖는다. 글에 steer 칸(`messageId` 는 이미 보인 말풍선의 메시지 번호, `steering` 은 끼우기를 기다리는 중)이 하나라도 차면 버전 2 로 그 칸을 함께 쓰고, 없으면 버전 1 로 쓴다. 상한(5개, 8000자)은 `messageId` 가 없는 글만 센다([ADR-20261116 / run-steer](../../docs/adr/ADR-20261116-run-steer.md)). 품질 평가가 넣은 글은 버전을 올리지 않고 `evaluation` 을 참으로 적고, 아니면 칸을 쓰지 않는다. 지난 선택 카드의 답인 글은 버전을 올리지 않고 `replyMessageId`(그 카드가 든 답의 번호)를 더 쓴다. 아침 브리핑의 [이어 하기] 로 넣은 글도 버전을 올리지 않고 `resume`(`messageId` 는 그 브리핑 답 메시지 번호, `itemId` 는 그 항목 번호)을 더 쓴다. 단추가 만든 글은 버전을 올리지 않고 `card` 나 `button` 표시를 더 쓴다. `resume` 이 깨졌으면 그 칸만 없는 것으로 읽는다([어제 멈춘 일 설계](../../docs/features/proactive/resume-yesterday/design.md) 의 "다시 시키기" 절). 답 중 글 판단을 거친 글은 `judgment`(판단 상태), `judgedExecutionId`(판단 표시를 붙일 때 돌던 turn 의 루트 실행), `judgedSince`(판단을 시작했거나 멈추는 중으로 바꾼 시각)를 버전을 올리지 않고 더 쓴다. 글을 받을 때 루트 run이 없었으면 판단이 끝날 때까지 `beforeRun`을 함께 적는다. 제출 전 중지 뒤 보낼 글에는 앞 질문을 입력창에서 직접 받았는지 `directQuestion`에 적는다. 값이 없으면 앞 질문을 외부 데이터로 감싼다. 멈추는 중(`STOPPING`, `STOPPING_THEN_SEND`)이거나 멈춘 뒤 먼저 보낼 글(`SEND_FIRST`)이 하나라도 있는 줄만 버전 3 으로 쓴다. 앞 이미지가 순수한 중지 글을 질문으로 보내지 않게 하려는 것이고, 버전 3 을 모르는 앞 이미지는 그 줄을 읽지 못한다. 모르는 판단 값도 오류로 올린다([답 중 글 판단 설계](../../docs/features/chat/mid-turn-message/design.md) 의 "대기 글의 판단 상태"). 앞 이미지는 모르는 칸을 버리고 평범한 글로 보낸다([`docs/features/chat/open-ask-cards/design.md`](../../docs/features/chat/open-ask-cards/design.md)). 비면 대기 글이 없다. 빈 줄은 저장하지 않는다. 엔티티는 이 칸을 쓰지 않고 `PendingMessageStore` 가 대화 줄을 잠근 뒤 전용 질의로만 읽고 바꾼다. 모르는 버전이거나 깨진 JSON 은 빈 줄로 보지 않고 오류로 올린다. 빈 줄로 보면 멈춰 둔 글이 다음 저장에서 사라진다. 대화를 지우거나 정리할 때 비운다. 옛 `chat_pending_message` 테이블은 지웠다. `V20261102074315` 가 그 행을 이 칸으로 옮기고 옮긴 행을 지웠으며, 배포를 확인한 뒤 `V20261102074329` 가 직전 이미지가 옛 테이블에만 쓴 행을 이미 있는 대기 줄 뒤에 이어 붙인 다음 `V20261102074333` 이 테이블을 지웠다([ADR-20261202 / table-drop-steps](adr/ADR-20261202-table-drop-steps.md)). 이어 붙일 때 번호가 겹치면 가장 큰 번호 다음 번호를 받고, 옛 행 하나라도 멈췄으면 줄이 멈춘다. 대화 줄이 없는 옛 행은 보낼 곳이 없어 버렸다
- `task_id` 는 이 대화를 만든 예약 작업이다([ADR-078](../../docs/adr/archive/ADR-078-예약-작업의-결과는-실행마다-새-대화가-기본이고-목록은-작업으로-묶는다.md)). `agent_id` 와 같은 까닭으로 외래 키를 두지 않는다

**`agent_id` 에 FK 를 두지 않는다.** 칸도 NULL 을 받는다. 지운 에이전트는 정리 작업이 행을 지우고 그 에이전트의 대화는 남는다([ADR-20261009 / agent-purge](adr/ADR-20261009-agent-purge.md)).
그 대화를 읽는 경로는 행이 없어도 실패하지 않는다([`docs/features/agent/agent-skill/flow.md`](../../docs/features/agent/agent-skill/flow.md) 의 "에이전트 만들기와 지우기" 절). 정리 작업 전에도 행이 없는 대화가 운영에서 나온 적이 있다.
**`id` 는 Control Plane 밖으로 나가지 않는다.** 화면과 API 는 대화를 `public_id` 로만 가리킨다([ADR-025](../../docs/adr/ADR-025-대화는-주소에-공개-식별자를-쓰고-번호는-안에만-둔다.md)).

### chat_message

- `role` 의 `SYSTEM` 은 위임 결과가 도착했다는 알림 줄과 대화에 끼우는 다른 알림 줄이다. 대화방의 요약 줄은 첫 줄 뒤에 요약 전문을 담는다. 자식의 답 전문은 넣지 않고, 다시 시도의 대상이 아니다([ADR-040](adr/ADR-040-위임-결과는-control-plane-이-부모-대화의-다음-turn-을-열어-전한다.md))
- `content_key_id` 가 비어 있으면 `content` 는 평문이다. 외래 키를 두지 않는다
- `sender_user_id` 는 `ASSISTANT` 와 `SYSTEM` 에서, `execution_id` 는 `USER` 와 `SYSTEM` 에서 비어 있다
- `steer_state`, `steer_execution_id`, `steer_child` 는 답이 도는 중 도는 실행에 끼워 넣은 사용자 글(steer 말풍선)에만 찬다. 상태는 `DELIVERED`(받아 둠), `CARRIED_OVER`(돌아와 다음 turn 으로 감), `UNCONFIRMED`(들어갔는지 모름), `NOT_DELIVERED`(중지한 결과가 돌려줘 들어가지 않음), `RESENT`(멈춘 줄의 모름과 안 됨 글을 사람이 보내기로 보냄), `STOPPED`(답 중 글 판단이 그 turn 이나 맡긴 일을 멈춘 글. 비서에게 보내지 않음), `ALREADY_DONE`(순수한 중지인데 판단하는 사이 그 turn 이 끝남. 비서에게 보내지 않음)이고 값 검사 제약은 없다. 뒤의 둘은 그 turn 의 답보다 뒤에 저장될 수 있어 다시 시도와 마무리 답이 마지막 질문으로 보지 않는다([답 중 글 판단 설계](../../docs/features/chat/mid-turn-message/design.md) 의 "말풍선의 한 줄"). `steer_execution_id` 는 끼워 넣은 turn 의 루트 실행이다. `execution_id` 가 `USER` 행에서 비어 있다는 규칙을 지키려고 칸을 따로 둔다. 답 줄로 읽는 질의가 `execution_id` 로 답을 고르기 때문이다. 흐름과 결정은 [ADR-20261116 / run-steer](../../docs/adr/ADR-20261116-run-steer.md) 가 갖는다
- `notification_id` 는 기본 대화에 남긴 알림 줄(`SYSTEM`)에만 찬다. 그 알림(`notification.id`)이고, 메시지 응답이 그 알림의 종류와 갈 곳을 붙인다. 외래 키를 두지 않아 알림이 보관 기간으로 지워지면 글만 남는다. 칸은 기준 스냅샷의 스키마 파일이 갖는다. 기본 대화의 옮긴 줄은 칸 없이 본문 머리 `[옮긴 결과]` 와 `[결과 메시지]` 로 알아본다(`RoomLines`). `[결과 메시지]` 줄의 본문은 머리 뒤 버전 번호가 붙은 JSON 이고, 모양은 [살펴보기 결과 메시지 설계](../../docs/features/proactive/check-result-message/design.md) 의 "결과 메시지의 저장 모양" 이 갖는다
- `reply_message_id`, `reply_attachment_id`, `reply_artifact_id` 는 사용자가 메시지나 그림을 집어 보낸 답장의 사용자 줄에만 찬다. 집은 메시지 줄과, 사진이나 그림 한 장을 집었으면 그 첨부나 그림 행이다. 둘 다 비면 메시지 전체를 집은 것이다. 외래 키를 두지 않는다. 다시 시도는 질문 줄의 이 칸을 다시 읽는다. 흐름은 [`docs/features/chat/chat-reference/README.md`](../../docs/features/chat/chat-reference/README.md) 가 갖는다. 칸은 기준 스냅샷의 스키마 파일이 갖는다
- `sent_parts` 는 대기 줄에서 합쳐 저장한 `USER` 행에만 찬다. 글마다 대기 번호(`pendingId`), 길이(Java `String.length()`, UTF-16 단위), 받은 시각(`sentAt`), 지난 선택 카드의 답이면 가리킨 메시지 번호(`replyMessageId`), [이어 하기] 로 넣은 글이면 그 브리핑 답과 항목(`resume`), 답 중 글 판단을 거쳐 온 글이면 그 한 줄(`line`, `CARRIED_OVER` 나 `STOPPED`), 카드 단추가 만든 이어 가기 글이면 `card` 와 그 카드를 띄운 실행(`originExecutionId`), 제안의 "시작하기" 나 승인 카드의 "다시 시도" 처럼 단추가 대신 넣은 글이면 `button`(승인 카드면 그 승인을 띄운 실행도 `originExecutionId` 에 적는다)을 줄 순서로 담은 `{"version":1,"parts":[...]}` 다. 제출하지 않고 멈춘 앞 질문의 후속 요청이면 `parts` 옆에 그 실행 번호와 사용자가 직접 썼는지(`stoppedQuestion`)를 더 적고, 다시 시도가 앞 질문을 입력에 붙일 때만 읽는다. 서버가 사용자 대신 남긴 글이면 `byServer` 를, 그 가운데 예약 작업의 지시면 `scheduled` 를 더 적는다. `scheduled` 가 참인 글을 다시 시도한 실행은 `view_only` 가 참이다. 이미 대화에 보인 사용자의 말풍선과 함께 보낸 글이면 `newRequest` 를 적고, 카드 글만 있어도 앞 일을 이어 간 답으로 보지 않는다. `originExecutionId` 는 화면이 보낸 값일 수 있어 읽는 쪽이 확인한다. 카드 글은 주인과 대화를 보고, 승인 카드의 「다시 시도」 는 다른 대화의 실행일 수 있어 주인만 본다. 본문은 글을 빈 줄 하나로 이은 것이라 길이로 다시 자른다. 글 내용이 없어 본문 칸 암호화 대상이 아니다. 저장한 뒤 고치지 않고, 모르는 버전이나 깨진 값은 칸이 없는 것으로 읽는다. 흐름은 [ADR-048](../../docs/adr/ADR-048-응답-중에-보낸-메시지는-control-plane-이-쌓아-두고-다음-turn-으로-합쳐-보낸다.md) 의 "말풍선 경계 개정" 이 갖는다. 칸은 기준 스냅샷의 스키마 파일이 갖는다
- `continues_message_id` 는 로그인이나 연결을 마친 뒤 Control Plane 이 내 메시지 없이 연 이어 가는 turn 의 답(`ASSISTANT`)에만 찬다. 그 넘기기를 낸 실행의 답 메시지 번호이고, 화면이 두 답을 한 답처럼 붙여 그린다. 원래 답이 없으면 비운다. 저장한 뒤 고치지 않고(`updatable = false`) 외래 키를 두지 않는다. 흐름은 [큰 작업 카드 설계](../../docs/features/agent/multi-task-card/design.md) 의 "비서의 먼저 로그인(PR4)" 이 갖는다. 칸은 기준 스냅샷의 스키마 파일이 갖는다
- `content` 를 `LONGTEXT` 로 못 박는다. 길이를 주지 않은 `@Lob` 문자열을 Hibernate 가 MySQL 에서 `tinytext` 로 기대해 기동이 실패한다

**본문은 저장할 때 암호화한다.** KEK 설정이 있으면 새 메시지를 빈 글로 넣고 같은 트랜잭션에서 암호문으로 고친다.
AAD 에 줄 번호와 대화, 대화 주인이 들어가 암호문을 다른 줄로 옮기거나 대화 주인을 바꾸면 풀리지 않는다. 본문은 `ChatMessage.content()` 로만 꺼낸다.
**이전 버전(`replaces_message_id` 가 가리키는 줄)을 지우지 않는다.** 화면이 넘겨 볼 수 있어야 하고, 그 버전을 만든 실행이 그것을 가리킨다([ADR-20261204 / answer-regenerate](../../docs/adr/ADR-20261204-answer-regenerate.md)).
예전에 수정한 사용자 메시지도 고치기 전 메시지를 가리킨 채 남아 있다([ADR-024](../../docs/adr/ADR-024-메시지-수정을-없애고-중지한-뒤-다시-보낸다.md)).

### chat_attachment

대화에 올린 사진 한 장이나 문서 하나가 한 행이다. 본문은 파일로 두고 여기에는 그 파일을 가리키는 것만 둔다([ADR-020](adr/ADR-020-사진은-공유-디렉터리에-두고-에이전트가-파일로-읽는다.md)).

`content_type` 은 사진이면 `image/jpeg`, `image/png`, `image/gif`, `image/webp` 이고, 문서면 `application/pdf`, `application/vnd.openxmlformats-officedocument.wordprocessingml.document`, `application/vnd.openxmlformats-officedocument.presentationml.presentation`, `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`, `text/markdown`, `text/plain`, `text/csv` 이다. 문서 형식은 올린 이름의 확장자로 정해 적는다. `agent_delegate` 의 `with_user_message` 가 만든 원문 첨부도 `text/plain` 이고 올린 이름은 "보낸 글.txt" 다. 규칙은 [사진 첨부](../../docs/features/chat/attachment/flow.md) 의 "대화 문서 첨부" 가 갖는다.

`message_id` 가 비어 있으면 올렸지만 보내지 않은 것이다. 원고용 그림 사본(`source_artifact_id` 가 있는 행)이 아니면 `created_at` 에서 하루가 지난 뒤 그다음 정리 때 파일을 지운다. 사본은 `expires_at` 까지 둔다. 규칙은 [사진 첨부 흐름](../../docs/features/chat/attachment/flow.md) 의 "갈리는 지점(사진 첨부)" 과 [기술 설계](../../docs/features/chat/attachment/design.md) 가 갖는다.
`position` 은 같은 메시지에 붙인 사진의 고른 순서다. 화면, Hermes 입력, 사용자가 보는 사진 순번에 함께 쓰고, 지운 사진도 그 자리를 차지한다.
**보관 기간으로는 행을 지우지 않는다.** 파일을 지우고 `deleted_at` 만 적는다. 그래야 지난 대화를 열었을 때 화면이 「보관 기간이 지나 볼 수 없습니다」를 보일 수 있다.
사용자가 대화를 지우면 정리 작업이 첨부 파일과 행을 함께 지운다. 지운 대화는 다시 열 수 없어 자리를 남길 까닭이 없다.
읽기는 현재 대화 주인과 업로더, `deletion_requested_at`, `deleted_at`과 `expires_at`을 함께 확인한다.
삭제 요청이나 만료가 있으면 파일 정리가 아직 끝나지 않았어도 원본과 관찰 본문을 제공하지 않는다.
`source_artifact_id` 가 있으면 만든 그림을 블로그 원고에 넣으려고 만든 사본이고 그 값은 그림 행(`chat_artifact.id`)이다. 사본은 `message_id` 가 비어 있지만 보내지 않은 사진으로 세지 않고 메시지에 묶지 않는다. 그림 행이 대화 정리로 함께 지워져 FK 는 두지 않는다. 칸은 기준 스냅샷의 스키마 파일이 갖고 까닭은 [ADR-20261120 / generated-image-draft](../../docs/adr/ADR-20261120-generated-image-draft.md) 가 갖는다.

### media_observation

관찰은 첨부별 불변 revision으로 저장한다. 현재 관찰은 가장 큰 revision이고 별도 현재 행 테이블은 없다.
본문 JSON의 summary, claims, uncertainties, coverage와 evidence는 `body` 한 칸에만 암호화한다.
`body`가 null이면 본문이 없고, 본문은 있는데 `body_key_id`가 null이면 호환 평문이다.
새 저장에서 암호화가 꺼지거나 key를 얻지 못하면 전체 쓰기를 거절하며 평문을 새로 적지 않는다.
본문과 key ID가 모두 있으면 enabled와 관계없이 복호화한다.

저장 요청 하나가 revision 하나를 만든다. 그 요청의 UUID와 고정 요청 hash는 `request_id CHAR(36)`, `request_hash CHAR(64)`에 둔다.
같은 첨부의 같은 UUID는 `uk_media_observation_request_id (attachment_id, request_id)`가 막는다.
두 칸은 NOT NULL이다. 옛 `media_observation_request` 테이블과 `analysis_key` 칸은 지웠다.
`V20261102074306` 이 직전 이미지가 칸 없이 쓴 줄을 옛 요청 테이블에서 다시 채웠고, `V20261102074308` 이 칸을 NOT NULL 로 바꾸고 `analysis_key` 를 지웠으며, `V20261102074309` 가 옛 테이블을 지웠다. 빈 줄이 남았다면 NOT NULL 단계가 실패해 옛 테이블을 지우지 않는다.
관찰의 만료 시각은 첨부와 같다. 삭제 요청, 만료와 소유 불일치 정리는 같은 사용자 잠금 안에서 관찰 줄을 지운다.
현재 소유자를 바꿔 관찰을 이관하거나 재암호화하지 않는다.
CAS와 USER 보호, 서버 관측 시각의 의미는 [관찰 저장](../../docs/features/chat/attachment/flow.md#관찰-저장과-사용자-정정)이 갖는다.

까닭과 지우는 순서는 [ADR-20261102 / media-observation-request-merge](adr/archive/ADR-20261102-media-observation-request-merge.md)가 갖는다.

### content_draft・content_draft_revision

V20261011060038 마이그레이션으로 생성하는 원고 revision 저장 모델이다.
생성, 조회, 수정과 참조 검사, 오류 응답과 삭제 참가 지점은 [원고 저장 계약](../../docs/features/chat/content-draft/flow.md#원고-revision-저장-계약)이 갖는다.
preview·approval 표는 이 저장 모델에 포함하지 않는다. 저장 job 은 snapshot 의 칸이다.

칸과 타입, 필수와 제약은 엔티티와 기준 스냅샷의 스키마 파일이 갖는다.

`assets_json`은 image 블록마다 항목 하나인 JSON 배열 문자열이다. 항목은 `position`, `attachmentId`, `sourceFingerprint`, `observationId`, `observationRevision`이고 position 순서다.
position은 전체 blocks 배열의 인덱스(0..499)여서 사이가 비어도 되고 같은 attachmentId가 여러 번 나와도 된다. 사진이 없으면 `[]`다.
관찰을 지정했다면 두 관찰 칸이 함께 차고 observationRevision은 양수다. 지문은 서버가 읽은 원본의 SHA-256 소문자 64자리다.
H2 와 MySQL 의 JSON 형 바인딩이 달라 JSON 형이 아닌 LONGTEXT 로 두고, 모양은 `ContentDraftAsset`의 목록이 정한다.
`assets_json`은 NOT NULL 이다. 옛 `content_draft_asset` 테이블은 지웠다. `V20261102074317__ContentDraftJobAssetBackfill` 이 그 줄을 `assets_json`으로 옮겼고, 배포를 확인한 뒤 `V20261102074320__ContentDraftJobAssetRemigrate` 가 직전 이미지가 칸 없이 쓴 revision 을 옛 테이블에서 다시 채웠다(사진이 없으면 `[]`). `V20261102074321` 이 칸을 NOT NULL 로 바꾸고 `V20261102074325` 가 옛 테이블을 지웠다. 빈 줄이 남았다면 NOT NULL 단계가 실패해 옛 테이블을 지우지 않는다.
title・category・tags・blocks는 revision.body에만 넣는다. 평문 제목 칸이나 본문 복제는 만들지 않는다.

| 연결과 색인 | 뜻 |
| --- | --- |
| draft.conversation_id → conversation.id FK | 자동 cascade 없음, 대화 purge가 원고를 명시적으로 삭제 |
| revision.draft_id → draft.id FK ON DELETE CASCADE | 원고 물리 삭제 시 revision 제거 |
| assets_json 의 attachmentId, observationId 에는 FK 없음 | 관찰 정리 후에도 tombstone 식별자 보존, 대응은 서비스가 잠금 안에서 검증. purge 는 원고를 첨부보다 먼저 삭제 |
| draft(conversation_id, created_at, id) | 생성 역순 목록 |
| draft(expires_at, id) | 원고 만료 후보 |

owner_user_id는 저장 당시 주인으로 필수이며 현재 대화 주인과 매번 비교한다.
body_key_id는 기존 본문 암호화와 같이 FK를 두지 않는다.
관찰의 물리 삭제만으로 참조를 지우지 않으며, 조회와 정리가 사라진 참조를 STALE로 만든다.
본문을 지운 뒤에도 암호화한 blocks를 읽지 않고 `assets_json`으로 참조 정리를 할 수 있다.
첨부 하나를 지울 때는 그 대화의 VALID revision 을 읽어 그 첨부를 가리키는 줄을 무효화하고, 정기 정리는 VALID revision 의 참조를 서비스가 확인한다.

status는 VALID・STALE・EXPIRED 세 값이고 CHECK로 다른 값을 거절한다.
CHECK는 VALID이면 body・body_key_id 모두 비NULL, STALE 또는 EXPIRED이면 둘 다 NULL임을 강제한다.
seal을 위해 NULL VALID 행을 먼저 INSERT하지 않는다. 신규 revision 번호와 공개 draft UUID로 AAD를 만든 뒤 암호화한 값을 채워 INSERT한다.
AAD는 `content_draft_revision:<draft UUID>:revision:<번호>:conversation:<내부 대화 ID>:user:<주인 ID>`다.
`TextCipher.enabled()`가 false이거나 seal/open이 실패하면 평문 호환으로 읽거나 쓰지 않는다.
빈 암호문은 서비스가 거절한다. 무효화는 status와 본문/key를 같은 UPDATE로 바꾸며 rollback하면 셋이 함께 복구된다.

draft.expires_at은 생성 시각+30일과 최초 참조 첨부 만료 중 최솟값이다. 사진이 없으면 생성+30일이다.
수정할 때 새 참조 첨부의 만료로 더 짧아질 수 있고 원래 값보다 길어지지 않는다.
원고 자체 만료에는 STALE을 포함한 모든 EXPIRED 아닌 revision을 EXPIRED로 바꾸고, 참조 무효화에는 그 참조를 쓰는 VALID revision만 STALE로 바꾼다. flushAutomatically=true로 진행 중인 삭제 요청도 먼저 반영하며 EXPIRED를 보존한다.
current_revision은 유일하게 수락된 마지막 번호이며 무효화해도 감소시키지 않는다.
사라진 첨부를 뺀 새 본문으로 수정할 수 있지만 해당 원고가 자체 만료됐다면 새 원고를 만든다.
이전 STALE 본문을 조회하거나 복호화하여 복구하지 않는다.

시간은 주입한 Clock의 Instant를 UTC microsecond로 잘라 DATETIME(6)에 저장한다.
V20261011060038은 세 표의 DDL을 담고 ENGINE・CHARSET・COLLATE는 위 작성 규칙을 따른다.
Flyway H2와 실제 MySQL 회귀가 엔티티 validate, CHECK 위반, FK・cascade・purge 순서와 본문/key 무효화를 검사한다.
RepositoryQueryMysqlTest는 저장소 SQL을 실행하며 값과 경쟁은 별도 MySQL 회귀가 검사한다.
운영 조회 권한과 그 확인은 `fos-home-infra`가 관리하며 원고 본문은 조회 대상에서 제외한다.

### chat_artifact

에이전트가 turn 안에 대화의 결과물 폴더에 만들거나 고친 HTML 파일 하나, 또는 비서가 만든 그림 하나가 한 행이다([ADR-027](../../docs/adr/ADR-027-에이전트가-만든-html-은-대화별-폴더에-두고-스크립트-없이-보인다.md)).
`(message_id, path)` 에 유일 제약이 있다. 같은 파일을 다음 turn 이 다시 고치면 그 turn 의 답에 새 행이 생긴다. 파일은 하나이므로 옛 답에서 열어도 지금 내용이 보인다.
보관 기간과 대화 삭제의 규칙은 첨부와 같다. 지운 표시를 다시 맞추는 규칙은 [`docs/features/chat/attachment/flow.md`](../../docs/features/chat/attachment/flow.md) 의 "지운 표시를 다시 맞추기" 가 갖는다.

**사용자가 보관한 사본도 이 표의 행이다**([ADR-20261101 / artifact-vault](../../docs/adr/ADR-20261101-artifact-vault.md)). `vault_user_id` 가 채워진 행이고 `message_id` 는 비어 있다.

칸의 뜻은 엔티티와 스키마의 주석이 갖는다. 주석에 없는 것은 아래다.

- `vault_fingerprint` 는 대화 번호, 경로, 본문 바이트로 만든다. 실행 공간에서 읽은 행은 경로 앞에 `/workspace/` 를 붙이고, 작업 폴더에서 가져온 행은 대화 번호 자리가 비어 있다. `(vault_user_id, vault_fingerprint)` 에 유일 제약이 있어 같은 보관 요청은 한 건이다.
- `vault_body` 의 암호문은 `v1.<IV>.<암호문과 태그>` 모양이고 평문은 두지 않는다.
- `(vault_bundle_id, path)` 에 색인이 있다.

보관 사본 행의 `byte_size` 는 평문 바이트 수이고 사용자당 용량을 셀 때 쓴다. 대화를 정리할 때와 만료 표시 작업은 `vault_user_id` 가 빈 행만 건드린다. 사용자 정리는 데이터 key 를 지우기 전에 그 사용자의 보관 행(묶음 안 파일과 지우기 이력 포함)을 모두 지운다([ADR-20261101 / user-purge](adr/ADR-20261101-user-purge.md)).
묶음 안 파일 행도 `vault_user_id` 가 채워져 있어 같이 남는다. 묶음 안 파일의 `vault_fingerprint` 는 묶음 지문과 경로로 만든다.
**사용자가 보관본을 지우면 뿌리 행은 지우기 이력으로 남는다.** 같은 트랜잭션에서 묶음 안 행을 지우고, 뿌리 행은 `vault_body`, `vault_key_id` 를 비우고 `path` 를 빈 문자열로, `byte_size` 를 0 으로 바꾼 뒤 `deleted_at` 에 지운 시각을 적는다. `vault_fingerprint` 는 남아 자동 보관이 같은 보관본을 다시 만들지 못한다. 사용자가 직접 다시 보관하면 이 이력 행을 지우고 새로 넣는다. 목록과 읽기, 용량은 `deleted_at` 이 빈 행만 본다.
그 대화를 정리할 때 이력 행도 함께 지운다. 대화가 이미 지워진 뒤에 보관본을 지우면 이력을 남기지 않고 행을 지운다. 지운 대화에서는 자동 보관이 다시 돌지 않는다. 사용자 접근 해제는 보관 사본과 이력을 지우지 않는다.
외래 키를 두지 않는다. 대화와 메시지가 지워져도 보관 사본 행은 남는다.

**비서가 만든 그림도 이 표의 행이다**([ADR-20261119 / generated-image](../../docs/adr/ADR-20261119-generated-image.md)). profile 플러그인이 그림을 올릴 때 `message_id` 가 빈 채 만들어지고, turn 이 끝날 때 그 대화의 묶이지 않은 그림 행 모두에 답 메시지 번호를 적는다. HTML 이 부르는 사진은 지금처럼 행이 없다.

지시문과 참고한 링크는 짝이 되는 key 칸이 있으면 대화 요청자의 데이터 key 로 암호화한 글이고, 비어 있으면 평문이다. 둘 다 대화를 정리할 때 행과 함께 지우고, 지시문은 파일을 지운 뒤에도 남는다.

- 참고한 링크의 규칙은 [ADR-20261120 / link-image-source](../../docs/adr/ADR-20261120-link-image-source.md), 비서가 찾은 링크 표시는 [ADR-20261121 / found-link-image-source](../../docs/adr/ADR-20261121-found-link-image-source.md) 가 갖는다.
- `generation_found_link_flags` 는 화면의 「비서가 찾음」 이 된다. 링크 수와 길이가 다르면 표시가 없는 것으로 읽는다. 링크 상한(16개)과 길이가 묶여 있다.
- `generation_call_key` 는 올린 호출의 session, `tool_call_id`, 그림 SHA-256 을 묶은 SHA-256 16진수다. 유일 제약이 있어 같은 올리기가 다시 와도 한 행이다. 값이 있는 행이 만든 그림 행이다.

그림 행의 `path` 는 `generated/<제목>.<확장자>` 다. 제목이 파일 이름이라 보관 사본과 내려받기가 같은 제목을 쓴다. 이 칸과 참고한 링크의 두 칸(`generation_source_links`, `generation_source_links_key_id`), 찾은 링크 표시(`generation_found_link_flags`)는 기준 스냅샷의 스키마 파일이 갖는다.

**「내 파일」 에 넣은 파일의 제목과 들어온 길, 내준 답도 같은 표의 컬럼이다**([ADR-20261119 / file-space-put](../../docs/adr/ADR-20261119-file-space-put.md)). 새 표를 두지 않는다.

- `vault_meta` 의 암호문 자리는 사용자, 대화 번호, 경로로 묶는다. 대화가 없는 가져온 행은 대화 번호 대신 `workspace-import` 를 쓰고, 본문(`vault_body`)의 자리도 같다. 평문으로 두지 않고, 보관본을 지우면 비운다.
- `vault_origin` 이 `PUT_WORKSPACE` 나 `IMPORT_WORKSPACE` 인 행의 `path` 는 실행 공간 안의 상대 경로라 대화 폴더의 같은 경로와 다른 파일이다.
- `vault_origin` 이 `PUT_BROWSER` 인 행의 `path` 는 사용자의 브라우저가 받은 파일의 이름이다([받은 파일 설계](../../docs/features/browser/browser-files/design.md)).
- `vault_message_id` 는 지우기 이력에도 남아 답 아래 줄이 지운 파일이라고 보인다.

컬럼은 기준 스냅샷의 스키마 파일이 갖는다.

**작업 폴더에서 가져온 보관 행은 `conversation_id` 가 비어 있다**(스펙 [workspace](../../docs/features/agent/workspace/spec.md) REQ21). 나온 대화가 없어서다. `conversation_id` 가 빈 행은 `vault_origin` 이 `IMPORT_WORKSPACE` 인 보관 뿌리 행뿐이다. 대화 정리 쿼리는 대화 번호로 고르므로 이 행을 건드리지 않고, 사용자 정리는 `vault_user_id` 로 지운다. 이 행을 지우면 지우기 이력을 남기지 않는다. 칸은 기준 스냅샷의 스키마 파일이 갖는다.

**자동 보관의 작업 기록은 결과물 행 자신의 칸이다**(#530 PR 3). 새 표를 두지 않는다. 보관 사본 행은 이 칸이 비어 있다.

상태의 값과 뜻은 `AutoVaultState` 가 갖는다. `(auto_vault_state, id)` 에 색인이 있다. 시도 횟수는 맡을 때마다 하나 더하고, 일시 장애로 다시 차례에 둘 때 상한을 센다.

상태는 조건부 update 로만 옮긴다. 비어 있는 행만 `PENDING` 으로, `PENDING` 인 행만 `RUNNING` 으로 바꾸므로 같은 turn 의 완료가 두 번 와도 한 번만 돈다. 재시작하면 `RUNNING` 을 `PENDING` 으로 되돌리고 `PENDING` 을 주기마다 훑는다. Control Plane 이 한 인스턴스라는 전제다.

### result_delivery

자동 turn 하나가 부모 대화에 넘긴 결과들의 묶음이다. 그 turn 이 알림 줄을 저장할 때 생긴다.
결정은 [ADR-075](../../docs/adr/ADR-075-자동-turn-이-넘기는-결과는-전달-묶음-한-행과-마지막-시도로-남기고-사용자는-저장된-결과만-다시-전달한다.md), 상태가 바뀌는 흐름은 [`docs/features/agent/agent-skill/flow.md`](../../docs/features/agent/agent-skill/flow.md) 의 "결과 전달이 끝나지 않았을 때" 에 있다.
**항목과 마지막 시도를 이 줄의 컬럼으로 둔다**([ADR-20261202 / table-drop-steps](adr/ADR-20261202-table-drop-steps.md)). 다시 전달하면 마지막 시도 컬럼을 새 시도로 덮고, 앞의 시도는 남기지 않는다.
`status` 는 마지막 시도의 끝과 같고, 두 상태를 한 update 에서 바꾼다.
**다시 전달은 `status` 를 `FAILED` 나 `STOPPED` 에서 `DELIVERING` 으로 바꾸는 조건부 update 로 시작한다.** 바뀐 줄이 없으면 시작하지 않는다. 한 묶음에 도는 시도가 둘이 되지 않는 근거다.
시도를 잇고 닫는 update 는 `attempt_count` 가 그 시도의 번호와 같을 때만 바꾼다. 새 시도가 덮은 뒤 늦게 온 앞 시도의 쓰기는 0 줄을 바꾼다.
대화와 실행, 메시지에는 외래 키를 두지 않는다. `connector_action` 과 같이 대화가 지워져도 기록을 남기고, 지운 대화의 묶음은 다시 전달하지 못한다.

칸의 뜻은 엔티티와 스키마의 주석이 갖는다. 주석에 없는 것은 아래다.

- 일의 묶음(`work_id` 가 있는 것)은 알림 줄 없이 생기고 항목이 `WORK` 하나다. 자동 turn 을 열 수 없는 일은 실행 없는 `FAILED` 묶음(`last_attempt_error_code` 에 까닭)으로 시작한다([ADR-20261204 / work-result-answer](adr/ADR-20261204-work-result-answer.md)).
- `items_json` 은 `{"version":1,"items":[{"source":..,"resultKey":..}],"earlierRuns":[..]}` 이고 넣은 순서다. 다시 전달할 때 이 순서로 입력을 만든다. `earlierRuns` 는 다시 전달하기 전 시도들의 실행 번호이고 다시 전달한 묶음에만 있다. 그 시도가 맡긴 일의 결과에서 할 일을 거슬러 찾을 때 쓴다.
- 화면은 `last_attempt_notice_message_id` 의 줄 아래에 상태와 버튼을 그린다. 알림 줄을 만들지 않은 시도(일의 결과 답)는 비어 있다.
- 실행 줄 없이 내려간 시도의 오류 코드는 `INTERRUPTED` 다.
- 결과 도착 줄은 `delegation_notice_message_id` 와 `items_json` 의 위임 항목으로 맡은 에이전트를 찾는다. 다시 전달은 이 칸을 바꾸지 않는다. 위임 결과가 없는 묶음과 `V20261105074409` 전에 만든 묶음은 비어 있다. 2026-12-04 부터 위임 결과는 알림 줄 없이 전해 새 묶음은 늘 비어 있고 옛 줄만 찬다([큰 작업 카드](../../docs/features/agent/multi-task-card/README.md), [에이전트 팀](../../docs/features/agent/agent-team/flow.md) 의 "대화 안의 협업").
- `work_id`, `last_attempt_execution_id`, `(last_attempt_status, last_attempt_started_at)` 에 색인이 있다.

`result_key` 는 위임 결과(`DELEGATION`)면 `agent_execution.id`, 승인한 플러그인 호출의 결과(`CONNECTOR_ACTION`)면 `connector_action.public_id`, 일의 결과 답(`WORK`)이면 `delegated_subtask.work_id` 다. 일의 전달 표시는 그 일의 하위 작업 실행 줄의 `result_delivered_at` 이다.
**한 결과는 한 묶음에만 든다.** 묶음을 여는 트랜잭션에서 결과를 낸 쪽의 전달 표시(`result_delivered_at`)가 결과마다 아직 전하지 않은 줄 하나를 바꿔야 한다. 바꾼 줄 수가 다르면 알림 줄과 묶음까지 함께 되돌아간다.
결과 본문은 여기 두지 않는다. 다시 전달할 때 실행 줄의 `output_text` 와 승인 줄의 `result_text` 를 다시 읽는다.
옛 `result_delivery_item`, `result_delivery_attempt` 테이블은 지웠다. `V20261102074312` 가 항목과 마지막 시도를 이 줄로 옮겼고(앞의 시도는 옮기지 않았다), 배포를 확인한 뒤 `V20261102074328` 이 직전 이미지가 옛 테이블에만 쓴 항목과 시도를 다시 옮겼다. `V20261102074330` 이 `items_json`, `last_attempt_status`, `last_attempt_started_at` 을 NOT NULL 로 바꾸고 `V20261102074331`, `V20261102074332` 가 두 테이블을 지웠다([ADR-20261202 / table-drop-steps](adr/ADR-20261202-table-drop-steps.md)). 비어 있는 줄이 남았다면 NOT NULL 단계가 실패해 옛 테이블을 지우지 않는다.
다시 옮길 때 이미 칸이 찬 묶음은 덮어쓰지 않는다. 직전 이미지로 되돌린 동안 옛 코드가 그런 묶음의 옛 시도 테이블에 시도를 더했어도 새 칸을 지키고 옛 줄은 버린다. 되돌림이라는 예외 상황이라 값이 다르다고 배포를 멈추지 않는다. 실행 줄, 알림 줄, 오류 코드, 끝 시각은 시도가 도는 동안이나 실행 줄 없이 끝난 경우 비므로 NULL 을 허용한다.

## 실행 표

### agent_execution

구매 방식은 최초 실행의 `last_choice`에 기록한다. 기존 실행과 전환 전 신규 요청은 거짓이다. 새 방식에서 `external_read_at`은 브라우저나 플러그인의 첫 외부 조회 직전에, `purchase_registered`는 구매 범위를 처음 기록할 때만 바뀐다. 사용자 잠금 아래에서 조회 뒤 등록과 같은 질문의 재등록을 막는다.

에이전트가 한 번 답한 기록이다. **이 줄은 실행이 끝난 뒤가 아니라 시작할 때 만들어진다**([ADR-011](adr/ADR-011-실행은-시작할-때-기록하고-끝날-때-갱신한다.md)).
모델 단계와 요청값은 시작할 때 옮겨 적고, 실제 provider 와 모델은 끝날 때 갱신한다.

- `conversation_id` 가 비면 대화 밖에서 돈 실행이다. 추천 질문을 만드는 실행과 옛 시스템 판단 실행이 그렇다. 옛 시스템 판단 실행은 시스템 profile 로 돌아 `agent_id` 도 비어 있다. 시작하는 코드는 지웠고 옛 줄만 남았다
- `retry_of_execution_id` 는 지금 채우는 경로가 없어 늘 비어 있다
- `hermes_session_id` 는 대화 turn 이면 그 대화의 루트 session 이고(지난 `@` 맡김 turn 의 줄은 새 `fos-<uuid>`), 흐름의 하위 실행과 위임한 자식이면 Control Plane 이 정한 `fos-<uuid>` 다. 하위 에이전트 session 은 이 칸이 아니라 `hermes_session_binding` 으로 찾는다
- `runtime_session_id` 는 성공한 위임 실행이 끝나면서 반환한 session 이다. 압축 뒤에도 맡긴 일을 같은 문맥에서 이어 가는 데 쓰며, 상관 번호인 `hermes_session_id` 는 그대로 둔다. 대화를 지울 때는 두 session 을 모두 런타임에서 지운다
- `delegation_key` 는 `agent_delegate` 로 만든 실행만 채우고 유일하다. 같은 호출이 다시 와도 실행을 하나만 만든다. `output_text` 도 이 실행만 채우고, 대화 답은 `chat_message` 가 갖는다
- `output_key_id` 가 비어 있으면 `output_text` 는 평문이다. 있으면 그 데이터 key 의 암호문이고 AAD 는 `agent_execution:<id>:output:user:<user_id>` 다. 외래 키를 두지 않는다. 읽는 곳은 엔티티의 `outputText()` 가 아니라 `ExecutionOutputs.open` 을 쓰고, 풀지 못하면 null 이 아니라 읽을 수 없다는 글을 받는다. 대화 purge 는 두 칸을 함께 NULL 로 비운다
- `provider` 와 `model` 은 Hermes 의 session 이 답한 값이고, 읽지 못하면 요청한 값이다. 기본값으로 보냈고 둘 다 읽지 못하면 비어 있다. Hermes 가 아닌 런타임은 서버 설정(`assistant.runtime.acp.runtimes.<종류>.model`, `provider`)의 값이고 비면 `unknown` 이다
- `reasoning_effort` 가 비면 기본값으로 보낸 것이다. `reasoning_defaults_checked_at` 은 그때 profile 기본값을 정상 응답으로 읽은 시각이고, 조회가 실패하면 비워 다시 시도한다. `reasoning_effort_source` 는 이 칸이 생기기 전의 실행에서 비어 있고 추정해 채우지 않는다
- `instructions_hash` 는 공통 답변 지침과 Memory 문맥의 지문이다. 본문은 개인 Memory 를 담을 수 있어 저장하지 않는다. `runtime_fingerprint` 는 그 값을 주는 Hermes 경로가 아직 없어 늘 비어 있다
- `cost_basis` 는 금액을 무엇으로 셌는지다. `TOTAL_USAGE` 는 Hermes 가 준 전체 사용량이며, 받은 왕복이 있으면 그것은 호출마다 세고 모자란 토큰만 정가로 더한다. `COMPLETE_CALLS` 는 빠짐없이 받은 모델 왕복, `PARTIAL_CALLS` 는 전체 사용량이 없거나 받은 왕복의 합보다 적어 받은 왕복만, `NO_USAGE` 는 둘 다 없음이다. `AWAITING_CALLS` 는 확정 전이다. 전체 사용량에 캐시 양이 없고 왕복이 더 올 수 있어 금액은 받은 왕복만, 토큰은 전체 사용량이며, 끝나고 1분이 지나도 왕복이 모자라면 `WaitingCostCloser` 가 `TOTAL_USAGE` 로 확정한다. 도는 중이거나 이 칸이 생기기 전에 끝난 실행은 비어 있다. 뒤의 것은 왕복이 와도 다시 계산하지 않는다
- 토큰 네 칸, `estimated_cost_micros`, `actual_cost_micros`, `cost_currency`, `pricing_version`, `cost_basis` 는 `AgentExecutionRepository.updateSettlement` 로만 바꾼다. 엔티티에는 `updatable = false` 로 매핑해 다른 흐름의 엔티티 저장이 덮지 않는다. 종료, 늦은 왕복, 기다림을 끝내는 작업이 실행 줄을 잠그고 부른다([ADR-20261224 / cost-settlement](adr/ADR-20261224-cost-settlement.md))
- 입력·출력 토큰 중 하나라도 누락되면 환산액·실제 청구액·통화·가격표 버전은 비운다. 보고된 토큰과 실행 상태는 보존하며, 월 합계는 이 실행을 `unpricedExecutions`로 센다. 금액이 빈 `AWAITING_CALLS` 는 확정될 때까지 여기에 세지 않고 실행 건수에만 넣는다. 명시적인 0은 누락과 구분하고 캐시 수 누락은 입력 전체에 일반 단가를 적용한다
- 토큰 칸은 provider 가 알려준 것만 채우고(왕복으로 셌으면 받은 왕복의 합), `actual_cost_micros` 는 구독 경로에서 비어 있다. 금액을 0 으로 채우지 않는다. 0 은 공짜라는 뜻으로 읽히기 때문이다([ADR-014](adr/ADR-014-실제-청구액과-환산액을-나눠-적는다.md))

**`result_delivered_at` 은 위임 실행의 끝난 결과를 부모에게 전한 시각이다.** 비어 있고 `SUCCEEDED` 나 `FAILED` 인 위임 실행이 부모 대화를 깨울 대상이다([ADR-040](adr/ADR-040-위임-결과는-control-plane-이-부모-대화의-다음-turn-을-열어-전한다.md)).
부모가 번호를 모르는 결과를 다시 전하지 않으려고, 제출 전에 끝나 `SUBMIT_FAILED` 를 돌려줄 때도 적는다. 먼저 살펴보기가 끝나면 그 트리의 위임 줄에 도는 중이어도 적는다([`docs/features/proactive/proactive/flow.md`](../../docs/features/proactive/proactive/flow.md) 의 "끝날 때").
저장소의 조건부 update 로만 채우고 엔티티 저장에서는 빠진다(`updatable = false`).

**`result_received_by_execution_id` 는 위임 결과를 도구로 받은 실행 번호다.** 외래 키 없이 두고, 조건부 UPDATE 로만 적는다. 받은 실행이 비어 있으면 채운다. 대화 turn 이 결과를 받았을 때 앞 수신자가 위임 실행이거나 답 없이 끝난 turn 이면 바꾼다. 대화의 기억 기록이 붙을 답을 고를 때 읽는다.

**`progress_line` 은 맡긴 실행의 마지막 중간 안내(`message.interim`) 한 줄이다.** 줄바꿈과 겹친 공백을 하나로 줄이고 평문 200자나 UTF-8 700바이트에서 자른다. 바이트 상한은 암호문이 칸에 들게 한다. 맡긴 일 카드가 진행 중이거나 확인 필요일 때 그 한 줄로 보인다. Hermes 의 `/v1/runs` 에서 안내가 오지 않으면 칸이 비고, 카드는 마지막 도구 사건으로 정한 문구로 보인다([`docs/features/chat/mobile-default-chat/design.md`](../../docs/features/chat/mobile-default-chat/design.md) 의 「갱신 문구(PR3)」).
실행이 도는 동안(`status = 'RUNNING'`)에만 조건부 update 로 덮어 적고, 끝난 뒤에는 바꾸지 않는다. 엔티티는 `insertable = false, updatable = false` 로만 매핑해 다른 흐름의 엔티티 저장이 이 값을 덮지 않는다. 읽고 쓰는 곳은 `ExecutionProgress` 다.
`progress_key_id` 가 있으면 암호문이고 AAD 는 `agent_execution:<id>:progress:user:<user_id>` 다. 대화 purge 는 두 칸을 함께 NULL 로 비운다. 대화 turn 의 루트 실행에는 적지 않는다. 그 안내는 화면에 바로 흘러가기 때문이다.

**`task_title` 은 맡긴 일 카드에 보이는 작업 이름이다.** `agent_delegate` 의 선택 인자 `title`(공백을 하나로 줄이고 30자에서 자름)을 맡긴 실행 줄에 비어 있을 때만 한 번 적는다. 같은 호출이 다시 와도 앞의 이름을 덮지 않는다. 카드는 이름이 있으면 그것을, 없으면 맡은 에이전트 이름을 보인다([`docs/features/connectors/purchase-flow/design.md`](../../docs/features/connectors/purchase-flow/design.md) 의 "PR5 진행 표시").
`task_title_key_id` 가 있으면 암호문이고 AAD 는 `agent_execution:<id>:task_title:user:<user_id>` 다. 엔티티는 `insertable = false, updatable = false` 로만 매핑하고 읽고 쓰는 곳은 `ExecutionProgress` 다. 대화 purge 는 `progress_line` 과 함께 두 칸을 NULL 로 비운다.

**`subtask_id` 는 그 실행이 속한 하위 작업(`delegated_subtask.id`)이다.** 하위 작업 자신의 실행과 그 안에서 다시 맡긴 실행(손자)에 모두 적는다. 하위 작업 자신의 실행은 줄이 생긴 직후, 손자는 사용자 한도 판정과 같은 잠금 안에서 줄을 저장한 직후 `SubtaskExecutionRepository` 의 조건부 update 로 한 번 적고 바꾸지 않는다. 엔티티는 `insertable = false, updatable = false` 로만 매핑한다. 색인이 있다. 예약 작업과 아침 브리핑의 위임이 물어 일이 생기면 위임과 그 자손의 빈 칸에 함께 적는다. 이후 자식을 시작할 때는 한도 판정과 번호 기록에 같은 사용자 잠금 안에서 읽은 부모의 번호를 쓴다. 하위 작업 4자리 셈과 루트당 위임 한도, 위임 결과 전달(이 칸이 빈 줄만 전한다)이 읽는다([큰 작업 카드 설계](../../docs/features/agent/multi-task-card/design.md) 의 "하위 작업 줄").

**`ask_text`, `ask_key_id`, `asked_at`, `ask_notified_at`, `ask_answered_at` 은 맡은 실행이 사람에게 올린 질문 카드와 그 답이다.** 물은 실행 하나에 질문 하나라 그 실행 줄에 둔다. `ask_text` 는 `{"version":1,"questions":[...],"answers":[[...]],"saves":[...]}` 모양의 JSON 이고 `answers` 는 답한 뒤에만 있다. `saves` 는 고르면 기억에 남길 선택지의 내용, 바꿀 기존 기억의 번호와 판, 고른 뒤의 결과다. `ask_key_id` 가 있으면 암호문이고 AAD 는 `agent_execution:<id>:ask:user:<user_id>` 다.
`asked_at` 은 질문을 올릴 때, `ask_notified_at` 은 질문 알림을 만들 때, `ask_answered_at` 은 답을 `ask_text` 와 함께 적을 때 각각 비어 있을 때만 조건부 update 로 한 번 적는다. 엔티티는 `ExecutionAsk` 로 `insertable = false, updatable = false` 로만 매핑하고 읽고 쓰는 곳은 `DelegatedAskRepository` 다. 질문의 상태(열림, 답함, 닫힘)는 칸을 따로 두지 않고 `ask_answered_at` 과 하위 작업 상태로 계산한다. 대화 purge 는 `ask_text`, `ask_key_id` 를 NULL 로 비우고 시각 칸은 남긴다([맡은 에이전트의 질문 카드 설계](../../docs/features/agent/delegated-ask/design.md) 의 "질문의 저장").

`browser_wait_at` 은 하위 작업의 실행이나 답을 받은 손자가 브라우저 차례에 막힌 채 끝난 시각이다. 하위 작업의 상태를 옮기는 트랜잭션에서 `SubtaskExecutionRepository.markBrowserWait` 가 비어 있는 칸에 한 번 적는다. 엔티티는 `ExecutionAsk` 에 읽기 전용으로 매핑한다. 이 칸에 시각이 있으면 손자는 이어 간 실행 수와 부모에게 넘길 결과에서 빼고, 하위 작업 자신의 실행은 결제 화면 정리를 마친 실행으로 세지 않는다.

**`unattended` 는 사람이 없는 실행인지다.** 예약 작업 turn, 먼저 살펴보기 turn, 사람이 없는 트리가 맡긴 일의 결과를 전하는 turn 이 참이다. turn 을 열어 줄을 만든 직후 Hermes 에 보내기 전에 적고 바꾸지 않는다. 엔티티에 칸이 없고 `AgentExecutionRepository` 의 쿼리로만 읽고 쓴다. 다른 흐름의 엔티티 저장이 이 값을 덮지 않게 한다. 도구 판정이 `attended_only` 도구를 거절할 때 트리 루트 줄의 이 값을 본다([ADR-20261110 / naver-shopping-connector](../../docs/adr/ADR-20261110-naver-shopping-connector.md)).
`CheckTrigger.unattended()` 와 이름이 같지만 뜻이 다르다. 그 값은 단추로 연 살펴보기(`MANUAL`)를 거짓으로 두고, 이 칸은 살펴보기 turn 을 모두 참으로 둔다. 이 칸이 생기기 전의 줄은 거짓이다.

**`from_unattended_work` 는 사람이 시작하지 않은 일에서 나온 실행인지다.** 예약 작업, 먼저 살펴보기, 하루 정리가 참이고, 하위 실행과 이어 가는 답, 결과 답은 앞 실행의 값을 물려받는다. `unattended` 와 달리 질문을 올려 따로 도는 일과 로그인 뒤 이어 가는 답도 안다. 실행 줄을 저장할 때 한 번 적고 바꾸지 않는다(`updatable = false`). 이 칸이 생기기 전의 줄은 비어 있고, 읽는 곳은 `unattended` 와 트리 루트로 정하는 `AgentExecution.startedFromUnattendedWork` 를 쓴다. 이어서 할 일 습관 문서를 받는지와 되풀이한 부탁을 셀 때 쓰고 도구 판정에는 쓰지 않는다. 부탁을 셀 때는 거짓인 줄만 세고 빈 줄은 세지 않는다([이어서 할 일 설계](../../docs/features/proactive/next-step-habit/design.md) 의 "사람이 시작한 일인지 판정하기", [되풀이한 부탁의 예약 제안 설계](../../docs/features/proactive/repeat-schedule/design.md) 의 "입력").

**`quota_scope` 는 하루 한도의 어느 쪽에 드는 실행인지다.** `SHARED` 는 공용 계정, `EVALUATION` 은 품질 평가, `PERSONAL` 은 자기 구독이다. 오늘 금액은 `SHARED` 만 센다. 부모나 원래 실행에서 이어받는 것은 평가인지뿐이고, 그 밖에는 그 실행이 실제로 쓰는 계정을 적는다. 실행 줄을 저장할 때 한 번 적고 바꾸지 않는다(`updatable = false`). 이 칸이 생기기 전의 줄과 모델을 정하지 못하고 끝난 줄은 비어 있고 세지 않는다([하루 한도 설계](../../docs/features/admin/usage-daily-quota/design.md) 의 "저장").

**`view_only` 는 사용자가 없을 때 돌아 바깥 서비스를 보기만 하는 실행인지다.** 예약 작업과 사용자가 없을 때 도는 살펴보기가 참이고, 사용자가 단추로 연 살펴보기(`MANUAL`)와 대화는 거짓이다. 하위 실행, 로그인 뒤 이어 가는 답, 카드를 그만둔 뒤의 마무리 답, 맡긴 일의 결과를 전하는 답은 앞 실행의 값을 물려받는다. 예약 지시를 사용자가 다시 시도한 답은 참이다. 단추로 하던 일을 이어 간 답은 그 일을 연 실행의 값이고, 그 실행을 확인하지 못하면 참이다. 사용자가 단추로 결과를 다시 전하는 답도 같다. 실행 줄을 저장할 때 한 번 적고 바꾸지 않는다(`updatable = false`). 이 칸이 생기기 전의 줄은 비어 있고, 읽는 `UnattendedOrigins.viewOnly` 가 트리 루트의 `unattended` 로 정한다. 지시문에 보기만 하는 기준을 넣을지와, 플러그인 쓰기를 거절할지에 쓴다. 보기만 하는 실행에서 나온 하위 작업은 사람이 질문에 답하거나 계획 카드에서 시작해도 참이다([기본 열린 도구 설계](../../docs/features/agent/open-agent-tools/design.md)의 "제안만 하는 실행", [ADR-20261203 / unattended-tools](../../docs/adr/ADR-20261203-unattended-tools.md)).

**`login_judge` 는 Control Plane 이 부르는 판단 실행인지다.** 로그인 화면 판단 실행과 답 중 글 판단 실행이 쓰고 칸 이름은 그대로 둔다. 답 중 글 판단 줄은 `agent_id` 는 원래 에이전트 번호이고 `conversation_id` 는 비며 부모와 루트가 그 글을 보낼 때 돌던 turn 의 루트 실행이며, session 은 `mid-turn-judge-` 로 시작하고 원래 에이전트 profile 에서 돈다. 사용자 실행 한도는 판단 표시가 있고 답 중 글 판단 session 인 줄(실행 전 실패와 이전 버전의 에이전트 없는 판단 줄 포함)을 세지 않는다([답 중 글 판단 설계](../../docs/features/chat/mid-turn-message/design.md) 의 "판단 호출"). 로그인 판단은 Control Plane 이 정한 session(`login-judge-` 로 시작)으로 돌며 원래 실행과 루트를 부모와 루트로 기록한 대화 없는 실행이고, 줄을 만든 뒤 Hermes 에 보내기 전에 참으로 적고 바꾸지 않는다. 도는 판단은 일반 실행과 같은 도구 권한을 갖고, 끝난 판단 session 의 도구 호출은 거절한다. **`judge_purged_at` 은 그 판단 실행의 Hermes session 과 기록 파일, 요청 덤프를 지운 때다.** 비어 있는 끝난 판단 줄은 점검이 다시 지운다. 두 칸 모두 실행 엔티티에 칸이 없고 같은 테이블의 읽기 전용 모양 `LoginJudgeMark` 와 `LoginJudgeExecutionRepository` 의 쿼리로만 읽고 쓴다. 뜻과 흐름은 [in-chat-login 설계](../../docs/features/browser/in-chat-login/design.md) 의 "PR8 판단 호출" 과 "실패와 일관성" 이 갖는다.

**`task_outcome` 과 `task_ended_at` 은 사 달라고 맡긴 구매 일 하나의 판정이다.** 그 일의 첫 turn 루트 실행 줄에만 있다. 판정 작업(`quality.taskoutcome` 의 `TaskOutcomeJob`)이 일이 끝나고 하루가 지난 뒤 두 칸이 비어 있을 때만 조건부 UPDATE 로 한 번 적고 엔티티 저장은 덮지 않는다(`insertable = false, updatable = false`).

- `task_outcome` 은 JSON 글(`VARCHAR(1024)`)이다. 모양은 `{v, connector, outcome, tokens, executionCount, toolBlocked, workaroundDone, playbook, endedAt}` 이고 뜻과 판정 표는 [작업 지식 설계](../../docs/features/memory/task-knowledge/design.md) 의 "구매 일 판정(PR1)" 이 갖는다. H2 에 JSON 함수가 없어 JSON 타입과 생성 컬럼을 쓰지 않는다
- `task_ended_at` 은 그 일이 끝난 시각이고 `endedAt` 과 같다. 관리자 품질 화면의 주별 집계가 이 칸의 색인으로 찾는다
- 비어 있으면 판정하지 않았거나 구매 일의 첫 turn 이 아니다. 사람이 없는 실행과 평가 전용 사용자의 일은 판정하지 않는다

**`question_message_id` 는 그 실행이 답하는 `USER` 메시지 번호다.** 새 질문과 다시 시도의 실행, `/` 스킬로 맡긴 실행에 있고, 로그인을 마친 뒤 이어 가는 turn 의 실행은 원래 turn 의 질문을 그대로 이어받는다. 예약 작업이 연 turn, 먼저 살펴보기, 맡긴 일의 결과를 전하는 turn, 에이전트가 맡겨서 도는 실행은 비어 있다. 예약 작업의 지시도 `USER` 메시지로 저장되므로, 그 지시를 사용자가 다시 시도한 실행과 예약 작업이 `/` 스킬로 맡긴 실행도 이 칸을 갖는다. 그래서 이 칸이 있다고 사람이 시작한 실행은 아니다. 사람이 시작했는지는 `from_unattended_work` 로 본다.
기억과 지식 문서의 출처 표시(`UNATTENDED`, `EXTERNAL`)를 이 칸으로 정한다([ADR-20261204 / memory-auto-save](../../docs/adr/ADR-20261204-memory-auto-save.md)).

- 비어 있을 때만 `ExecutionQuestionRepository` 의 조건부 update 로 채우고 엔티티 저장에서는 빠진다(`updatable = false`). 칸을 채우지 못해도 turn 은 계속하고, 그 실행이 남긴 기억에는 `UNATTENDED` 표시가 붙는다
- 외래 키를 걸지 않는다. 읽는 쪽(`TurnQuestions`)은 메시지가 없거나, `USER` 가 아니거나, 그 실행의 사용자가 보낸 것이 아니면 없는 것으로 본다
- 같은 session 시작 뒤 질문이 없는 루트 실행이 대화에 있으면 그 뒤 그 대화에서 남긴 기억에 `EXTERNAL` 표시가 붙는다. 판정은 [`docs/features/memory/memory/flow.md`](../../docs/features/memory/memory/flow.md) 의 "출처 표시" 가 갖는다
- 대화를 정리하면 이 칸을 비운다. 값은 번호뿐이지만 정리한 대화의 메시지를 가리키지 않게 한다
- 옛 `execution_question` 테이블은 지웠다. `V20261102053011` 이 그 줄을 이 칸으로 옮겼고, 배포를 확인한 뒤 `V20261102074318` 이 직전 이미지가 옛 테이블에만 쓴 질문을 다시 옮긴 다음 `V20261102074322` 가 테이블을 지웠다([ADR-20261202 / table-drop-steps](adr/ADR-20261202-table-drop-steps.md)). 다시 옮길 때 이미 정리한 대화(`conversation.purged_at` 이 있는)의 실행은 옮기지 않고 그 실행의 칸을 비운다. 직전 이미지로 되돌린 동안 옛 코드가 정리한 대화에 앞서 옮긴 값이 남아 있을 수 있어서다. 질문이 없는 실행이 있어 이 칸은 NULL 을 허용한다

**`response_` 로 시작하는 칸은 사람이 보낸 대화 turn 과 평가 문항의 응답 시간이다.** 쓰는 때와 묶음의 뜻은 [응답 시간 추이 설계](../../docs/features/admin/response-time-trends/design.md) 가 갖는다. 이 칸이 생기기 전의 실행은 비어 있고 채우지 않는다.

- 실행 엔티티에 두지 않고 같은 표를 보는 읽기 전용 모양 `ResponseTimeRecord` 로만 읽는다. 쓰기는 `ResponseTimeRepository` 의 조건부 UPDATE 로 칸마다 비어 있을 때 한 번만 한다. 다른 흐름의 엔티티 저장이 덮지 않는다
- `response_scope` 는 측정을 열 때 정한다. 사람이 보낸 turn 과 답을 받지 못한 질문의 다시 시도는 `CHAT`, 실행의 사용자가 평가 전용(`app_user.evaluation`)이면 `EVAL` 이다. 비면 재지 않은 실행이다. `response_time_version` 은 측정 정의의 버전이다
- `response_started_at` 은 사용자가 질문을 보낸 때, `response_first_display_at` 은 비서가 낸 첫 표시, `response_first_answer_at` 은 답 글의 첫 조각, `response_answered_at` 은 성공한 답을 저장한 때다. 시각이 없으면 비워 두고 0 으로 채우지 않는다
- `response_prep_json` 은 제출까지 준비 시간 칸(`wait`, `summary`, `save`, `context`, `memory`, `tier`, `other`, `total`, 밀리초)이고 칸 합이 `total` 이다. `summary` 는 하루 첫 메시지에서 앞 대화를 요약한 시간이고, 이 칸이 생기기 전 실행에는 없다. 제출하지 못한 실행은 비어 있다
- `response_kind`, `response_outcome`, `response_done_at`, `response_seq_all`, `response_seq_tier` 는 묶음에 넣을 때 사용자 행 잠금 안에서 함께 적는다. `CHAT` 만 순번을 받는다. `(user_id, response_kind, response_seq_all)` 과 `(user_id, response_kind, model_tier, response_seq_tier)` 가 유일하다. `(response_scope, response_done_at)` 색인으로 아직 묶음에 넣지 않은 실행을 찾는다
- `response_time_all_model_calls_json`, `response_time_tier_model_calls_json` 은 묶음의 20번째 실행에만, 마감 뒤 한 번 적는 그 묶음의 모델 왕복과 도구 시간 집계다. 도구 시간과 도구 설명을 읽은 왕복 수는 그 값이 생기기 전에 적은 집계에 없다. 시각과 토큰 수만 담고 대화 내용은 담지 않는다. 대화를 지워도 남는다

토큰 수는 실행 한 번의 **합계**다. 자식 실행의 토큰은 부모의 합계에 들어 있지 않다([`hermes/docs/contract/delegation.md`](../../hermes/docs/contract/delegation.md#자식-session-으로-결과와-토큰을-보완한다) 의 "자식 session 으로 결과와 토큰을 보완한다").
그래서 부모와 자식을 더한 합계는 실행 트리의 줄과, 실행 줄이 없는 native 자식의 `subagent_usage_job` 줄을 더해 만든다. 어느 줄도 두 번 세지 않는다.
**`runtime` 은 그 실행이 돈 Agent Runtime 이다.** 시작할 때 에이전트의 값을 옮겨 적고 바꾸지 않는다. `profile_name` 은 그 런타임의 격리 단위라, Hermes 가 아닌 런타임의 줄에는 profile 이름이 아니라 주인마다 다른 단위 이름이 있다. 이미 보낸 실행의 조회와 중지는 이 두 칸으로 대상을 만든다. 이 칸이 생기기 전의 줄은 `HERMES` 다. 값은 `HERMES` 와 `ACP` 다. 옛 `ZEROCLAW` 줄은 `V20261105074452` 가 `ACP` 로 바꿨다.

**`token_source` 는 쓰지 않는 칸이다.** `V20261105074451` 이 ZeroClaw 의 토큰 출처를 적으려고 더했다가 방향 전환([런타임 추상화 스펙](../../docs/features/platform/runtime-abstraction/spec.md) DECISION25)으로 그 코드를 지웠다. 이미 적용된 마이그레이션을 지우면 Flyway 체크섬이 깨지고, 비어 있는 NULL 칸이라 지우는 마이그레이션을 따로 두지 않는다. 엔티티와 쿼리는 이 칸을 읽거나 쓰지 않는다.

`hermes_session_id` 와 `status` 에 함께 색인을 둔다. 최상위 session 의 MCP 호출과 최상위 자식의 등록마다 서명한 루트 session 과 `profile_name` 으로 도는 실행을 찾기 때문이다([ADR-032](adr/ADR-032-mcp-토큰은-profile-을-증명하고-실제-사용자는-부모-실행에서-정한다.md)).
그 session 을 가진 도는 실행이 둘 이상이면 어느 쪽도 부모로 쓰지 않고 거절한다. 대화 하나에는 도는 turn 이 하나뿐이라 보통 생기지 않는다.

`conversation_id` 와 `started_at` 에 함께 색인을 둔다. 할 일 판정이 기본 대화의 바로 앞 session 을 찾을 때 그 대화의 루트 실행을 시작 시각 내림차순으로 읽기 때문이다([확인 카드 설계](../../docs/features/proactive/follow-up-confirm-card/design.md) 의 "실행 나누기").

#### 사건 관측 범위

`event_observation` 은 이 실행의 사건을 끝까지 받았는지다. 실행 성공과 자식 비용 확정 여부와는 별개다.

| 경우 | 값 |
| --- | --- |
| Hermes 에 제출하지 않는 합성 루트 | `UNKNOWN` |
| 사건을 수집하지 않는 FOS 위임 | `INCOMPLETE` 로 남는다 |
| 종료 사건을 받고 스트림이 정상으로 닫혔다 | `OBSERVED` |
| 종료 사건 없는 조기 EOF, 읽기나 사건 저장 실패, 대기 상한이나 중지 유예 종료 | `INCOMPLETE`. 뒤늦은 스트림 종료로 지우지 않는다 |
| 기동할 때 `OBSERVING` 으로 남았다 | 남은 실행을 잡을 때 `INCOMPLETE` 로 바꾼다. 답과 확인한 사용량은 보존한다 |

월 합계는 끝난 `INCOMPLETE` 실행만 경고 수로 세고 관리자에게만 보낸다. 자식 건수나 비용에 더하지 않는다.
마이그레이션 이전의 `UNKNOWN` 실행은 경고 수에서 뺀다. 관측 여부를 추정하지 않고, 과거 실행이 배포 직후 경고 수를 채우지 않게 하기 위해서다.

#### 끝나지 않은 실행

`RUNNING` 인 줄은 사용량 목록에 「도는 중」으로 보이고 월 비용 합계에서는 뺀다. 빼지 않으면 「가격을 찾지 못한 실행」 으로 세어져, 아직 안 끝난 것과 가격을 모르는 것이 한 숫자에 섞인다.
기동할 때 `RUNNING` 으로 남은 줄은 Hermes 에 물어 정한다. 절차는 [`docs/features/chat/chat/flow.md`](../../docs/features/chat/chat/flow.md) 의 "기동할 때 남은 실행 정리" 가 갖는다.
그 경로가 실패로 적을 때 쓰는 `error_code` 의 뜻은 [ADR-061](adr/ADR-061-control-plane-이-다시-뜨면-남은-실행의-상태를-hermes-에-물어-정하고-아직-도는-실행에는-다시-붙는다.md) 이 갖고, 모두 사용량 목록에서 "중간에 중단됨" 으로 보인다.

### execution_event

실행 하나가 도는 동안 일어난 일을 우리 이름으로 옮겨 적은 것이다. Hermes 가 보낸 원래 payload 를 통째로 넣지 않는다.
`tool_name` 은 붙은 플러그인 서버의 도구면 Hermes 등록 이름 `mcp__<서버>__<도구>` 다.
`detail` 은 도구 사건이면 비밀값과 UUID 를 가린 뒤 저장하고(ADR-047), 응답에는 ADR-038 이 정한 사람에게만 싣는다. 에이전트에 붙은 플러그인 서버의 도구 내용은 전체를 가린다.
**`subagent_name`은 이름, `subagent_id`, `goal` 순서로 채운다.** 이름이 없는 사건의 `preview` 에서 이름처럼 보이는 글자를 뽑아 채우지 않는다. 그것이 실제 이름인지 우리가 만든 것인지 구분할 수 없기 때문이다.
**`hermes_session_id`, `model`, 토큰은 SSE 또는 종료된 자식 session 조회에서 확인한 값이다.** 어느 칸이 오는지는 [`hermes/docs/contract/delegation.md`](../../hermes/docs/contract/delegation.md#자식-토큰을-sse-로-받을-수-있다) 의 "자식 토큰을 SSE 로 받을 수 있다" 가 갖는다. 제공하지 않는 버전에서는 이 칸들이 비고 `detail` 에 `preview` 가 들어간다.
이 토큰은 화면이 하위 에이전트가 무엇을 썼는지 보이는 데만 쓰고 사용량 합계에 더하지 않는다.
부모가 끝난 뒤에도 완료 사건이 없으면 재조회로 보완한다. `(execution_id, completed_child_session_id)` 가 유일해 같은 자식 완료를 두 번 저장하지 않는다. 이 칸이 생기기 전의 중복 완료 사건은 최신 한 줄에만 키가 있다.
`PROVIDER_SWITCHED` 는 옛 실행에만 남은 값이고, 지금은 이 값을 적는 경로가 없다.
`INTENT_JUDGED` 는 답 중 글 판단 줄에 하나 적는 판단 결과다. `detail` 은 판단한 대기 글 번호, 모델이 낸 값(`intent`, `ambiguous`, `target`, `card`, `followUp`), 실제로 한 것(`applied`), 실패 사유(`failure`), 걸린 시간(`elapsedMs`)의 JSON 이고 사용자 글을 넣지 않는다. `event_type` 이 `VARCHAR(40)` 이라 마이그레이션이 없다([답 중 글 판단 설계](../../docs/features/chat/mid-turn-message/design.md) 의 "판단 기록").
**`tool_call_id`, `error_type`, `error_summary` 는 도구 사건의 호출 번호와 실패한 도구의 오류다.** 호출 번호는 Hermes 사건의 `tool_call_id` 이고 128자를 넘으면 적지 않는다. 오류 두 칸은 fos-ctx plugin 이 `post_tool_call` 에서 보낸 기록을 사건의 실패 표시가 참인 `TOOL_COMPLETED` 줄에만 옮긴 값이다. 오류 종류는 받은 값을 64자로 자르고, 오류 요약은 `ToolDetailRedactor.redactError` 로 가린 뒤 200자로 자른다. 플러그인 도구, 플러그인 호출 뒤 도구, 내용을 남기지 않는 도구는 원문 대신 가린 까닭을 요약에 적고, 오류 글이 없던 실패는 `[오류 글 없음]` 이다. 서버가 거절한 화면 도구의 요약은 거절한 까닭의 정해 둔 코드이고 plugin 기록이 덮지 않는다. 오류 두 칸은 `ADMIN` 에게만 응답에 넣고, 대화를 지우면 요약을 `detail` 과 함께 비운다. 흐름은 [`docs/features/agent/run-trace/design.md`](../../docs/features/agent/run-trace/design.md) 가 갖는다.
**`failed_arguments` 는 실패한 도구 호출의 인자를 가린 글이다.** fos-ctx plugin 이 실패한 기록에만 보낸 인자 JSON 을 `ToolDetailRedactor.redactFailedArguments` 로 비밀값(다른 경로보다 넓은 칸 이름 규칙), 계좌와 카드 칸, 토큰 모양, UUID, 개인 식별 값 형식을 가린 뒤 2,000자로 자른다. 오류 두 칸과 같은 줄(실패 표시가 참이고 막힌 줄이 아닌 `TOOL_COMPLETED`)에만 적는다. 실행 기록에 내용을 남기지 않는 도구와 선언을 찾지 못한 플러그인 도구는 가린 까닭만 적는다. 플러그인이 비밀 인자를 선언한 도구는 값을 모두 가리고 칸 이름과 배열의 모양만 적는다. 모델이 만든 글이라 "본문 칸과 운영 조회" 의 본문 칸이고, 응답에 넣지 않으며, 대화를 지우면 비운다. 규칙은 같은 설계의 "실패한 호출의 인자" 가 갖는다.
Control Plane 이 막은 도구의 완료 줄은 오류 종류가 `policy_blocked` 이고, 요약은 연결 상태나 플러그인이 선언한 거절 코드만 적는다. 응답은 이 줄에 `blocked` 표시를 모두에게 넣는다. 흐름은 [`docs/features/agent/run-trace/flow.md`](../../docs/features/agent/run-trace/flow.md) 의 "막힌 도구 호출" 절이 갖는다.

**`called_tool_name` 은 중계 도구 `tool_call` 줄이 실제로 부른 도구의 등록 이름이다.** Hermes 사건은 다리 이름 `tool_call` 만 보내고, 실제 이름은 같은 plugin 기록에만 온다. 그 기록을 `TOOL_COMPLETED` 줄에 옮길 때 함께 적는다. 다른 도구 줄과 기록이 오지 않은 줄, 128자를 넘는 이름은 비어 있다. 모델의 인자가 아니라 hook 이 본 등록 이름이라 도구 이름 칸처럼 모두에게 응답에 넣는다. 화면은 "찾은 도구를 썼어요" 대신 이 도구의 이름을 보인다([`docs/features/chat/chat/flow.md`](../../docs/features/chat/chat/flow.md) 의 "작업 과정에 보이는 근거").
**`described_tool_names` 는 도구 설명 읽기 `tool_describe` 줄이 설명을 요청한 도구 이름의 JSON 배열 글이다.** Hermes 사건은 다리 이름 `tool_describe` 만 보내고, 요청한 이름은 fos-ctx 의 도구 기록에만 온다([fos-ctx 의 "도구 기록을 보낸다"](../../hermes/plugins/fos-ctx/README.md#도구-기록을-보낸다)). 그 기록을 `TOOL_COMPLETED` 줄에 옮길 때 함께 적는다. 모델이 넣은 인자라 `[A-Za-z0-9_.:-]` 128자까지의 이름만 겹침 없이 10개까지 남긴다. 다른 도구 줄과 이 칸이 없는 옛 plugin 의 기록이 온 줄은 비어 있고, 남길 이름이 없던 기록은 `[]` 이다. 실제로 부른 도구가 아니라서 `called_tool_name` 에 적지 않는다. 그 칸은 화면 문구와 도구 집계가 부른 도구로 읽는다. 설명을 읽고도 그 도구를 부르지 않은 횟수를 세는 측정용이라 응답에 넣지 않는다. 본문 칸(`detail`)과 달리 운영 조회 계정이 읽는 칸이며, 평가와 예약 실행을 포함해 도구 사용량을 측정할 수 있도록 대화 본문을 정리한 뒤에도 남긴다.
실패한 `tool_describe` 줄에도 요청한 이름이 남으므로, 측정은 `failed` 가 거짓인 줄만 센다.
**`purpose_text`, `purpose_key_id` 는 Control Plane 브라우저 도구가 받은 조작 목적이다.** 열기, 읽기, 누르기, 조작 도구의 선택 인자 `purpose` 를 비밀값 규칙과 개인 식별 값 형식으로 가리고 평문 80자에서 자른 뒤, 그 호출의 `TOOL_COMPLETED` 줄을 저장한 다음 전용 update 로 한 번 적는다. AAD 에 줄 번호가 들어 저장 전에는 쓸 수 없어 엔티티는 읽기 전용으로 매핑한다. 지운 대화의 실행 줄에는 적지 않고, 대화를 지우면 비운다. 플러그인 도구와 목적을 받지 않은 줄은 비어 있다. 흐름은 [큰 작업 카드 설계](../../docs/features/agent/multi-task-card/design.md) 의 "작업 과정과 조작 수" 가 갖는다.
**`MODEL_CALL`, `MODEL_TURN_END` 줄은 profile 플러그인이 보낸 모델 왕복과 턴 종료 표식이다.** 계약은 [fos-ctx 의 "모델 왕복을 보낸다"](../../hermes/plugins/fos-ctx/README.md#모델-왕복을-보낸다), 쓰임은 [응답 시간 추이 설계](../../docs/features/admin/response-time-trends/design.md) 가 갖는다.
`hermes_session_id` 는 모델을 부른 실제 session 이고, `model_child_session` 은 등록된 Hermes 하위 에이전트 session 이면 참, 실행의 루트 session 이면 거짓이다. `model_turn_key` 와 `model_request_key` 는 Hermes 턴과 요청 ID 의 SHA-256 이고 종료 표식의 요청 키는 `end` 다. `(execution_id, hermes_session_id, model_turn_key, model_request_key)` 가 유일해 늦거나 겹쳐 온 기록을 한 번만 남기고, 받기는 실행 줄을 잠근 트랜잭션에서 한다.
왕복 줄은 `model_call_sequence`, `occurred_at`(끝난 시각), `duration_ms`, `input_tokens`(캐시를 더한 전체 입력), `output_tokens`, `cache_read_tokens`(null 은 모름) 를, 종료 표식은 `model_calls_expected`(그 턴의 고유 응답 수, 0 포함) 를 적는다. `received_at` 은 Control Plane 이 받은 시각이라 묶음 마감과 비교한다.
왕복 줄의 `detail` 은 따로 된 칸이 없는 수치의 JSON 이다. `reasoningTokens`(추론 토큰), `cacheWriteTokens`(캐시 쓰기 토큰), `describeCalls`(그 응답이 부른 `tool_describe` 수)이고 null 은 모름이다. 대화 내용이 없어 대화를 지워도 비우지 않는다.
**이 줄의 `sequence` 는 0 아래로 하나씩 내려가는 음수다.** 실시간 사건은 스트림이 메모리에서 양수 번호를 매기므로, 실행 중에 도착한 이 줄이 양수를 먼저 쓰면 다음 사건 저장이 `uk_execution_event_seq` 에 걸린다. 작업 과정과 실행 트리를 읽는 `findByExecutionIdInOrderByExecutionIdAscSequenceAsc` 는 이 두 종류를 빼고 읽는다.
**`LOGIN_KEPT` 줄은 그 실행이 넘긴 로그인에서 서버가 로그인 상태 유지를 켠 사이트 하나다.** `detail` 은 `{"site":"<등록 도메인>"}` 이고 사용자 값을 넣지 않는다. 쓰임은 [로그인 상태 오래 유지하기 설계](../../docs/features/browser/login-keep/design.md) 의 "켠 사실의 기록" 이 갖는다. 실행 중에 적을 수 있어 모델 왕복 줄과 같은 음수 `sequence` 를 실행 줄을 잠근 트랜잭션에서 받고, 작업 과정과 실행 트리 읽기와 마지막 트리 사건 번호(`lastTreeEventId`)에서 뺀다.
**`CARRIED_MESSAGE` 줄은 앞 turn 에 들어가지 못하고 넘어와 그 실행을 함께 연 사용자 말풍선 하나다.** `detail` 은 그 메시지 번호다. `question_message_id` 로 이은 말풍선은 적지 않는다. `LOGIN_KEPT` 와 같은 음수 `sequence` 를 쓰고 같은 읽기에서 뺀다. 대화를 지우면 `detail` 을 비운다.

**`INSTRUCTIONS_SENT` 줄은 응답 시간을 재는 대화 실행이 런타임에 보낸 지침 전체의 지문과 절별 글자 수다.** `detail` 은 `{"hash", "chars", "sections": [["<절 이름>", <글자 수>], ...]}` 이고 지침 본문과 사용자가 적은 제목을 넣지 않는다. 절은 코드가 아는 제목에서만 나누고, 모르는 제목과 제목 없이 덧붙은 글(오늘 날짜 줄 등)은 바로 앞 절에 든다. 한 줄이 `detail` 길이를 넘으면 절을 여러 줄로 나누고 지문과 전체 글자 수는 줄마다 같다. `LOGIN_KEPT` 와 같은 음수 `sequence` 를 쓰고 같은 읽기에서 뺀다. 대화를 지워도 비우지 않는다. 적지 못해도 실행은 그대로 간다.

맡긴 자식 실행은 성공을 먼저 기록한 뒤에도 같은 실행의 시작 줄과 호출 번호가 맞는 도구 완료를 짧게 더 받는다. 이 완료 줄의 `sequence` 는 실행 종료 줄보다 뒤에 온다. 수집 범위는 [자식 실행 설계](../../docs/features/chat/assistant-hub/design.md#실패와-일관성)가 갖는다.

### subagent_usage_job

native 자식 한 명의 사용량 원장 줄이자, 그 사용량을 session 에서 조회하는 작업이다([ADR-062](adr/ADR-062-native-하위-에이전트의-사용량과-금액은-재조회-작업-행에-적어-합계에-더한다.md)).
재조회와 합계 규칙은 [모델 단계와 실행 기록](../../docs/features/admin/model-usage/flow.md) 의 "비동기 자식 사용량" 이 정한다.

- `(execution_id, child_session_id)` 가 유일하다. 사용자, 에이전트, 달은 부모 실행에서 얻고 여기 다시 적지 않는다
- `provider` 는 session 응답이 주지 않으면 대시보드 plugin 에서 읽고([ADR-067](adr/ADR-067-native-하위-에이전트의-provider-는-대시보드-plugin-이-session-저장소에서-읽어-준다.md)), 거기서도 읽지 못하면 비운다. 부모의 값으로 채우지 않는다
- 입력 토큰은 일반 입력, cache 읽기, cache 쓰기의 셋으로 나눠 적는다. 합계에 더할 때는 셋을 합쳐 부모의 `input_tokens` 와 같은 뜻으로 맞춘다
- `actual_cost_micros` 는 부모 실행의 `cost_mode` 가 `API` 일 때만 환산액과 같은 값이다

### execution_skill_use

실행 하나에서 스킬 하나가 쓰인 것이 한 행이고, 스킬 호출 이력의 원천이다.
`(execution_id, skill_name, source)` 에 유일 제약이 있어 한 실행에서 모델이 같은 스킬을 여러 번 읽어도 한 행이다. 호출 횟수는 실행 수로 센다.
`MODEL` 행은 실행 사건에 스킬 이름이 실려 올 때만 생긴다.
**스킬을 지워도 행은 남는다.** 이름으로 남아 지난 호출을 읽을 수 있다. 누가 어디까지 보는지는 [ADR-034](adr/ADR-034-올린-스킬은-control-plane-이-버전-디렉터리에-쓰고-hermes-는-읽기만-한다.md) 에 있다.

### hermes_session_binding

Hermes `delegate_task` 가 만든 하위 에이전트 session 이 어느 FOS 실행에서 시작됐는지 적는다. profile 플러그인이 `subagent_start` hook 에서 등록한다([ADR-037](adr/ADR-037-hermes-하위-에이전트-session-의-주인은-만들-때-등록한-줄로-정한다.md)).
**origin 과 사용자 칸은 바꾸지 않는다.** 같은 대화의 다음 turn 이 시작돼도 그 하위 에이전트는 처음 origin 실행에 속한다. 최상위 session 은 `agent_execution.hermes_session_id` 로 찾는다.
끝 소식과 결과 칸(`wake_eligible` 부터 `notice_message_id` 까지와 `stop_noticed_at`)은 Hermes 내장 위임의 결과로 부모 대화를 깨우는 데 쓴다([ADR-20261117 / native-delegation-wake](../../docs/adr/ADR-20261117-native-delegation-wake.md)). `wake_eligible` 은 등록할 때 한 번 정하고, 나머지는 조건부 update 로만 바꾼다. 칸의 뜻과 판정은 [에이전트 팀 설계](../../docs/features/agent/agent-team/design.md) 의 「PR6 내장 위임 결과」 가 갖는다.

- `goal_preview` 와 `result_text` 는 사용자 데이터 key 로 암호화하고 key 칸 `result_key_id` 하나를 함께 쓴다. AAD 는 `hermes_session_binding:<id>:<칸>:user:<user_id>` 다. 깨울 자식에만 차고, 깨울 자식은 늘 대화가 있다

- `user_id` 는 origin 실행의 `user_id` 이고 MCP 호출의 요청자다. `origin_execution_id` 는 끝난 실행이어도 된다. 이 실행이나 그 루트 실행이 `CANCELLED` 면 MCP 호출을 거절한다. `root_session_id` 가 MCP 호출의 서명한 루트와 달라도 거절한다
- `(profile_name, session_id)` 가 유일하다. session id 가 profile 사이에서 유일하다고 보장하지 않기 때문이다
- 하위 에이전트의 하위 에이전트는 부모 등록의 `origin_execution_id` 와 `user_id` 를 그대로 잇는다. 하위 에이전트 몫의 `agent_execution` 줄은 만들지 않는다
- 외래 키는 두지 않는다. 실행 줄과 사용자는 지우지 않고, 등록은 서버가 방금 읽은 실행에서 origin 과 사용자를 옮겨 적으므로 없는 실행을 가리키지 않는다

같은 등록이 다시 오거나 다른 origin 으로 올 때의 응답은 [`hermes/plugins/fos-ctx/README.md`](../../hermes/plugins/fos-ctx/README.md#하위-에이전트-session-등록-계약) 의 「하위 에이전트 session 등록 계약」 이 갖는다. 동시에 두 요청이 와서 유일 제약에 걸리면 먼저 저장된 줄을 다시 읽어 같은 규칙으로 판정한다.
Control Plane 이 다시 떠도 등록 줄은 그대로라, 이미 등록한 하위 에이전트는 계속 요청자를 찾는다. 기동 정리가 다시 붙은 실행의 run 이 새로 만든 최상위 자식도 등록되지만, 실패로 적힌 실행의 run 이 새로 만든 최상위 자식은 도는 부모가 없어 등록되지 않는다.

### delegated_subtask

`purchase_question_id`는 구매를 맡긴 원래 질문이다. 담당 경로는 이 하위 작업과 카드의 바인딩에 묶인다. `purchase_scope`는 조회(`LOOKUP`), 준비(`PREPARE`), 구매(`BUY`)를 구별한다. 두 칸이 비어 있거나 범위가 사라진 작업에는 구매 권한이 없다.

로그인 대기를 옮길 때 `login_wait_handoff_id`와 `login_wait_execution_id`에 새 카드의 공개 번호와 실행을 함께 기록한다. `LOGIN_EXPIRED`와 그 결과에 의존해 시작하지 못한 `SKIPPED`는 `login_expired_subtask_id`로 최초 만료 줄을 가리킨다. 만료 전이가 일을 마무리하면 모든 줄에 `work_finished_at`을 쓰고 첫 줄의 `work_finish_reason`만 `LOGIN_EXPIRED`로 둔다. 이때는 결과를 전달했다고 기록하지 않는다.

비서가 일 하나를 나눠 맡긴 하위 작업 한 줄이다. 일(카드 하나)의 값은 같은 일의 줄마다 적는다. 상태와 전이, 차례 정하기는 [큰 작업 카드 설계](../../docs/features/agent/multi-task-card/design.md) 의 "하위 작업 줄", "하위 작업의 상태", "차례 정하기" 가 갖는다.
실행 기록과 1:N 이고 시작 전 상태와 순서가 있어 실행 줄과 수명이 달라 따로 둔다("테이블을 추가하는 기준").

- `work_id` 는 그 일의 첫 줄 `id` 다. 첫 줄은 같은 트랜잭션에서 저장한 직후 적으므로 `(work_id, seq)` 는 유일 제약이 아니라 색인이다. 같은 요청이 다시 오면 `create_key`(요청 키와 순번) 유일 제약으로 먼저 저장된 일을 돌려준다
- `depends_on` 은 먼저 `SUCCEEDED` 가 되어야 하는 같은 일의 하위 작업 번호 JSON 배열이다
- `moved_at` 은 카드를 맨 아래로 옮길 기준 시각이다. 지금은 실행이 끝나 사람 손(넘기기, 승인, 질문, 상품 고르기)을 기다리며 `PAUSED` 가 된 마지막 시각이다. `PAUSED` 로 바꾸는 조건부 update 가 `paused_at` 과 함께 적고, 브라우저 차례 대기와 다시 줄 서기는 지우지 않는다. 카드 응답의 `movedAt` 이 이 값으로 사람 차례가 된 카드를 맨 아래로 옮긴다([카드 하나로 따라가기 설계](../../docs/features/agent/work-in-view/design.md) 의 "인터페이스와 데이터")
- `unattended_edit` 는 사람이 시작하지 않은 실행이 열린 일에 이 줄을 더하거나 다시 하게 했거나, 이 줄이 올린 질문에 대신 답했는지다. 다시 하거나 대신 답하면 그 뒤에 이어지는 줄에도 적는다. `origin_execution_id` 가 처음 맡긴 실행만 가리켜 따로 적는다. 참이면 이 줄의 실행에 `from_unattended_work` 를 참으로 적는다. 기본값은 거짓이고 한 번 참이면 되돌리지 않는다([이어서 할 일 습관 설계](../../docs/features/proactive/next-step-habit/design.md) 의 "사람이 시작한 일인지 판정하기")
- `quota_scope` 는 일을 받을 때 정한 하루 한도 구분이다. 품질 평가에서 나온 일만 `EVALUATION` 이고 그 밖의 줄은 비어 있다. `EVALUATION` 이면 이 줄의 실행과 결과를 전하는 답을 하루 한도에서 뺀다. 저장할 때 한 번 적고 바꾸지 않는다([하루 한도 설계](../../docs/features/admin/usage-daily-quota/design.md))
- `view_only_edit` 는 바깥 서비스를 보기만 하는 실행(`agent_execution.view_only`)이 이 줄을 더하거나 다시 하게 했거나, 이 줄의 질문에 대신 답했는지다. 뒤에 이어지는 줄에도 함께 적는다. 사용자가 단추로 연 살펴보기에서 이어 간 답은 `unattended_edit` 만 참으로 적는다. 참이면 이 줄의 실행이 보기만 하는 기준을 받는다. 기본값은 거짓이고 한 번 참이면 되돌리지 않는다([ADR-20261203 / unattended-tools](../../docs/adr/ADR-20261203-unattended-tools.md))
- `model_tier` 는 비서가 맡기며 고른 모델 단계다(`INSTANT`, `MEDIUM`, `HIGH`, `EXTRA_HIGH`, `PRO`). 다시 시도와 이어 가기도 이 단계로 돈다. 비어 있으면 맡긴 실행의 단계를 따른다. 범주는 적지 않고 맡긴 실행에서 찾는다. `replaces` 나 계획 고치기가 새 단계를 주면 바뀐다([큰 작업 카드 설계](../../docs/features/agent/multi-task-card/design.md) 의 "맡길 때 고르는 모델 단계")
- `start_failure_pending` 은 결과를 전할 실행 없이 시작에 실패한 일이면 첫 줄에서만 켠다. 개별 중지한 실행은 전달할 실행으로 세지 않는다. 결과를 처음 가져가는 쪽이 조건부 갱신으로 끈다. 기존 일은 기본값인 거짓을 유지한다. 기다리던 답이 직접 받으면 같은 갱신에서 `start_failure_receiver_id` 에 받은 실행 번호를 남긴다. 기존 일과 자동 전달은 비어 있다.
- `retry_count` 는 실패하거나 목표를 이루지 못한 시도 뒤에 까닭을 받아 다시 한 횟수다. 다시 줄 세우는 조건부 update(`retry`)가 상한(`assistant.delegation.subtask-max-retries`) 아래일 때만 올리고, 대화로 고쳐 다시 줄 서도 횟수를 유지한다. 규칙은 [큰 작업 카드 설계](../../docs/features/agent/multi-task-card/design.md) 의 "실패한 하위 작업 다시 하기" 가 갖는다
- `continue_dependents` 는 로그인 넘기기의 "그만할래요" 로 그 줄만 그만뒀는가다. 줄을 그만두는 조건부 update 가 상태와 함께 적고, 기본은 거짓이다. 참인 `STOPPED` 줄은 뒤에 이어지는 줄이 끝난 앞 작업으로 보아(`SubtaskStatus.forDependents`), 뒤 줄은 `STOPPED` 로 바뀌지 않고 그 앞 작업의 결과 없이 시작한다. 범위는 [대화 안 로그인 설계](../../docs/features/browser/in-chat-login/design.md) 의 "PR8 로그인에서 기다리던 작업만 그만두기" 가 갖는다
- `name_text`, `task_text`, `work_title_text`, `work_plan_text` 는 사용자 데이터 key 로 암호화하고 key 칸 `text_key_id` 하나를 함께 쓴다. AAD 는 `delegated_subtask:<id>:<name|task|title|work_plan_text>:user:<user_id>` 다
- 상태(`status`)는 `WAITING`, `RUNNING`, `PAUSED`, `BROWSER_WAIT`, `SUCCEEDED`, `FAILED`, `SKIPPED`, `STOPPED` 에 계획 카드의 두 값을 더한다. `PLANNED` 는 계획만 보인 줄이라 차례 정하기, 훑기의 실행 정리, 4자리 셈, 브라우저 차례가 보지 않는다. `UNSTARTED` 는 시작하지 않고 접은 끝 상태이고, 접을 때 `ended_at` 과 `work_finished_at` 을 함께 적어 일의 마무리와 결과 답을 거치지 않는다([계획 카드 설계](../../docs/features/agent/plan-preview/design.md) 의 "계획 저장")
- `work_plan_text` 는 계획 JSON(조건 질문, 비서가 대화에서 읽은 조건, 단계마다 한 줄 설명, 로그인 확인, 시작 때 확정한 조건, 최초 요청 원문 전달 여부, 로그인 확인 turn 번호)이다. 일의 값이라 같은 일의 줄마다 같은 값을 적고, 계획을 고치면 엔티티 저장으로 다시 감싼다. 계획 없이 만든 일은 비어 있다
- `planned_at` 은 계획을 마지막으로 만들거나 고친 시각이고 24시간 기한의 기준이다. 시작한 뒤에도 남아 계획으로 시작한 일인지 알린다. `start_requested_at` 은 계획을 시작해 대기열에 넣은 시각이다. 두 칸은 지금 상태를 조건으로 건 update 로만 바꾼다. 운영 조회 권한은 `work_plan_text` 를 뺀다
- `work_title_text` 는 일 이름이다. `agent_delegate_steps` 의 `title` 을 처음 저장할 때 같은 일의 줄마다 적고, 열린 일에 더하는 줄은 첫 줄의 이름을 적는다. 없으면 비어 있다
- `report_text` 는 하위 작업의 마지막 보고 JSON 이다. `agent_report` 는 가린 보고에 실행 번호와 시각을 넣고, `id`, `current_execution_id`, `RUNNING` 상태를 조건으로 갱신한다. 사용자 원문을 넘기지 못해 실행 전에 끝난 경우에는 같은 트랜잭션에서 `FAILED` 상태로 바꾸고, 해당 줄 번호와 `FAILED` 상태를 조건으로 실패 까닭과 시각을 적는다. 엔티티는 보고를 읽기만 한다. 데이터를 쓸 때 쓴 key 는 옆 칸 `report_key_id` 에 적고, AAD 는 `delegated_subtask:<id>:report:user:<user_id>` 다. 대화로 고쳐 다시 줄 서는 전이(`requeueAsNew`)가 두 칸을 비우고, 멈춘 줄을 이어 갈 때는 남긴다. 이어서 도는 동안 카드 조회는 실행 번호와 시각으로 멈추기 전의 보고를 찾아 응답에서 뺀다. `agent_report` 는 실행 사건에 인자와 결과를 남기지 않는 도구다(`WithheldToolContent`)
- 처음 저장할 때 적는 칸 말고는 엔티티 저장으로 바꾸지 않는다. 상태와 실행 칸(`current_execution_id`, `result_execution_id`), 시각 칸, 일의 두 시각(`work_stopped_at`, `work_finished_at`)은 지금 상태를 조건으로 건 update 로만 바꾼다. 일의 두 시각은 같은 일의 모든 줄에 한 번에 적는다
- 예외는 사람의 고침이다(큰 작업 카드 스펙 DECISION32). 고친 줄은 엔티티 저장으로 `name_text`, `task_text`, `depends_on`, `edit_keys` 를 바꾸고, 고친 줄과 그 뒤 줄은 `STOPPED` 가 아니면 끝 상태여도 `WAITING` 으로 돌아가며 `queued_at` 을 새로 적고 `result_execution_id` 를 비운다. 그 앞의 실행은 옛 지시의 것이라 이어 가기의 기준으로 보지 않는다
- `edit_keys` 는 그 줄을 고친 요청의 키와 순번이다. 최근 것부터 쉼표로 나눠 적고 8개까지 둔다. 고침만 있는 요청은 새 줄이 없어 `create_key` 로 같은 요청을 알아보지 못하므로 이 칸으로 알아보고, 뒤 고침이 있었어도 앞 고침의 재요청이 최신 지시를 되돌리지 않는다. 고친 적이 없으면 비어 있다
- `runtime_session_id` 와 `correlation_session_id` 는 처음 저장할 때 같은 새 `fos-<uuid>` 로 정한다. 다시 실행해도 같은 session 을 쓴다. 압축으로 Hermes 가 다른 session 을 돌려주면 `runtime_session_id` 만 바꾸고, 고친 줄의 맡은 에이전트가 바뀌면 두 칸을 새 값으로 바꾼다
- 색인은 차례 조회용 `(user_id, status, resumed_at, queued_at)`, 카드 조회용 `(conversation_id, work_id)`, 일 조회용 `(work_id, seq)` 다. 외래 키는 두지 않는다
- 대화 정리(`Subtasks.deleteSubtasks`)가 그 대화의 줄을 지운다. 사용자 정리는 대화 정리를 거친다. 실행 기록은 `agent_execution` 이 남긴다

### execution_context_source

실행 하나에 실은 문맥 항목의 참조다. 어느 답에 어느 기록이 들어갔는지 나중에 찾으려고 남기고, 제목과 본문은 남기지 않는다.
작업 지식 도구는 `TASK_KNOWLEDGE_READ` 줄에 개인 요령의 `memory:<번호>@r<버전>` 또는 공용 파일의 `file:<번호>#<절>@r<버전>`, 검토 전 자기 제안의 `proposal:<번호>@r<버전>` 을 남긴다. 공용 절 목록의 참조는 `#index` 다. 전환 전 공용 참조인 `repo:<사이트>#<절>@<해시>` 도 평가와 구매 일 판정이 읽는다.
`task_knowledge_read` 는 호출마다 `TASK_KNOWLEDGE_ORIGIN` 줄도 하나 남긴다. `source_ref` 는 돌려준 글에 바깥 글이 섞였을 수 있으면 `external`, 아니면 `internal` 이다. 실행 번호와 `tool_call_id` 로 도구 시작 사건과 짝지어, 말로 들은 사실의 제안과 overlay 의 출처 표시를 정할 때 읽는다([작업 지식 설계](../../docs/features/memory/task-knowledge/design.md#바깥-글을-읽었는지-세는-법)).
화면이나 플러그인 도구가 다룬 사이트는 `TASK_SITE_VISIT` 줄의 `source_ref` 에 사이트 key 만 적는다. 같은 실행의 같은 사이트는 한 줄이다.
결제가 확인되지 않은 사이트를 미리 알리면 `PURCHASE_REACH_NOTICE` 줄의 `source_ref` 에 등록 도메인만 적는다. 중지되거나 실패한 실행이 남긴 줄은 세지 않고, 그 밖에 같은 대화에 이 줄이 있으면 다시 알리지 않는다([설계](../../docs/features/connectors/purchase-site-reach/design.md) "안내할 사실").
공통 지침을 받은 실행은 `INSTRUCTION_SET` 줄의 `source_ref` 에 그 글을 만든 지시문의 판을 `instructions@r<판 번호>` 로 남긴다. 판 번호는 `memory` 의 `instruction/_edition` 문서의 `revision` 이고, 지난 판의 글은 `memory_revision` 에서 찾는다.

조립한 항목은 실행 줄을 만들 때 한 번에 적고, `memory_read` 가 본문을 내 준 항목은 실행 중에 `MEMORY_READ` 줄로 덧붙인다([`docs/features/memory/memory/flow.md`](../../docs/features/memory/memory/flow.md) 의 "본문을 읽으면 남는 기록").
새 기억이나 새 지식 문서를 만들려던 쓰기가 비슷한 주제로 돌려보내지면 그 문서들을 origin 실행의 `MEMORY_SIMILAR` 줄(`TITLE_ONLY`, `memory:<번호>`)로 덧붙인다. 같은 실행에 같은 문서는 한 줄이고, 같은 답에서 이미 보인 문서인지 이 줄로 확인한다.
`OMITTED` 줄은 자리가 없어 빠진 Memory 항목이거나 결과를 알 수 없어 본문을 싣지 않은 승인 결과다. `source` 가 `MEMORY_` 로 시작하는 `OMITTED` 줄의 수는 `agent_execution.context_omitted_items` 와 같다.

선택 근거 컬럼은 Memory 항목을 어떤 규칙이 몇 번째로 골랐는지 남긴다. 근거는 [ADR-20261015 / memory-eval-gate](adr/ADR-20261015-memory-eval-gate.md) 에 있다. 모두 비어 있을 수 있고, 컬럼을 더하기 전의 줄과 Memory 가 아닌 줄은 비어 있다.

- `selector` 의 값 목록과 뜻은 `ContextSelection` 의 Javadoc 이 갖는다. `MEMORY_READ` 줄은 비어 있다.
- `OMITTED` 줄도 고른 순서(`selection_rank`)를 받는다. 점수 없이 고르는 규칙은 점수를 비워 둔다.
- `tool_call_id` 는 `MEMORY_READ` 줄뿐 아니라 `TASK_KNOWLEDGE_READ` 와 `TASK_KNOWLEDGE_ORIGIN` 줄에도 읽은 호출의 id 를 둔다. 작업 과정의 "기억을 떠올렸어요" 줄과 연결한다. 그 밖의 줄과 컬럼을 더하기 전의 줄은 비어 있다.

사용 신호(읽혔는가, 고쳐졌는가, 관련 없다고 눌렀는가)는 이 테이블의 컬럼으로 두지 않는다. 이 테이블은 넣기만 하고, 그 신호는 실행 뒤에 온다.
실행 줄을 지우지 않으므로 이 줄도 지우지 않는다. 예외로 `PURCHASE_REACH_NOTICE` 줄은 맡기기가 거절되거나 저장에 실패하거나, 결과를 비서에게 돌려주지 못하면 지워, 다시 맡길 때 알릴 수 있게 한다.

## Memory 표

### memory

사용자와 그룹에 대해 에이전트가 알아야 할 것 하나가 한 줄이다.
지금 있는 화면과 제안이 만드는 줄은 모두 `core` collection 의 `MEMORY` 다. 문서 API 가 만드는 줄은 `USER` 범위의 `DOCUMENT` 이고 `ACCEPTED` 다. 개인 작업 지식도 같은 범위, 종류와 상태에서 `task-knowledge` collection 으로 구분한다. 문서 키가 `<사이트 key>--<절 key>` 면 그 공용 절에 덧대는 overlay 이고 본문은 서버가 정한 모양의 줄이다. `topic-` 으로 시작하면 사이트 없는 주제 요령이다.

- `scope` 가 `USER` 면 `owner_user_id` 가, `GROUP` 이면 `group_id` 가 주인이다. `SERVICE` 는 서비스 공용 작업 지식 파일과 제안, 비서 지시문이며 주인 칸이 비어 있다. `scope` 에는 기본값이 없다
- 공용 파일은 `task-knowledge` collection 에 있고 Markdown 원문과 이력을 평문으로 저장한다. `service_document_key` 생성 열의 유일 색인이 `SERVICE` 문서의 경로 중복을 막는다. 읽기와 편집은 [작업 지식 설계](../../docs/features/memory/task-knowledge/design.md) 가 설명한다
- 같은 collection 의 공용 제안에는 `task_proposal` JSON 과 `proposal_dedup_key` 가 있고 문서 키, 제안한 사용자와 실행 번호는 비어 있다. 대상과 제안자 HMAC 목록 및 버린 까닭을 JSON 에 두고, 바탕이 된 공용 절 본문의 SHA-256(`baseSection`. 절이 없었으면 비운다)과 그 줄에 온 글이 모두 사용자가 말로 알려 준 것인지(`heard`), 화면에서 확인하지 않은 내용이 하나라도 섞였거나 그런 제안을 이어받았는지(`includesHeard`), 그 제안대로 하다 막힌 사람의 HMAC 목록(`failedProposers`)도 함께 둔다. 막힘 제안의 본문은 막힌 화면과 까닭 한 문장이고, 그 HMAC 을 `blockReason` 에 둔다. 제안을 닫을 때 원문을 비운다. 제안 이력은 만들지 않는다.
- `SERVICE` 범위의 `instructions` collection 은 비서 지시문이다. 기억이 아니라서 기억 화면, 검색, 임베딩, 정리, 도구의 읽기에 나오지 않는다. 개인 정보와 비밀값이 없어 평문으로 둔다
  - 지시문 하나가 `document_key` 가 `instruction/<열쇠>@<모양 번호>` 인 `DOCUMENT` 한 줄이다. `content` 는 `---` 로 감싼 머리와 본문이다
  - `instruction/_edition` 줄은 지금 쓰는 모든 지시문과 그 `revision` 의 목록이다. 이 줄의 `revision` 이 판 번호이고, 지시문을 쓰는 트랜잭션이 이 줄을 먼저 잠그고 함께 고친다. 줄은 `service_document_key` 로 찾는다. 다른 칸으로 찾으면 색인이 없어 사용자의 기억까지 잠근다
  - 두 줄의 이력은 `memory_revision` 에 남는다. `reason` 은 `EDIT`(사람이 고침), `RESTORE:<버전>`(되돌림), `CHANGE:<열쇠>/<모양 번호>.md`(배포의 변경 파일)다
- `title` 과 `content` 는 `data_key_id` 가 있으면 그 주인 데이터 key 의 암호문이다([ADR-20261103 / memory-encryption](adr/ADR-20261103-memory-encryption.md)). 비어 있으면 평문이다. 평문 줄은 그대로 읽고 다음에 고칠 때 암호화한다. KEK 가 없는 설치는 평문으로 쓴다
- `title` 은 암호문이 들어가도록 `VARCHAR(1200)` 이다. 입력 제한 200자는 요청 검사가 지킨다
- `summary` 는 매 실행의 요약 구역에 들어가는 요약 한 줄이고 `title`, `content` 와 같은 key 의 암호문이다(AAD 칸 이름 `summary`). `NULL` 은 이 칸 전에 만들고 고치지 않은 줄이라 요약이 없는 것으로 읽고, 빈 글은 요약이 없는 줄이다. 그 뒤로 쓰는 모든 경로는 빈 글이라도 적는다. 요약은 `USER` 범위의 `MEMORY` 만 가진다([기억 요약과 상세 두 층](../../docs/features/memory/memory/spec.md))
- `profile_hold` 는 TEXT NULL 이고 이 기억을 사용자 프로필 칸 조각과 나머지 조각으로 나눈 결과(가림) JSON 이다. 엔티티는 매핑하지 않고 `MemoryProfileHoldRepository` 의 전용 쿼리로만 읽고 쓴다. 가림의 `revision` 이 기억의 지금 값과 다르면 낡은 가림이다. 실행에 들어가는 기억 글은 이 칸으로 칸 조각을 뺀 글이다. 가림이 없으면 `NULL` 이다([사용자 프로필 설계](../../docs/features/memory/user-profile/design.md) "처음 나누기", "가린 글로 읽기")
- 옛 민감도 칸(`sensitivity`)과 옛 key 칸(`content_key_id`)은 지웠다. 기억에는 민감 구분이 없고([ADR-20261103 / memory-sensitivity-removal](../../docs/adr/ADR-20261103-memory-sensitivity-removal.md)), ADR-055 의 옛 환경 변수 key 는 읽지 않는다. `V20261103054416` 이 옛 key 로 암호화한 줄이 남았는지 먼저 보고 하나라도 있으면 아무 칸도 지우지 않고 멈춘다. `V20261103054417` 이 두 칸을 지웠다
- `last_used_on` 과 `failure_count` 는 개인 요령이나 공용 파일, 열린 제안을 마지막으로 쓴 날짜와 이어진 실패 수다. 실행이 읽은 버전이 그대로일 때 작업 지식 도구가 두 컬럼만 갱신한다. 성공하면 날짜를 기록하고 실패 수를 0 으로 돌린다.
- `task_cleanup_reviewed_on` 은 개인 요령이나 공용 파일의 정리 후보를 그대로 두기로 확인한 날짜다. 사용 날짜는 보존하고 확인일과 실패 수만 갱신한다.
- `task_common_overlap`(JSON) 은 배포 마이그레이션이 한 번 계산한, 브라우저 공통 요령과 같은 채 남은 공용 사이트 파일의 줄 목록이다. 관리자가 고친 파일에만 채운다. 엔티티는 읽기만 하고 관리자 저장과 되돌리기, 제안 반영, 그대로 두기가 같은 트랜잭션의 전용 `UPDATE` 로 비운다. 저장할 때 다시 계산하지 않는다([브라우저 공통 요령 설계](../../docs/features/browser/browser-playbook/design.md) 의 "배포가 사이트 파일을 한 번 정리하기").
- `always_inject` 는 `retrieval` 로 옮긴 옛 칸이다. `retrieval` 이 `ALWAYS` 일 때만 참으로 적고 읽지 않는다. 지우는 마이그레이션은 아직 없다
- `source_type` 과 `source_ref` 는 사람이 직접 적었으면 비어 있다. `source_type` 이 `brain` 인 줄은 예전에 기존 개인 지식에서 들인 것이고, 지금 코드에는 줄을 들이는 경로가 없다
- `proposal_dedup_key` 는 공용 작업 지식의 제안만 쓴다. 개인 기억과 문서는 쓰지 않는다. 새 줄은 비워 두고, 예전에 에이전트가 남긴 기억에 남은 값(주인 데이터 key 에서 뽑은 HMAC)은 고칠 때 비운다. 같은 글은 이 칸이 아니라 저장된 제목과 본문을 풀어 비교해 찾는다([커리어 문서의 종류 설계](../../docs/features/memory/career-doc-types/design.md) 의 "같은 글 검사")
- `document_key` 는 문서의 이름이자 주제 문서의 key 다. 개인 기억 항목은 저장할 때 `memory-<번호>` 를 받고, 같은 주인과 `collection` 에 그 key 가 있으면 무작위 꼬리를 붙인다. `V20261206142726` 이 그 전의 개인 기억에 같은 key 를 넣었다(겹치는 줄은 건너뛰고 다음에 고칠 때 받는다). `memory-` 로 시작하는 새 key 는 문서가 받지 않는다([기억 저장 기준 설계](../../docs/features/memory/memory-capture-rules/design.md) 의 "주제 문서 한 꼴")
- `embedding_model`, `embedding_fingerprint`, `embedding_vector` 는 그 항목의 의미 검색용 벡터다. 옛 `memory_embedding` 테이블은 지웠다. 벡터는 옮기지 않고 채우는 작업이 다시 계산했고 `V20261103024545` 가 테이블을 지웠다([ADR-20261202 / table-drop-steps](adr/ADR-20261202-table-drop-steps.md)). 세 칸은 함께 채우고 함께 비우며, 비어 있으면 벡터가 없다. 엔티티는 이 칸을 매핑하지 않고 임베딩을 채우는 작업(`MemoryEmbeddingRefresher`)과 벡터 캐시가 `MemoryEmbeddingRepository` 의 native 쿼리로 읽고 쓴다. 벡터를 쓸 때 `updated_at` 과 `revision` 은 바꾸지 않는다([ADR-20261202 / table-drop-steps](adr/ADR-20261202-table-drop-steps.md))
  - `embedding_model` 은 임베딩 서비스에 보낸 모델 이름, `embedding_vector` 는 float32 를 little-endian 으로 이어 붙인 값이다. 차원은 길이를 4로 나눈 값이다. 운영의 BGE-M3 는 1024차원이라 한 항목이 4KiB 다. 한 번에 한 모델만 쓰므로 모델을 바꾸면 같은 칸을 새 모델의 값으로 덮어쓴다
  - `embedding_fingerprint` 는 모델 이름과 임베딩한 글(제목과 본문)을 주인(사용자나 그룹)의 데이터 key 에서 뽑은 key 로 낸 HMAC-SHA256 이다(`MemoryTexts.embeddingFingerprint`). KEK 가 없는 설치는 SHA-256 이다. 지금 글과 지금 설정의 모델로 낸 지문과 다르면 그 벡터는 낡은 것이고, 조립은 그 벡터를 쓰지 않는다
  - 대상은 `ACCEPTED`, `SEARCH`, 출처 원문이 아니고 풀 수 있는 항목이다. `superseded_by_memory_id` 가 찬 항목도 빠진다. 대상에서 빠진 항목의 벡터는 채우는 작업이 다음 주기에 비운다
  - 제목과 본문을 남기지 않는다. 벡터에서 글을 그대로 되살릴 수는 없지만 글에서 나온 값이므로 항목과 함께 지워진다. 채우는 작업은 쓰기 직전에 대상인지 다시 확인한다. 그 확인과 거의 같은 때 대상에서 빠진 항목의 벡터가 남으면 다음 주기의 정리가 비운다
- `superseded_by_memory_id` 는 이 항목을 대신한 새 항목의 번호이고(NULL 허용), 비어 있지 않으면 어디에도 실리지 않는다(「memory 의 대체 칸」). 외래 키를 걸지 않는다
- `kinds` 는 커리어 문서의 종류 key 배열(JSON, NULL 허용)이다. 종류가 없으면 `NULL` 이다. 암호화하지 않고 임베딩과 버전 기록에 넣지 않는다. 엔티티는 넣을 때만 적고(`updatable = false`), 바꾸기는 `MemoryRepository.updateKinds` 만 한다. 그래서 `revision` 과 `updated_at` 이 그대로다. 규칙은 [커리어 문서의 종류 설계](../../docs/features/memory/career-doc-types/design.md) 의 "저장하는 칸" 이 갖는다
- `provenance` 는 어디서 알았는지의 표시(JSON, NULL 허용)다. 모양은 `{"version":1,"marks":[{"kind","conversationId","executionId","at"}]}` 이고 `kind` 는 `EXTERNAL`, `UNATTENDED`, `CLEANUP` 이다. 에이전트가 바깥 글을 읽은 대화나 사람의 질문 없는 실행에서 저장하거나 고치면 더하고, 사람이 화면에서 본문을 고치면 비운다. 실행에 넣지 않고 버전 기록에 남기지 않는다. 규칙은 [기억](../../docs/features/memory/memory/flow.md) 의 "출처 표시" 가 갖는다([ADR-20261204 / memory-auto-save](../../docs/adr/ADR-20261204-memory-auto-save.md))
- `archivable` 은 옛 자동 보관 허락 표시다. 코드는 읽고 쓰지 않고 새 줄은 기본값 거짓을 받는다. 뒤 PR 이 지운다([ADR-20261015 / memory-maintenance](../../docs/adr/ADR-20261015-memory-maintenance.md) 의 2026-12-04 개정)

**`ACCEPTED` 인 항목만 주입한다.** `PROPOSED` 는 사람이 아직 보지 않은 것이고, 에이전트가 그것을 사실로 쓰면 안 된다.
`FORGOTTEN` 은 대화에서 지웠거나 출처별로 한꺼번에 지운 지우기 대기다. 목록, 주입, 검색, 화면 고치기에서 없는 줄로 보고, 대화의 지우기는 같은 대화의 다음 메시지나 24시간 뒤, 출처별 지우기는 24시간 뒤 확정해 줄을 지운다. 그 전에는 되돌리기로 `ACCEPTED` 에 돌아간다([기억 저장 기준 설계](../../docs/features/memory/memory-capture-rules/design.md) 의 "바로 지우기와 되돌리기").
주입할 때 요청자의 `USER` 항목과 요청자가 속한 그룹의 `GROUP` 항목 가운데, 그 실행의 에이전트가 받는 `collection` 의 항목만 고른다.
`SOURCE` 와 `ARCHIVE` 는 고르지 않는다.
다른 사용자의 `USER` 항목과 받지 않는 `collection` 의 항목은 고르는 단계에서 빠지므로 Hermes 로 나가는 문자열에 들어가지 않는다.

| 유일 제약 | 막는 것 |
| --- | --- |
| `uk_memory_proposal_dedup` | 공용 작업 지식의 같은 제안이 동시에 들어와 두 행이 되는 것 |
| `uk_memory_user_document` | 한 사용자의 한 `collection` 에 같은 이름의 문서가 둘 생기는 것 |
| `uk_memory_group_document` | 한 그룹의 한 `collection` 에 같은 이름의 문서가 둘 생기는 것 |
| `uk_memory_user_source` | 한 사용자의 같은 출처가 두 줄이 되는 것. 출처가 없는 줄은 `source_ref` 가 비어 걸리지 않는다 |

주인 칸이 범위에 따라 달라 문서 제약을 둘로 둔다. `document_key` 가 없는 줄은 유일 검사에 들지 않는다.

#### 옛 판으로 되돌렸다가 다시 올릴 때

V47 이전 버전으로 되돌린 동안 옛 코드가 쓴 줄은 다시 올리기 전에 맞춘다.
`always_inject` 와 `retrieval` 이 어긋난 줄은 `always_inject` 를 따라 `retrieval` 을 `ALWAYS` 나 `SEARCH` 로 고친다.
`agent_memory_collection` 에 줄이 없는 에이전트에는 `core` 를 넣는다. 옛 플러그인 에이전트는 뺀다.
되돌린 동안 고치거나 지운 Memory 는 `memory_revision` 에 판이 남지 않는다.

근거는 [ADR-003](adr/ADR-003-memory-권한은-요청자가-볼-수-있는-항목만-주입해-강제한다.md), [ADR-012](adr/ADR-012-memory-는-사람이-승인한-것만-남는다.md),
[ADR-052](adr/ADR-052-memory-는-collection-종류-꺼내는-방식-민감도-버전-출처를-가진다.md),
[ADR-053](adr/ADR-053-에이전트는-허용된-collection-의-memory-만-받는다.md),
[ADR-058](../../docs/adr/archive/ADR-058-기존-개인-지식-저장소는-주인이-검토한-묶음을-화면에서-올려-들여온다.md) 에 있다.

### memory_revision

지금 값에서 물러난 판 하나가 한 줄이다. 고치면 고치기 전의 값을, 지우면 마지막 값을 남긴다.

- `memory_id` 는 지운 항목의 판도 남으므로 `memory` 에 없는 번호일 수 있다. 그래서 외래 키를 걸지 않는다
- `scope`, `owner_user_id`, `group_id`, `entry_type`, `document_key`, `status` 는 그때의 값이다. 지운 뒤에도 누가 볼 수 있는지 이 칸으로 정하고, 지운 문서의 판을 이름으로 찾는다
- `title` 과 `content`, `data_key_id` 의 뜻은 `memory` 와 같다. 원래 기억의 번호로 같은 AAD 를 만들어, 지금 줄이 데이터 key 의 암호문이면 그 암호문을 그대로 옮긴다. 옛 `sensitivity` 컬럼과 `content_key_id` 컬럼은 `V20261103054418` 이 지웠다
- `summary` 는 그 revision 의 요약이고 뜻은 `memory` 와 같다. 요약 기능 전에 남긴 revision 은 `NULL` 이고 요약이 없는 것으로 읽는다
- 출처 칸은 판에 남기지 않는다. 고칠 때 바뀌지 않는 값이다
- 고치거나 지울 때 그 항목을 쓰기 잠금으로 읽는다. 두 요청이 같은 판 번호로 판을 남기려 하지 않게 한 번에 하나씩 돈다
- `change_type` 의 `FORGOTTEN` 은 대화의 기억 지우기가 줄을 지우기 대기로 바꾸기 전의 값이다
- `reason` 은 바뀐 까닭이다. 합친 옛 문서의 지우기 대기 판은 `merged:<새 번호>`(새 문서가 key 를 넘겨받았으면 끝에 `:key`)이고, 합치기가 확정돼 지운 옛 문서의 마지막 판(`DELETED`)은 `merged:<새 번호>:was:<옛 key 의 지문>` 이다. 지문은 주인 데이터 key 의 HMAC 이라 지운 key 의 원문이 남지 않는다. 그 key 를 다른 문서가 아직 쓰거나 지문을 만들지 못하면 `:was:` 부터 빠진다. 고치기나 지우기를 되돌려 이전 본문을 복원할 때 이 기록을 따라 `[[옛 key]]` 를 지금 문서의 key 로 잇고(`MemoryMerges.followMergedKeys`), 판에 남은 본문은 고치지 않는다. 그 본문이 쓰이지 않게 된 때(되돌릴 판의 `changed_at`, 통째 지우기는 대기로 바꾼 때)보다 뒤에 확정된 합치기 가운데 첫 번째만 따라간다. 그보다 앞서 확정된 합치기의 옛 key 가 본문에 있으면 같은 key 를 다시 쓴 다른 문서를 가리키므로 그대로 둔다. 하루 정리가 남긴 판은 `organize:secret`, `organize:rejected`, `organize:superseded`, `organize:proposal`, `organize:dropped` 다. 사용자 프로필 확인이 칸 조각을 지우거나 그 기억을 보관한 버전은 `profile:moved` 다. 다른 판은 `NULL` 이다
- `erased_at` 은 대화의 기억 지우기가 이 판의 값을 지운 때다. 어느 판에 지운 값이 있었는지 코드가 알 수 없어 그 기억의 모든 판에 적는다. 되돌리면 그 지우기가 적은 표시만 비우고, 확정하면 `title` 과 `content` 를 빈 글로, `summary` 와 `data_key_id` 를 비운다. 지우지 않은 판은 `NULL` 이다

### agent_memory_collection

에이전트가 받는 collection 하나가 한 줄이다([ADR-053](adr/ADR-053-에이전트는-허용된-collection-의-memory-만-받는다.md)).
**줄이 하나도 없는 에이전트는 Memory 를 받지 않는다.**
에이전트를 처음 저장할 때 `core` 한 줄을 넣는다.
그 뒤에는 `ADMIN` 이 관리자 영역에서 줄을 더하고 뺀다. `created_at` 은 그 collection 을 붙인 시각이다.
옛 `allow_sensitive` 컬럼은 `V20261103054419` 가 지웠다. 에이전트가 받을 기억은 이 표의 collection 줄만으로 나뉜다.

### agent_memory_collection_change

`agent_memory_collection` 의 줄 하나가 바뀐 것이 한 줄이다. 에이전트 행이 있는 동안 지우지 않고, 지운 에이전트를 정리할 때 함께 지운다([ADR-20261008 / agent-memory-grants-admin](../../docs/adr/ADR-20261008-agent-memory-grants-admin.md)).
`change_type` 은 `GRANTED` 나 `REVOKED` 다. `SENSITIVE_CHANGED` 는 없어진 민감 허용을 바꾼 옛 기록이라 새로 남기지 않고 화면의 최근 변경에도 내지 않는다. 옛 `allow_sensitive` 컬럼은 `V20261103054420` 이 지웠고, 옛 `SENSITIVE_CHANGED` 줄은 종류만 남는다. `changed_by_user_id` 에는 외래 키를 걸지 않는다.
한 번의 저장이 여러 collection 을 바꾸면 줄도 여럿이고 `changed_at` 이 같다.
사람이 바꾼 것만 남긴다. 바뀌지 않은 collection, 마이그레이션이 넣은 `core`, 새 에이전트에 넣는 `core` 는 남기지 않는다.

### memory_capture

에이전트가 `memory_remember`, 지식 문서 도구, `memory_forget` 으로 남긴 기록 한 줄이다. 대화의 답 아래에 "기억했어요", "지웠어요" 와 제안 카드를 그리고, 되돌리기가 무엇을 되돌릴지 정한다.
도구와 API 는 [`docs/features/memory/memory/flow.md`](../../docs/features/memory/memory/flow.md) 의 "에이전트가 기억을 남기는 길" 이 갖는다.

- `memory_id` 는 되돌리거나 사람이 지우면 `memory` 에 없는 번호가 되므로 외래 키를 걸지 않는다
- `execution_id` 는 기록을 남긴 origin 실행이고, 한 실행의 상한을 이 칸으로 센다. 지우기 기록은 상한에 세지 않는다
- `kind` 의 `FORGOTTEN` 은 통째 지우기, `FORGOTTEN_PART` 는 남길 본문만 남긴 일부 지우기다. `base_revision` 은 지우기 직전 버전이고, 되돌리기는 같은 대화의 다음 사용자 메시지 전이고 `created_at` 에서 24시간 안일 때만 받는다
- `base_revision` 은 `CREATED` 면 저장한 때의 버전, `UPDATED` 면 고치기 전의 버전이다. `PROPOSED` 면 비어 있고, 고치기 제안(`memory_id` 를 바로 고칠 수 없어 내린 제안)만 고칠 항목의 버전이다. 받아들일 때 고칠 항목의 버전이 이 값과 다르면 막는다
- `previous_status` 는 기존 제안을 받아들인 `CREATED` 만 `PROPOSED` 이고 나머지는 비어 있다
- `external_read` 는 기록을 남길 때 그 대화의 어느 실행이 바깥 글을 읽었는지다([기억](../../docs/features/memory/memory/flow.md) 의 "출처 표시" 의 바깥 글 조건). 이 기능 전에 남은 제안 카드가 이 값을 보인다. 이 컬럼이 생기기 전의 줄은 거짓이다
- `replaced_memory_ids` 는 합치기에서 새 항목이 대신한 옛 항목 번호의 JSON 배열이다. 바로 저장은 실제로 대신한 번호, 제안은 받아들일 때 대신할 번호이고 받아들이면 실제로 대신한 번호로 고친다. 합치기가 아니면 `NULL` 이다. 옛 항목이 지워질 수 있어 외래 키를 걸지 않는다

같은 사실을 같은 실행에서 두 번 남겨도 중복 키가 같은 항목을 하나로 둔다. 기록은 저장하거나 고친 경우에만 남는다.
`CREATED` 를 되돌릴 때 항목의 판이 `base_revision` 이 아니면, `UPDATED` 를 되돌릴 때 `base_revision + 1` 이 아니면 그 뒤에 사람이 다시 고친 것이라 되돌리지 않는다.
`previous_status` 가 `PROPOSED` 인 기록을 되돌리면 항목을 보존하며 승인 정보도 지워 제안 상태로 돌린다.
기존 제안의 수락은 중복 후보의 번호만 조회한 뒤 항목을 쓰기 잠금으로 처음 읽는다. 중복 키를 다시 확인하고, 현재 `revision`을 `base_revision`에 남겨 동시에 커밋된 사용자 수정도 보존한다.

#### memory 의 대체 칸

한 기억을 다른 기억이 대신했다는 사실을 `memory.superseded_by_memory_id` 한 칸에 둔다. 근거는 [ADR-20261202 / table-drop-steps](adr/ADR-20261202-table-drop-steps.md) 의 기억 연결 묶음(D4)이다. 동작은 [`docs/features/memory/memory/flow.md`](../../docs/features/memory/memory/flow.md) 의 "기억의 대체" 가 갖는다.

- 칸이 차 있으면 조립의 모든 층과 `memory_search`, `memory_read`, 임베딩 대상에서 빠진다. 「대체됨」 을 `memory` 의 상태로 두지 않는다. 사람이 보는 목록에는 남는다
- 엔티티가 칸을 읽기만 하고 쓰지 않는다(`insertable = false, updatable = false`). 이 칸은 더 새로 쓰지 않는다(기억 저장 기준 PR2b). 합친 옛 문서는 지우기 대기를 거쳐 지우고, 칸이 찬 옛 줄은 하루 정리의 코드 단계가 지운다. 칸을 지우는 마이그레이션은 뒤 PR 이 한다. 그 전에는 `V20261103054415` 가 효력 있는 `SUPERSEDES` 줄(`ACTIVE`)을 옛 항목의 칸으로 옮겼다. 줄이 여럿이면 번호가 큰(가장 나중에 맺은) 줄의 새 항목을 썼다. 제안 중이거나 끊은 줄과 `RELATED` 줄은 옮기지 않았다. 옮길 때 운영 `SUPERSEDES` 는 0 행이었다(`memory_link` 는 `RELATED`, `ACTIVE` 8 행뿐이었다). 옛 `memory_link` 테이블은 지웠다. 지우기 전에 `V20261103054422`(Java 마이그레이션)가 직전 이미지가 새로 맺은 효력 있는 `SUPERSEDES` 줄(`updated_at` 이 `V20261103054415` 가 시작한 시각 뒤이고 새 항목이 `ACCEPTED` 인 줄)을 같은 규칙으로 다시 옮겼다. 칸이 이미 찬 항목은 덮지 않는다. `V20261103054423` 이 테이블을 지웠다
- 대신한 새 항목을 지우면 그 항목이 대신한 옛 줄도 함께 지운다. 이 기능 전의 합치기 기록을 되돌릴 때만 저장소 쿼리(`MemoryRepository.clearSupersededBy`)가 옛 줄의 칸을 비운다
- `idx_memory_superseded_by` 는 새 항목을 지울 때 그 항목이 대신한 줄을 찾는 색인이다

## 플러그인 표

### connector_connection

사용자마다 플러그인 하나에 연결 하나를 둔다. 상태가 바뀌는 조건과 API 는 [플러그인 연결](../../docs/features/connectors/connector/flow.md) 이 갖는다([ADR-20261204 / connector-generic-connection](adr/ADR-20261204-connector-generic-connection.md)). `(user_id, connector_id)` 가 유일하다.

- `briefing_enabled` 는 사용자가 이 연결을 아침 브리핑에 넣는지다. 기존 연결과 새 연결 모두 기본으로 켜지고, 끊었다 다시 이어도 설정이 남는다. 이 값은 설정 API만 전용 쿼리로 바꾼다
- `fields` 는 JSON 텍스트 `{"values": {key: 값}, "secretPrefixes": {key: 앞 4자}}` 다. 비밀 칸의 원문과 해시는 넣지 않는다. 비밀이 아닌지는 DB 가 아니라 Control Plane 이 manifest 의 `secret` 으로 판정해 지킨다
- `fields.homeAgent` 는 독립 기능 플러그인을 끊었다 다시 연결할 때 붙일 원래 에이전트의 번호다. 이 연결을 맡기려고 서버가 만든 에이전트이고, 그 기록이 없으면 끊거나 직접 뗄 때 마지막까지 붙어 있던 에이전트다. 기본 비서는 적지 않고, 적힌 에이전트를 더는 붙일 수 없으면 그때 떨어진 에이전트로 바꾼다. 해제하고 다시 등록해도 이어 가고, 붙어 있는 채로 그 에이전트를 지우면 비운다. `fields.detachedAgent` 는 사용자가 직접 떼어 붙은 곳이 없어졌을 때 마지막으로 뗀 에이전트의 번호다. 다시 붙거나 해제하면 비운다. 비면 칸을 쓰지 않고, 넣으면 열의 길이 한도를 넘는 행에는 쓰지 않는다
- 단추 연결의 `fields.auth` 에는 `method: "oauth"`, `provider`, `reconnectRequired` 를 저장할 수 있다. 수동 연결은 `auth` 가 없거나 `method: "manual"` 이다. 옛 값을 옮기지 못해 다시 연결해야 하는 수동 연결만 `{"method": "manual", "reconnectRequired": true}` 를 둔다. 수동 연결을 다시 쓰면 이전 JSON 모양을 유지해 열의 길이 한도에 찬 행도 다시 쓸 수 있다. 토큰은 이 열에 두지 않는다
- 앞부분은 값이 16자 이상일 때만 넣는다. 16자 미만인 값은 앞 4자가 원문의 큰 부분이기 때문이다. V40 이전에 저장한 행은 원래 길이를 알 수 없어 `secretPrefixes` 가 비어 있다
- `fields` 를 MySQL `JSON` 타입이 아니라 문자열로 둔다. 칸 안을 SQL 로 찾을 일이 없고, 검사가 쓰는 H2 와 MySQL 의 JSON 리터럴 문법이 달라 이관 SQL 을 한 벌로 쓸 수 없다
- `undeclared_tools` 는 마지막 확인에서 MCP 서버가 낸 도구 가운데 manifest 의 `tools` 에 없던 수다. `vault_stored` 는 Hermes 쪽(옛 보관 파일, 단추 연결의 옛 OAuth 파일, 원격 플러그인 바인딩의 `.env` 사본)에 값을 쓴 적이 있는 연결의 옛 표시다. 지금은 새로 참이 되지 않고 해제가 거짓으로 바꾼다. 재등록은 이 값을 거짓으로 바꾸지 않는다. 값은 이 칸과 상관없이 늘 암호문에서 읽는다. 암호문이 없는 연결은 Hermes 쪽 파일로 확인하거나 실행 밖에서 부르지 않고 다시 등록하라고 답한다
- `listed_tools` 는 표준 플러그인(`schema: 3`) 연결의 마지막 확인에서 MCP 서버가 낸 도구의 JSON 텍스트 `{"<도구 이름>": <readOnlyHint 가 참인가>}` 다. 표준 플러그인이 아니거나 확인하기 전, 해제한 연결은 null 이다. 값을 다시 등록하면 새로 받은 목록으로 바꾼다. 참인 도구만 상시 허락을 줄 수 있고, 뜻은 [플러그인 정책](../../docs/features/connectors/connector-policy/flow.md) 의 "도구 정책" 이 갖는다([ADR-20261101 / plugin-without-assistant-json](../../hermes/docs/adr/ADR-20261101-plugin-without-assistant-json.md))
- `secrets_sealed` 는 연결 값 JSON `{"v": 1, "values": {<칸 key>: <값>}, "oauth": {"provider", "refresh_token", "granted_scopes"}}` 을 주인의 데이터 key 로 감싼 암호문이고, `secrets_key_id` 는 감쌀 때 쓴 데이터 key 번호다. AAD 는 `connector_connection.secrets:<연결 번호>:<사용자 번호>` 라 다른 줄이나 다른 사용자로 옮긴 암호문은 풀리지 않는다. 칸이 없는 플러그인도 빈 `values` 를 감싸 둔다. 엔티티는 두 칸을 읽기만 하고 저장소의 전용 update(`ConnectorConnectionRepository.writeSecrets`, `clearSecrets`)만 쓴다. 오래된 엔티티 저장이 새 암호문을 덮지 않게 하려는 것이다. `oauth` 는 단추 연결에만 있고, 붙여 넣기 연결은 없다([사용자 비밀값 보관 설계](../../docs/features/platform/user-secret-store/design.md) 의 "값 보관", "PR2 단추 연결")
- `relay_tools` 는 칸 있는 원격 플러그인 연결의 마지막 확인에서 Control Plane 이 원격 서버에 값을 넣어 받은 `{"v": 1, "initialize": <initialize 결과>, "tools": <tools/list 결과>}` JSON 이다. 비밀이 아니다. 원격 서버가 값 없는 목록 요청을 거절하면 중계가 이것으로 답한다. 등록과 연결 확인이 쓰고 해제가 비운다. 로컬 연결과 칸 없는 원격 연결은 비어 있다. 칸 있는 원격 연결이 비어 있으면 바인딩을 중계 대신 값 사본으로 설치한다. TEXT 라 65535 바이트를 넘는 목록은 받지 않는다([사용자 비밀값 보관 설계](../../docs/features/platform/user-secret-store/design.md) 의 "PR3 원격 중계")
- 해제해도 행은 남기고 `fields` 를 빈 `values` 와 빈 `secretPrefixes` 로 비운다. 해제는 두 암호문 칸도 비운다. 행을 지우는 경로는 사용자 정리(`ConnectorConnectionPurge`)뿐이다
- `last_used_at` 은 비서가 이 연결의 도구를 마지막으로 성공해 쓴 시각(UTC)이다. 쓴 적이 없거나 해제했으면 비어 있다. 엔티티는 읽기만 하고 `ConnectorConnectionRepository.recordUse` 의 조건부 update 만 쓴다. 앞 시각에서 1분이 지나야 바꾸고 `updated_at` 은 바꾸지 않는다. 다른 계정의 값을 저장하면 비운다. 세는 사용은 [플러그인 연결](../../docs/features/connectors/connector/flow.md#마지막-사용-시각) 이 갖는다
- `account_since` 는 지금 계정의 값을 저장한 때의 `updated_at`(UTC)이다. 이보다 앞서 읽은 연결이나 앞서 시작한 호출의 성공은 `last_used_at` 에 적지 않는다. 저장한 값이 앞 값과 똑같거나 단추 연결의 토큰만 저절로 갱신했으면 그대로다. 엔티티는 읽기만 하고 `ConnectorConnectionRepository.startAccount` 만 쓴다. 이 칸을 더하기 전의 연결은 비어 있고 비면 경계가 없다
- `settings_changed_at` 은 값을 등록할 때 `values` 나 `secretPrefixes` 가 앞의 값과 달랐던 마지막 시각(UTC)이다. 같은 값으로 다시 등록하거나 단추 연결을 다시 해 토큰만 바뀐 것은 적지 않는다. 해제는 값을 비우므로 해제 뒤 다시 연결은 늘 적는다. 연결이 만든 예약 작업은 이 시각 뒤에 시작해 성공한 발화만 「직전 실행 시각」 으로 넘긴다([월말 지출 리뷰 설계](../../docs/features/proactive/spending-review/design.md) 의 「발화」). 이 칸을 더하기 전의 연결은 비어 있고 비면 경계가 없다

옛 전용 에이전트의 이관을 마쳐 `agent_id`, `restart_required`, `desired_enabled`와 관련 FK와 유일 색인을 제거했다([ADR-083](../../docs/adr/archive/ADR-083-커넥터는-사용자가-한-번-연결하고-자기-에이전트에-여럿-붙여-그-에이전트가-도구를-직접-부른다.md)). 연결 행과 바인딩은 유지한다.

- `last_purchase_card` 는 같은 연결에서 확인된 결제에 사용한 카드 참조의 암호문이다. `last_purchase_card_key_id` 는 사용자 key 번호이고 `last_purchase_approved_at` 은 그 결제의 승인 시각이다. 전용 UPDATE 가 연결 개정과 승인 시각을 비교해 최신 값을 지킨다. 연결을 해제하면 세 칸을 비운다.

### agent_connector_binding

에이전트에 연결을 붙인 것이고, 에이전트와 연결은 다대다다([ADR-20261204 / connector-binding](../../docs/adr/ADR-20261204-connector-binding.md)). `(agent_id, connection_id)` 가 유일하다.
연결의 `status` 는 「값이 확인돼 쓸 수 있는가」 이고, 바인딩의 `status` 는 「그 에이전트의 profile 에 설치되고 반영됐는가」 다. 바인딩의 `desired_enabled` 가 참이어도 반영 확인 전에는 `PENDING` 이다.

- `mcp_server` 는 붙일 때 manifest 가 선언한 MCP 서버 이름이다. 운영자가 카탈로그에서 플러그인을 빼도 그 profile 에 설치된 서버 이름을 잃지 않게 둔다. 마이그레이션이 만든 옛 바인딩은 비어 있고 연결 확인과 관리자 반영 완료가 채운다
- `install_attempt_id`는 nullable `BINARY(16)` UUID다. 설치 시작을 커밋할 때 새 값으로 바꾸고 현재 시도의 결과만 한 번 적용한 뒤 비운다. 기존 행은 null로 유지하며 상태를 바꾸거나 값을 채우는 마이그레이션은 하지 않는다
- `restart_required` 는 재시작이 profile 마다 필요하므로 연결이 아니라 여기에 둔다. `restart_required_since` 는 재시작이 필요해진 가장 늦은 설치의 결과 트랜잭션 시각이다. 재시작 감지가 공유 gateway 기동 시각과 비교해 그 뒤에 뜬 gateway 면 반영 맞추기를 돌리고, 관리자가 목록을 본 뒤에 다시 설치가 있었으면 반영 완료가 대기를 풀지 않게 하는 데도 쓴다([ADR-20261204 / connector-apply](../../docs/adr/ADR-20261204-connector-apply.md))
- `apply_due_at` 은 재시작 없이 MCP 설정 맞추기 주기가 반영할 설치를 보냈을 때의 반영 예정 시각이다. 지나면 Control Plane 이 이 칸을 비우고 반영 맞추기를 스스로 한 번 돌린다([ADR-20261204 / connector-apply](../../docs/adr/ADR-20261204-connector-apply.md))
- `cycle_phase` 와 `cycle_at` 은 그 서버만 껐다 켜는 단계와 그 시작 시각이다. `IDLE_WAIT` 는 주인의 실행이 비기를 기다리는 단계이고 `cycle_at` 은 기다림 상한의 기준이다. `OFF` 는 끈 뒤 다시 켜기를 기다리는 단계이고 `cycle_at` 은 꺼졌다는 답을 처음 받은 설치 시도의 시작 시각이다. 껐다 켜기 중이 아니면 둘 다 비어 있다. 진행과 전이는 [연결 반영 자동화 설계](../../docs/features/connectors/connector/design.md) 가 갖는다([ADR-20261204 / connector-apply](../../docs/adr/ADR-20261204-connector-apply.md))
- `apply_failed_at` 은 자동 경로(반영 예정 확인, 껐다 켜기, 재시작 감지, 정의 어긋남 점검)가 실패한 시각이다. 있으면 자동 경로가 그 바인딩을 다시 집지 않는다. 기본 비서의 붙이기 예약(`ConnectionAttachments`)은 예외로, 첫 설치가 끊긴 바인딩에 표시가 있어도 연속 세 번 실패할 때까지 설치를 다시 보낸다. `READY` 와 사람이 시작한 설치(등록, 연결 확인, 관리자 반영 완료)가 실제로 나갈 때 비운다. 자동 경로가 다시 보낸 설치는 성공했을 때(재시작이나 껐다 켜기가 필요하다는 답 포함) 비운다. 껐다 켜기 단계에서는 연결 확인이 설치를 보내지 않으므로 관리자 다시 확인이 비운다
- `waiting_since` 는 자동 대기(재시작 대기, 껐다 켜기 단계, 반영 예정, 자동 반영 실패)가 시작된 시각이다. 비어 있을 때만 적고 단계가 바뀌어도 그대로 둔다. `admin_notified_at` 은 지금 대기에 그룹 관리자 알림을 보낸 시각이다. 알림 단계가 실패 표시가 있거나 `waiting_since` 에서 24시간이 지났고 이 칸이 빈 `PENDING` 바인딩에 한 번 알린다. `READY`, 사람이 시작한 설치, 실패 뒤에 성공한 자동 설치가 두 칸을 함께 비운다([ADR-20261204 / connector-apply](../../docs/adr/ADR-20261204-connector-apply.md))
- 떼면 행을 지운다. 떼기는 재시작을 기다리지 않아 남길 상태가 없고, 이력은 `connector_action` 이 갖는다. 바인딩은 에이전트의 사용 여부를 바꾸지 않는다
- `skipped_skills` 는 마지막으로 성공한 설치가 답한 빠진 에이전트용 스킬의 JSON 글(`TEXT`)이다. 칸은 스킬 이름과 까닭 낱말 목록이고 없으면 NULL 이다. 설치 응답을 받을 때마다 덮어쓰고, 설치가 실패하면 옛 값을 둔다. 설치가 반영된 `READY` 바인딩은 정의 어긋남 점검이 설치 상태 조회의 `skipped_skills` 로도 맞춘다(조회 응답에 칸이 없으면 두고 빈 목록이면 비운다). 까닭 낱말은 대시보드가 정해 enum 으로 묶지 않는다([에이전트용 스킬 스펙](../../docs/features/agent/agent-skill/spec.md) 의 REQ8). `event_watch_state` 와 같은 까닭으로 `JSON` 이 아니라 `TEXT` 다
- `event_watch_enabled` 와 `event_watch_state` 는 사건 감지의 켜짐과 상태다([ADR-20261105 / event-watch](../../docs/adr/ADR-20261105-event-watch.md)). 같은 연결에서는 바인딩 하나만 켠다. 상태는 켤 때 만들고 확인마다 덮어쓰는 JSON 글(`TEXT`)이고 끄면 비운다. 칸은 확인 지점(결과를 다 쓴 마지막 조회를 시작한 Control Plane 시각), 겹침 구간에서 이미 본 식별자와 처음 본 시각, 마지막 확인 시각과 결과(`EventWatchResult`), 새 항목 수, 연결 문제의 연속 실패 수, 하루 실행 수와 그 날짜, 이번 연속 실패에 다시 연결 알림을 냈는지, 조용한 시간에 미룬 알림(실행 수, 새 항목 수, 알릴 수, 마지막 점검 대화 번호, 출처 이름과 항목 이름)이다. 항목의 제목과 본문은 없다. 뒤에 더한 칸이 없는 옛 글은 기본값으로 읽고 옛 JSON에 포함된 `timeZone` 은 버린다. 엔티티는 두 컬럼을 넣기와 고치기에서 빼고 `ConnectorEventWatches` 의 조건부 update 만 쓴다. `updated_at` 은 바꾸지 않는다. H2 의 `JSON` 컬럼이 글 인자를 JSON 문자열 하나로 저장해 `TEXT` 로 둔다

### connector_action

로그인의 마지막 유효 조작은 `login_activity_at`이다. 비어 있으면 `handoff_at`부터 센다. 로그인 기한 종료는 `LOGIN_EXPIRED`, 끝난 일에 남은 카드는 `INVALID`다. `login_replacement_id`는 새 로그인으로 교체한 경우 새 카드의 공개 번호, 사이트 변경으로 그만둔 경우 선택 카드의 공개 번호다. 기존 `SUPERSEDED`는 이 참조가 없으면 종전대로 같은 카드로 그린다.

`login_site`는 로그인 카드의 사이트(등록 도메인)다. 비서가 낸 카드는 봉인한 인자에 사이트가 있어 비워 둘 수 있고, 구매 준비와 플러그인이 낸 카드가 쓴다. 막히거나 만료될 때 실제 로그인 화면의 사이트를 알면 그 값으로 바꾸고, 비어 있으면 어느 사이트인지 모르는 카드다. 적는 때는 [다시 열기 설계](../../docs/features/browser/login-card-reopen/design.md#카드의-사이트)가 갖는다.

내부 도구 `site_change`는 승인 상태를 만들지 않는다. 인자에는 요청 사이트와 탭, 브라우저 회차, 중단할 줄과 그 실행을, 결과에는 선택 또는 대체 카드를 기존 봉인 방식으로 적는다. 접수된 로그인 요청의 `login_dispatch`는 대기(PENDING), 획득(CLAIMED), 완료(DONE), 새 요청 필요(RETRY_REQUEST)를 구분한다. 로그인 카드에서는 같은 칸에 성공 확인(CONFIRMED)과 마침 처리 중(CLOSING)을 기록한다. 성공을 먼저 저장하면 만료나 교체로 닫지 않는다. 이 값은 닫힌 뒤에도 남아, 서버가 확인한 로그인과 사용자의 말만으로 닫은 카드를 구분한다. 사이트가 로그인을 막은 카드(BLOCKED), 만료됐고 다시 열 수 있는 카드(REOPENABLE), 다시 여는 중(REOPENING), 다시 연 카드(REOPENED)도 이 칸에 둔다. BLOCKED 는 열린 카드에도 적히고 카드를 닫는 것을 막지 않는다. 판단이 만료보다 늦게 끝나면 REOPENABLE 을 BLOCKED 로 바꾼다. 전이는 [다시 열기 설계](../../docs/features/browser/login-card-reopen/design.md#카드-줄의-상태)가 갖는다.

되돌릴 때는 접수한 요청을 마치고 새 상태를 읽을 수 있는 서버를 유지한다. 이전 바이너리가 필요하면 백업 뒤 로그인 만료와 무효의 닫힌 결과를 `MOVED_ON`으로, 만료된 하위 작업을 `SKIPPED`로 변환하고 이전 자동 전달 후보에서 생략한 일이 빠지는지 먼저 확인한다. 이 변환은 자동으로 실행하지 않는다.

플러그인 도구 호출 하나의 판정과, 승인이 필요했던 호출의 승인 줄이다([ADR-049](adr/ADR-049-커넥터-도구-호출은-profile-plugin-의-hook-이-control-plane-에-물어-판정한다.md), [ADR-050](adr/ADR-050-커넥터-쓰기는-control-plane-이-승인-줄을-저장하고-승인한-인자로-한-번만-실행한다.md)).
허용과 거절도 한 줄씩 남긴다. 사용자 수가 적어 양이 문제가 되지 않는다.

- `agent_id` 는 판정한 실행의 에이전트이고, 승인하면 그 에이전트의 profile 에서 실행한다. 바인딩 전에 남은 옛 줄은 옛 플러그인 에이전트를 가리킨다. 지운 에이전트를 정리하면 비우고, 비어 있는 줄은 승인해도 실행하지 않는다
- `tool_name` 은 MCP 서버의 원래 도구 이름이고 `hermes_tool` 은 hook 이 받은 등록 이름이다. 등록 이름과 맞는 것을 확인하지 못한 호출은 `tool_name` 을 비운다
- `product_offer_id` 는 최종 구매 승인에서 기록한 시도가 속한 상품 카드 번호다. 금액 변경으로 카드가 새 개정으로 열려도 보존한다. 집계는 상품 카드의 현재 승인 줄로 결과를 판정하고 앞선 시도는 같은 일에 포함한다. 기존 승인 줄은 이 칸이 비어 있다
- `risk` 와 `approval_mode` 는 판정 당시의 값이다. 정책을 읽지 못했거나, 선언이 없었거나, 연결이 준비되지 않아 거절한 호출은 비어 있다
- `args_sha256` 은 원문을 두지 않는 줄에서도 무엇을 불렀는지 맞춰 보려고 둔다. 승인 엔진이 켜지기 전에 남은 `NEEDS_APPROVAL` 줄은 `status` 와 `args_json` 이 비어 있어 승인 줄로 다루지 않는다
- `dedupe_key` 는 `v1-connector`, profile, 루트 session, session, `tool_call_id` 를 줄바꿈으로 이어 SHA-256 한 값이고 유일하다. 같은 호출이 다시 와도 줄이 하나다
- `result_text` 의 `FAILED` 줄은 플러그인이 선언한 오류 계약이 있을 때만 `{"kind": "connector_error", "code", "details", "recovery"}` 를 담고 없으면 null 이다([ADR-092](../../docs/adr/ADR-092-승인한-실행의-실패는-커넥터가-선언한-오류-코드와-복구-방법-정수-세부-값만-에이전트까지-전한다.md))
- `result_text` 의 `UNKNOWN` 줄은 플러그인이 `outcome_unknown` 코드로 답했을 때만 `{"kind": "connector_unknown", "code", "retry"}` 를 담고 없으면 null 이다. `retry` 는 선언한 재시도 식별자 하나이고 없을 수 있다([ADR-20261013 / unknown-retry-key](../../docs/adr/ADR-20261013-unknown-retry-key.md))
- 위험도 `PURCHASE` 줄(주문서 채우기)은 결과 판정이 끝낸다. 결제 화면을 넘긴 `SUCCEEDED` 줄의 `result_text` 는 Control Plane 이 정한 `{"status": "PAYMENT_HANDOFF", "message", "finalAmountKrw", "expectedTotalKrw"}` 이고 Control Plane 이 고정한 값만 담는다. 넘기지 못한 `FAILED` 줄의 `error_code` 는 `purchase_amount_changed`(최종 금액이 예상 합계보다 큼), `human_action_required`(구매하기 전에 사람이 해야 하는 화면) 가운데 하나이고, `result_text` 는 위 오류 계약 꼴로 금액을 정수 세부에 넣는다. 판정 표는 `docs/features/connectors/naver-shopping/design.md` 의 「결과 판정」 이 갖는다
- `status` 가 `WAITING` 이면 승인한 주문서 채우기가 "구매하기" 전에 사람이 해야 하는 화면에서 멈춰 사람을 기다린다. 승인은 끝나지 않았고, 이어 가면 `EXECUTING`, 표식이 끝나면 `FAILED`(`resume_ended`)다. `waiting_since` 는 처음 멈춘 시각이고 다시 멈춰도 바꾸지 않는다. `resume_step` 은 플러그인이 낸 이어 갈 단계이고 Control Plane 은 뜻을 모른다. `resumed_at` 은 마지막으로 이어 간 시각이고, 오래 남은 `EXECUTING` 줄은 이어 간 시각으로 정리한다. 처음 실행이면 승인 시각부터 센다. 구매는 승인과 줄 생성 중 더 늦은 시각부터 센다. `WAITING` 동안 `expires_at` 은 `waiting_since` 뒤 30분, 표식이 끝나는 시각이고 이어 갈 탭은 `handoff_tab` 이다. 멈춘 적 없는 줄은 세 칸이 비어 있다([browser-cowork 설계](../../docs/features/browser/browser-cowork/design.md) "PR4 이어 가기"). `resume_step` 이 `agent` 면 플러그인이 아니라 Control Plane 이 적은 값이고, 주문서 채우기가 claim 뒤 탭을 에이전트에게 넘겨 에이전트를 기다린다. 그 탭은 `handoff_need` 가 빈 `handoff_tab` 이고, `result_text` 에 Control Plane 이 정한 에이전트 안내를 봉인한다. 이 동안 그 탭의 화면 조작은 구매 탭 허락으로 카드 없이 돈다([구매 흐름 설계](../../docs/features/connectors/purchase-flow/design.md) "PR1 구매 탭 허락")
- `check_tree` 는 먼저 살펴보기 트리의 실행에서 나온 줄인가다. 그 트리의 쓰기는 허락과 상관없이 승인 줄로 가므로, 참인 승인 줄은 대화 허락을 주지 않는다. 칸을 더하기 전의 줄은 거짓이다
- 시스템이 실행하지 않고 끝낸 `REJECTED` 줄은 `error_code` 로 까닭을 남긴다. 값과 뜻은 `ConnectorAction` 의 상수가 갖는다. 맡긴 일 카드를 그만둬 닫은 기다리는 승인도 여기 들고, 그 값 `task_stopped` 는 `ConnectorActionService.TASK_STOPPED` 가 갖는다. `pending: "replace"` 를 선언한 도구의 새 승인 줄이 닫은 앞 줄의 값 `replaced` 는 `ConnectorApprovalRows.REPLACED` 가 갖는다. 실행 직전의 다시 판정이 막은 줄은 까닭(`ActionDenyReason`)으로 나눠, 지금 정책이 막은 것은 `policy_denied`, 연결이나 바인딩 미비와 카탈로그를 읽지 못한 일시 장애는 `not_executable` 이다. 원고 저장의 원고가 바뀐 줄은 `draft_stale` 이다. 2026-12 전의 줄은 이 셋을 모두 `not_executable` 로 적었다([작업 트리 설계](../../docs/features/agent/work-tree/design.md) 의 "까닭 코드 나누기(PR1)")
- `connector_id` 가 `fos-assistant` 인 줄은 플러그인 도구가 아니라 Control Plane 동작(범용 "내 브라우저" 의 화면 조작, 지난 예약 작업 지우기와 연결 붙이기)의 줄이다([ADR-20261120 / agent-service-writes](adr/ADR-20261120-agent-service-writes.md)). `tool_name` 은 그 동작 이름, `hermes_tool` 은 `fos_` 를 붙인 이름이고 Hermes 는 쓰지 않는다. `dedupe_key` 는 동작, 사용자, origin 실행, 대상의 SHA-256 이다. 승인하면 profile 에서 실행하지 않고 Control Plane 이 한 번 하며, `result_text` 는 대화에 남길 알림 줄의 글이다. 위험도는 `WRITE`, 승인 방식은 `always` 다
- 외래 키는 `user_id` 와 `agent_id` 에만 둔다. 실행과 대화는 지워져도 이 줄을 남긴다. 에이전트 행을 정리해도 `agent_id` 만 비운다. 외부 서비스에 무엇을 쓰려 했고 누가 승인했는지의 이력이기 때문이다
- 인자와 결과 원문은 주인에게만 보인다. 관리자 목록과 로그에는 싣지 않는다
- `handoff_need`, `handoff_tab`, `handoff_at`, `handoff_closed_at`, `handoff_outcome` 은 플러그인이 그 호출에서 사람에게 "내 브라우저" 화면을 넘긴 기록이다([ADR-20261111 / connector-handoff](../../docs/adr/ADR-20261111-connector-handoff.md)). fos-ctx 의 알림이 hook 에 통과로 답한 같은 호출의 줄에만, 비어 있을 때 한 번 적는다. `handoff_need` 는 `LOGIN`, `CAPTCHA`, `DEVICE_CHECK`, `BOT_CHECK`, `UNEXPECTED_PAGE`, `HUMAN_BROWSER`, `CONNECTION`, `PAYMENT`, `TAB_CHECK`, `HUMAN_STEP` 이고(마이그레이션의 칸 설명은 처음 셋만 적는다. 적용한 파일은 고치지 않는다) `handoff_tab` 은 남긴 탭의 CDP target id 다. `PAYMENT` 와 `TAB_CHECK` 는 fos-ctx 알림으로 받지 않고, 주문서 채우기의 결과 판정이 잠근 `PURCHASE` 승인 줄에 직접 적는다. 그 결과 판정이 채우기 전에 사람이 해야 하는 화면을 만난 줄에도 그 단계를 적는다. 응답을 잃은 `TAB_CHECK` 는 `handoff_tab` 이 비어 있다([ADR-20261113 / purchase-checkout](../../docs/adr/ADR-20261113-purchase-checkout.md)). 사람이 브라우저를 쥐어 탭을 만들기 전에 거절된 `HUMAN_BROWSER` 도 비어 있다([ADR-20261116 / browser-lock](../../docs/adr/ADR-20261116-browser-lock.md)). 플러그인 연결 칸이 비었거나 거절된 `CONNECTION` 은 늘 비어 있다([대화 안 로그인 설계](../../docs/features/browser/in-chat-login/design.md) "PR5 연결 칸을 대화에서 받기"). `HUMAN_STEP` 은 에이전트의 화면 조작이 사람만 할 단추 앞에서 멈춘 것이고, 승인 결과를 적는 트랜잭션이 Control Plane 의 화면 조작 승인 줄(`connector_id` 가 `fos-assistant`)에 직접 적는다([에이전트 브라우저 설계](../../docs/features/browser/agent-browser/design.md) "PR3 사람 몫 자동 멈춤"). `handoff_closed_at` 은 카드를 닫은 시각이다. 카드의 단추가 닫거나, 같은 대화에서 같은 플러그인의 다음 호출이 넘기기 없이 끝나거나 새 넘기기를 내면 닫는다. 사람이 보낸 turn 은 닫지 않는다([휴대폰 기본 대화 설계](../../docs/features/chat/mobile-default-chat/design.md) "넘기기의 상태", 2026-11-28 바꿈. 마이그레이션의 칸 설명은 옛 규칙이다). 주문서 채우기의 기다림이 이어 가지 않고 끝나 `FAILED`(`resume_ended`)가 되면 그 줄의 열린 넘기기를 같은 갱신에서 `UNAVAILABLE` 로 닫는다. `LOGIN` 넘기기는 다시 로그인과 기동 점검이 끝낸 결과를 다시 전하며 닫으므로 빼고, 이 규칙 전에 열린 채 남은 줄은 기동 뒤 한 번 닫는다. `handoff_outcome` 은 닫은 까닭이다(`DONE`, `STOPPED`, `UNAVAILABLE`, `SUPERSEDED`, `PLUGIN_SUCCEEDED`, `RELOGGED`, `MOVED_ON`, `RETRY`, `LOGIN_EXPIRED`, `INVALID`, `DEFERRED`, `NOT_NEEDED`). `NOT_NEEDED` 는 맡은 에이전트가 이 연결 없이도 일을 할 수 있다고 보고해 닫은 연결 넘기기다(multi-task-card 설계 "필요 없는 연결 카드", 마이그레이션의 칸 설명에는 없다). `DEFERRED` 는 사람이 열지 않은 결제 넘기기를 결제 할 일로 내리며 닫은 것이다. 규칙은 [결제 넘기기 설계](../../docs/features/connectors/payment-handoff/design.md) 의 "다시 알림 시계와 할 일로 내리기" 가 갖고, 마이그레이션의 칸 설명에는 없다. `RETRY` 는 하위 작업의 막힌 주문서 준비 넘기기를 "다시 하기" 로 닫아 같은 카드와 같은 준비 권한으로 처음부터 다시 하는 것이다([구매 흐름 설계](../../docs/features/connectors/purchase-flow/design.md) "막힌 넘기기의 다시 하기", 마이그레이션의 칸 설명에는 없다). `MOVED_ON` 은 대화가 넘어가 이어 가지 않고 닫은 로그인 넘기기다([multi-task-card 설계](../../docs/features/agent/multi-task-card/design.md) "대화가 넘어간 로그인 카드", 마이그레이션의 칸 설명에는 없다). `RELOGGED` 는 Control Plane 이 저장한 로그인으로 다시 로그인해 같은 실행이나 같은 승인이 이어 간 로그인 넘기기다(마이그레이션의 칸 설명에는 없다). 승인한 주문서 채우기의 것은 이어 가는 전이와 같은 행 잠금 아래에서 승인 줄 저장소의 조건부 갱신으로 닫는다. 닫을 때 `handoff_closed_at` 과 함께 적고, 맡긴 일 카드가 끝 상태를 정할 때 읽는다(같은 설계의 "맡긴 일 카드의 상태 모델"). 열려 있거나 이 칸이 생기기 전(`V20261105074447`)에 닫은 줄은 비어 있다. 플러그인 알림은 `connector.handoff` 의 저장소 쿼리로, 결과 판정은 승인 줄 엔티티로 쓴다. 넘기지 않은 줄은 다섯 칸이 다 비어 있다. `handoff_note` 는 카드에 보일 한 줄(평문 200자 이하, 암호문까지 담게 2048자 칸)이고 `handoff_note_key_id` 가 있으면 사용자 데이터 key 로 봉인한 글이다. 에이전트가 주문서에 닿지 못해 `approval_resume` 의 `stuck` 으로 적은 글이나, 주문서 칸을 읽지 못한 결제 넘기기의 Control Plane 확인 안내다. 대화 정리가 본문을 지울 때 둘 다 함께 비운다. 없으면 둘 다 비어 있다([구매 흐름 설계](../../docs/features/connectors/purchase-flow/design.md) "PR1 구매 탭 허락"). `handoff_guide` 는 넘겨받은 화면의 한 줄에 보일 비서 글(평문 40자 이하, 암호문까지 담게 2048자 칸)이고 `handoff_guide_key_id` 가 있으면 사용자 데이터 key 로 봉인한 글이다. 비서가 `browser_login_needed` 에 쓴 글을 줄바꿈과 서식 문자를 빈칸으로 바꾸고 잘라 로그인 넘기기에 둔다. 같은 대화의 열린 카드를 다른 실행이 다시 쓰면 새 글로 덮고, 새 글이 없으면 비운다. 맡긴 일의 결과 판정이 읽는 `handoff_note` 와 섞이지 않게 따로 둔다. 카드 제목과 알림에는 쓰지 않는다. 대화 정리가 본문을 지울 때 둘 다 함께 비운다([넘겨받은 화면 설계](../../docs/features/browser/handoff-screen/design.md) "서버의 비서 글(3번)")
- `acknowledged_at` 은 결과를 모르는(`UNKNOWN`) 줄을 주인이 "확인했어요" 로 확인한 시각이다. 상태는 `UNKNOWN` 그대로라 같은 의도 차단, 하루 합계, 재시도 식별자 판정은 이 칸을 보지 않는다. 기다림 셈(다른 대화의 기다림, 맡긴 일 카드의 확인 필요)과 승인 카드만 이 칸으로 확인한 줄을 뺀다([connector-policy 스펙](../../docs/features/connectors/connector-policy/spec.md)). 시스템이 실행하지 못하고 닫은 `REJECTED` 줄(`not_executable`, `hidden_args`, `connection_changed`, `policy_denied`)을 사람이 "다시 시도" 나 "닫기" 로 확인한 시각도 이 칸에 적고 상태는 `REJECTED` 그대로다. 완료한 일은 확인 시각이 결정 시각보다 뒤인 실행하지 못한 줄만 실패로 담는다. 이 칸이 생기기 전의 결과 모름 줄과 2026-12 전의 실행하지 못한 줄은 `V20261206142750` 이 실행 시각과 결정 시각으로 채웠다([작업 트리 설계](../../docs/features/agent/work-tree/design.md) 의 "옛 결과 모름 승인과 옛 실행하지 못한 승인")
- `payment_root_id` 는 결제 묶음의 첫 줄 번호다. 첫 줄은 자기 번호를 적고 결제 넘기기가 아닌 줄은 비어 있다. `payment_flow` 와 `payment_flow_key_id` 는 첫 줄에만 있는 묶음 상태의 암호문과 key 번호이고, `payment_wait_since` 는 첫 줄에만 있는, 묶음이 서버나 비서, 새 승인 카드를 기다리기 시작한 시각이다. 결제 할 일로 내린 묶음(`DEFERRED`)은 내린 시각이나 할 일을 마지막으로 다시 본 시각을 적는다. 그 밖의 상태면 비어 있다(마이그레이션의 칸 설명은 기다리는 상태만 적는다). 묶음 상태의 칸과 전이는 [결제 넘기기 설계](../../docs/features/connectors/payment-handoff/design.md) 의 "결제 묶음과 승인값의 보관" 이 갖는다. 두 칸에 색인을 둔다
- `payment_clock_from` 과 `payment_reminded` 는 첫 줄에만 있는 결제 넘기기의 다시 알림 시계다. `payment_clock_from` 은 묶음이 사람에게 화면을 넘긴 상태(`HANDED`)에서 사람이 화면을 펼치지 않은 동안 세기 시작한 시각이고, 펼치거나 넘김 상태를 벗어나면 비운다. `payment_reminded` 는 그 시계로 몇 번째 다시 알림까지 보냈는지이고 시계를 새로 시작하면 0 이다. 다시 알림 일정이 `payment_clock_from` 의 색인으로 고른다. 뜻은 [결제 넘기기 설계](../../docs/features/connectors/payment-handoff/design.md) 의 "다시 알림 시계와 할 일로 내리기" 가 갖는다
- `body_erased_at`은 대화 purge가 본문을 지운 시각이다. `args_json`, `result_text`와 두 key 참조를 NULL로 비운다. 조회는 「본문 삭제됨」을 표시하고 실행 인자를 제공하지 않는다
- `grant_scope`, `grant_expires_at`, `grant_revoked_at` 은 승인하면서 함께 준 허락이다([ADR-20261202 / table-drop-steps](adr/ADR-20261202-table-drop-steps.md)). 아래 "상시 허락과 대화 허락" 이 뜻을 갖는다

#### 상시 허락과 대화 허락

한 승인은 허락을 하나만 준다. 허락을 주지 않은 줄은 세 칸이 모두 비어 있다. 허락의 번호는 그 승인 줄의 `id` 다.

- `grant_scope` 가 `TOOL` 이면 상시 허락이다([ADR-050](adr/ADR-050-커넥터-쓰기는-control-plane-이-승인-줄을-저장하고-승인한-인자로-한-번만-실행한다.md)). 그 줄의 `user_id`, `connector_id`, `tool_name` 이 모두 맞는 호출에 통한다. 승인하면서 기간을 골라 준다
- `grant_scope` 가 `CONVERSATION` 이면 대화 허락이다([ADR-20261012 / conversation-grant](../../docs/adr/ADR-20261012-conversation-grant.md)). 거기에 더해 그 줄의 `conversation_id`, `agent_id` 가 맞는 호출에만 통한다. 대화가 지워졌거나 지운 에이전트를 정리해 `agent_id` 가 빈 줄은 통하지 않는다. 기간은 승인한 때부터 24시간이다
- `grant_expires_at` 은 비지 않는다. 무기한 허락은 없다. `grant_revoked_at` 이 비고 `grant_expires_at` 이 지금보다 뒤인 줄만 유효하다
- `grant_revoked_at` 은 사용자가 거두었거나, 연결을 해제하거나 다시 등록했거나, 선언이 허락을 닫아 정리가 거둔 시각이다. 상시 허락은 표준 플러그인 도구의 읽기 표시를 연결 확인이나 승인 실행이 거둘 때도 거둔다. 대화 허락은 그 에이전트에서 연결을 뗐거나 함께 준 실행이 실패했거나 결과를 모를 때도 거둔다. 처음 거둔 시각을 그대로 둔다
- 상시 허락을 닫은 도구에는 주지 않고, 판정할 때도 허락을 보지 않는다. 그 도구에 남은 허락은 주기 정리가 거둔다([ADR-065](../../docs/adr/ADR-065-외부로-보내는-도구는-선언으로-상시-허락을-막을-수-있다.md))
- 같은 도구에 허락을 다시 주면 새 승인 줄이 허락을 갖는다. 대화 허락은 같은 대화와 에이전트, 도구의 앞선 허락을 거두어 유효한 줄이 하나다
- 거두기는 허락 칸만 바꾸는 갱신이다. 엔티티는 바꾼 칸만 쓰므로(`@DynamicUpdate`) 그 사이 읽어 둔 엔티티의 저장이 거둔 시각을 지우지 않는다
- 사용자 정리는 승인 줄과 함께 허락도 지운다. 대화 purge 는 허락 칸을 바꾸지 않는다
- 옛 `connector_tool_grant`, `connector_conversation_grant` 테이블은 지웠다. `V20261102074327` 이 허락을 이 칸으로 옮겼고, 배포를 확인한 뒤 `V20261103024542` 가 직전 이미지가 옛 테이블에 새로 쓴 줄만(`created_at` 이 앞 이관이 시작한 시각 뒤인 줄) 같은 규칙으로 다시 옮긴 다음 `V20261103024543`, `V20261103024544` 가 두 테이블을 지웠다([ADR-20261202 / table-drop-steps](adr/ADR-20261202-table-drop-steps.md)). 이미 옮긴 줄을 다시 옮기면 새 코드가 거둔 상시 허락이 다른 승인 줄로 되살아나므로 다시 옮기지 않는다

인자와 결과는 기존 사용자 데이터 key와 `TextCipher`로 각각 암호화한다.
AAD는 `connector_action:<id>:column:<칸 이름>:user:<user_id>`다.
새 승인 인자는 본문 없이 INSERT한 뒤 같은 트랜잭션에서 암호문을 채워 원문이 DB에 한 번도 쓰이지 않는다.
key 칸이 NULL인 본문은 평문이고 그대로 읽는다. 암호화 전에 저장했거나 암호화가 꺼진 설치에서 저장한 줄이다.
이미 저장한 평문 본문을 암호화하는 작업은 없다. KEK를 나중에 넣으면 그 뒤에 새로 적는 인자와 결과만 암호화하고, 앞서 저장한 평문은 대화 purge가 본문을 비울 때까지 남는다.
암호화 전에 만든 백업과 binlog에도 평문이 남는다. 그 사본을 언제 지울지는 `fos-home-infra`가 정한다.
금융은 데이터 암호화를 사용할 수 없으면 준비하지 않고, 인자 key가 없는 줄은 승인·발급·claim하지 않는다.
일반 쓰기는 암호화가 꺼져 있으면 평문 호환으로 저장한다.
풀지 못한 인자는 화면에 안내만 표시하고 실행하지 않는다. 실행 전 인자 SHA-256도 저장 해시와 대조한다.
풀지 못한 결과는 안내 글로 표시하고 대화에 전한다.

본문 암호화를 모르는 옛 코드로 되돌리면 암호문을 인자로 전송하므로 되돌리지 않는다.
금융 줄의 `args_sha256`, `scope_sha256`, `request_key`는 운영 비밀 key 파일로 만든 keyed hash(`FinancialDigest`)다. DB만 읽은 사람이 인자를 대입해 맞혀 보지 못한다.
key 교체와 이전 key 줄의 처리는 [ADR-20261013 / financial-digest-key-rotation](adr/ADR-20261013-financial-digest-key-rotation.md)이 갖는다.

### connector_action_execution

승인 줄 하나에 속한 금융 실행 내용이다.
정책 판정이 받은 준비 도구 호출이 이 줄을 만들고, 공개 승인 API 가 이 줄을 금융 승인으로 실행한다. 실행 도구의 직접 호출은 계속 거절한다.
근거는 [ADR-20261013 / financial-order-opening](../../docs/adr/ADR-20261013-financial-order-opening.md)이 갖는다.
JSON 검증 계약은 [플러그인 도구 정책과 승인](../../docs/features/connectors/connector-policy/flow.md)의 "금융 실행 내용의 저장과 검증"이 갖는다.

칸의 타입과 제약은 엔티티와 기준 스냅샷의 스키마 파일이 갖는다. 거기서 알 수 없는 것은 아래다.

- 두 해시는 암호화하기 전 UTF-8 원문의 SHA-256 이다.
- `request_key` 는 같은 의도의 줄을 찾는 일반 색인이다. 스키마 주석은 고유 키라고 적었지만 유일 제약이 없다.
- 연결과 바인딩의 두 시각은 준비 당시 각 행의 `updated_at` 이다. 연결과 바인딩, 이전 UNKNOWN 의 번호와 `content_key_id` 에는 FK 를 두지 않는다.
- `protocol` 의 지금 쓰는 값은 `approval-claim-v2` 이고, keyed hash 이전 줄은 `approval-claim-v1` 이다.
- `confirm_finished_at` 을 적으면 같은 사용자의 다른 구매가 바로 제출할 수 있다.

`ConnectorExecutionSnapshot.capture`가 연결의 공개 칸과 실행 args, 표시 값을 검증한 뒤 저장할 내용을 만든다.
읽을 때 protocol이 `approval-claim-v2`와 다르면 거절한다. 열린 v1 줄(PENDING, EXECUTING, UNKNOWN)이 남아 있으면 금융 관문이 닫힌다.
연결과 바인딩의 소유자 및 에이전트가 승인 줄과 같아야 한다.
대화 purge 뒤에도 `connector_action.args_sha256`과 `dedupe_key`는 원래 요청의 중복 판정용으로 남긴다.
실행 원문과 표시 값, scope 및 두 revision은 저장한 뒤 바꾸지 않는다.
예외는 대화 purge의 본문 삭제와 결제 넘기기의 세 칸이다. purge 는 세 본문과 `resubmit_evidence`, `content_key_id`를 NULL로 비우고 나머지 칸은 보존한다.
`resubmit_evidence` 와 두 claim 시각은 비었을 때 한 번만 적는다. 첫 claim 의 `consumed_at` 은 다시 누를 때도 비우지 않는다([결제 넘기기 설계](../../docs/features/connectors/payment-handoff/design.md) 의 "다시 누르기와 다시 열기").
부모 승인 줄의 `body_erased_at`으로 삭제를 구별하며 금융 snapshot 읽기를 거절하고 카드 요약은 `available=false`로 낸다.
저장 함수는 ticket 식별자와 발급·소비 시각을 NULL로 둔다.
발급은 세 권한 칸이 모두 NULL일 때 ticket_id와 ticket_expires_at을 한 번만 채운다.
소비는 같은 미만료 ticket_id이며 consumed_at이 NULL일 때 그 칸을 한 번만 채운다.
중단 정리는 claim과 같은 사용자·승인 줄·실행 줄 잠금 안에서 consumed_at이 NULL이면 FAILED, 아니면 UNKNOWN으로 끝낸다.
ticket_expires_at과 consumed_at은 Java에서도 MICROS로 절삭해 MySQL DATETIME(6)과 정확히 대조한다.
issued_at 컬럼과 ticket 원문·서명은 저장하지 않는다.
발급·소비 응답은 실제 커밋 뒤에만 반환하며 실패와 롤백은 이전 권한 상태를 보존한다.
새 요청의 선조 식별자는 현재 저장 함수가 채우지 않는다.

세 본문은 기존 `TextCipher`로 각각 암호화하며 동일한 keyId여야 저장한다.
AAD는 `connector_action_execution:<action_id>:column:<컬럼 이름>:user:<소유자 번호>`다.
암호화가 꺼져 있으면 평문과 NULL keyId를 저장한다.
읽기는 저장된 keyId로 정하므로 NULL이면 현재 설정과 관계없이 평문을 읽고,
비NULL이면 현재 암호화가 꺼져 있어도 복호화를 거친다.
암복호화 실패, keyId 불일치와 원문 해시 불일치는 저장·읽기를 거절한다.
본문과 key 값, 권한 원문은 로그와 예외 메시지에 남기지 않는다.

action을 지우면 실행 내용도 지운다.
연결·바인딩과 이전 UNKNOWN의 번호는 당시 이력 값이며 해당 행 삭제에 따라 실행 내용을 지우지 않는다.
`supersedes_unknown_action_id`는 명시적 새 요청 경로를 구현하기 전까지 NULL로 둔다.
근거는 [ADR-20261010 / financial-execution-guard](../../docs/adr/ADR-20261010-financial-execution-guard.md)다.

최종 구매 승인으로 만든 `connector_action_execution` 은 승인 개정에서 계산한 결제 조건을 봉인한다. claim 은 주문서에서 다시 읽은 조건이 같을 때 한 번만 소비된다. `connector_action` 은 주문 확인, 결제 전 중단과 결과 불명을 기존 상태로, 인증 대기를 `WAITING` 과 `PAYMENT_AUTH` 넘기기로 기록한다.

### product_offer

상품 고르기 카드 한 장이다. 모델의 카드 도구 호출을 정책 판정이 가로채, 대시보드 준비 경로로 그 도구를 한 번 부른 결과를 남긴다.
카드는 승인 줄보다 먼저 생기고 승인 없이 끝나거나(취소, 30분) 승인 줄 하나를 낳아 수명이 승인 줄과 달라 따로 둔다.
흐름과 결정은 [구매 흐름 설계](../../docs/features/connectors/purchase-flow/design.md) 의 "PR3 상품 고르기 카드" 가 갖는다.

| 컬럼 | 타입과 제약 |
| --- | --- |
| `public_id` | BINARY(16) NOT NULL UNIQUE, 화면과 API 의 카드 번호 |
| `user_id`, `conversation_id`, `origin_execution_id` | BIGINT NOT NULL, FK 없음. 카드 도구를 부른 실행과 그 대화, 주인 |
| `connector_id`, `binding_id` | 그 호출의 플러그인과 바인딩. 마지막 선택 방식의 일반 대화 카드만 바인딩이 비어 있다 |
| `last_choice` | 마지막 선택 방식인지 구별한다. 이 카드는 열린 때부터 `checkout_draft`에 개정, 미리 읽기와 사람의 선택을 봉인하고 `choice`에 결제 수단과 배송지를 적지 않는다 |
| `dedupe_key` | VARCHAR(64) NOT NULL UNIQUE. 같은 도구 호출의 다시 오기를 한 카드로 묶는다. 승인 줄의 `dedupe_key` 와 같은 식이다 |
| `snapshot`, `snapshot_key_id` | MEDIUMTEXT, BIGINT NOT NULL. 플러그인이 낸 카드 원문 JSON 의 암호문과 그 key. 지난 구매가가 있어 늘 암호화하고, 암호화가 꺼져 있으면 카드를 만들지 않는다. AAD 는 `product_offer:<id>:column:snapshot:user:<주인>` |
| `checkout_draft`, `checkout_draft_key_id` | 주문서 준비 시각, 실행 트리, 연결 개정, 탭과 문서, 결제 조건과 카드 개정의 암호문과 사용자 key 번호. 기존 카드는 두 칸이 비어 있다. 마지막 선택 카드는 조합별 적립, 기본 카드와 포인트, 판매처 소식 받기 동의 기록(`consents`)도 여기에 봉인한다. 동의 기록은 카드가 닫힌 뒤에도 늦게 온 결과로 고친다 |
| `status` | `OPEN`, `CHOSEN`, `CANCELLED`, `EXPIRED`, `FOLDED`, `RETRIED`. 상태 이름은 `OfferStatus` 가 갖는다. 줄을 잠그고 대개 `OPEN` 에서 한 번 바뀐다. 예외는 둘이다. 하위 작업을 그만두거나 `replaces` 로 다시 할 때의 정리는 그 하위 작업이 띄운 수명이 지난 `OPEN`, `EXPIRED`, 승인 줄이 없는 `CHOSEN` 도 `CANCELLED` 로 적고 남은 준비 권한을 끝낸다. 다시 찾기는 멈춘 하위 작업의 가장 새 카드가 시간 지남(수명이 지난 `OPEN`, `EXPIRED`, 수명이 지난 구매 승인 카드의 `CHOSEN`)일 때만 `RETRIED` 로 적고 남은 준비 권한을 끝낸다. 수명이 지난 `OPEN` 은 읽을 때 `EXPIRED` 로 보이고, 고르기가 오면 `EXPIRED` 로 적는다. 같은 대화에 새 카드가 생기면 대화 줄을 먼저 잠그고 그 트랜잭션에서 같은 하위 작업(하위 작업이 아니면 하위 작업이 아닌 실행)이 띄운 수명 안의 `OPEN` 만 `FOLDED` 로 적는다. 고르기와 취소는 대화 줄을 쓰기 잠금으로 잠근 뒤에 다시 읽은 상태로 판단한다. 이미 고른 카드와 승인 줄은 바꾸지 않는다. 준비가 승인 카드를 열지 못하면 `CHOSEN` 을 `OPEN` 으로 되돌린다. 적용된 표 주석은 처음 네 값만 적는다. 주석만 고치려고 마이그레이션을 더하지 않는다 |
| `expires_at` | 만든 때부터 30분. 마지막 선택에서 별도 옵션 단계를 처음 열면 그때부터 30분이며, 조건을 다시 읽어도 늘어나지 않는다 |
| `choice` | VARCHAR(4096) NULL. 고른 판매처 번호와 이름, 주소, 옵션 글, 수량, 서버가 원문으로 다시 계산한 예상 합계(`total_krw`), 판매처를 누른 시각(`chosen_at`)을 담은 JSON. 누가 골랐는지(`by`: 사람 `USER`, 고르기를 맡긴 쇼핑 담당 `DELEGATED`, 후보가 하나라 고른 쇼핑 담당 `SINGLE`, 키가 없는 옛 카드는 사람)를 적는다. 다시 찾기를 누르면 누른 시각(`retried_at`)을 더하고, 고르지 않은 카드면 그 키 하나만 있는 JSON 이다. 최종 승인 경로를 고른 카드는 `final_purchase` 를 저장하고, 대화에 사용자 메시지를 남긴 고르기는 그 메시지 번호(`chosen_message_id`)도 저장한다. 하위 작업 카드의 사람 고르기와 쇼핑 담당의 고르기는 메시지 없이 고르므로 메시지 번호가 없다. 주문서 실행을 시작할 때 이 값을 다시 대조한다 |
| `action_id` | BIGINT NULL, FK 없음. 고른 뒤 열린 승인 줄(`connector_action.id`). 하나뿐이다 |

사용자 정리와 대화 정리가 줄째 지운다(`ProductOfferPurge`). 승인 줄은 카드를 가리키지 않는다.
브라우저 조작의 주문서 보호는 `idx_product_offer_user` 로 그 사용자의 초안만 찾는다. 수명이 지난 주문서라도 탭이 남아 있으면 범용 클릭을 계속 막는다.

## 사용자 브라우저 표

### user_browser

브라우저 하나다. 사용자 하나에 한 줄이다. 상태 전이는 [`docs/features/browser/user-browser/README.md`](../../docs/features/browser/user-browser/README.md) 가, 결정은 [ADR-20261007 / user-browser](../../docs/adr/ADR-20261007-user-browser.md) 가 갖는다.
`profile_key` 는 프로필 디렉터리 이름이다. 첨부 디렉터리 키와 같은 계산이지만 루트가 다르다.
`version` 은 낙관적 잠금이라 전이가 한 번에 하나씩만 일어난다.
`user_id` 에 외래 키를 둔다. 사용자 줄이 지워지면 이 줄도 지워진다.
`screen_passed_at`은 화면을 다른 일에 내준 시각이다. 이번에 켠 시각과 이 값 중 더 나중 시각을 카드와 승인의 기준으로 쓴다. 조건부 갱신은 같은 켜기에서 앞선 값만 바꾼다.
쿠키, 저장소, 열린 주소, 화면 프레임은 이 표에 없다. 로그인 세션은 프로필 디렉터리에만 남는다.
`human_held_at` 은 사람이 "직접 할게요" 로 브라우저를 쥔 시각이고 `RUNNING` 일 때만 뜻이 있다. 엔티티는 읽기만 하고 회수와 돌려주기는 조건부 갱신으로만 쓴다. 돌려주기, 끄기와 상태 맞추기만 비운다. 화면을 닫아도, 10분이 지나도 비우지 않는다. 결정은 [ADR-20261116 / browser-lock](../../docs/adr/ADR-20261116-browser-lock.md) 과 그것을 개정한 [ADR-20261208 / browser-owner](../../docs/adr/ADR-20261208-browser-owner.md) 가 갖는다.
`service_container_id` 는 브라우저 서비스의 열쇠 파일을 넘겨받고 뜬 컨테이너의 번호다. 켜기가 줄을 `RUNNING` 으로 둘 때 `container_id` 와 같은 값을 적고, 끄기와 상태 맞추기가 함께 비운다. 두 값이 다르면 그 컨테이너는 열쇠를 받지 못한 것이라 다음에 쓸 때 껐다 켠다. 열쇠는 이 표에 두지 않는다. 설계는 [브라우저 서비스 설계](../../docs/features/browser/browser-service/design.md) 의 "열쇠" 가 갖는다.
`agent_control_at` 은 이전 버전으로 되돌릴 때 쓰는 컬럼이다. 현재 스위치는 `app_user.browser_agent_off_at` 에 있다.

### browser_login_site_display

익명으로 받은 공개 문서와 대조한 로그인 사이트의 표시다. 등록 도메인(`site`)마다 한 줄이다. `display_name`과 `icon_png`는 따로 확인하고 각 값을 확인한 로그인 호스트(`name_host`, `icon_host`)와 읽기 시작한 시각(`name_read_at`, `icon_read_at`)도 따로 둔다. 로그인 호스트가 같은 카드에서만 그 값을 다시 쓴다. 더 나중에 읽기 시작한 성공 값만 해당 칸을 바꾼다. 그림은 최대 64×64 픽셀, 24 KiB의 정지 PNG다.

사용자와 대화의 외래 키가 없는 공용 표다. 열린 카드의 첫 표시는 `connector_action.login_site_display`가 갖는다. 첫 카드에 파비콘이 없었으면 그 선택도 카드가 닫힐 때까지 유지한다. 경계와 표시 순서는 [대화 안 로그인 설계](../../docs/features/browser/in-chat-login/design.md)가 갖는다.

### browser_saved_login

사용자가 사이트마다 저장한 로그인 정보와 간편인증 본인 정보다. 사용자 하나에 종류(`kind`)와 사이트(로그인 화면의 등록 도메인)마다 한 줄이고 `(user_id, kind, site)` 가 유일하다. 결정은 [ADR-20261201 / saved-login](../../docs/adr/ADR-20261201-saved-login.md), 판정과 흐름은 [로그인 정보 보관과 대화 안 로그인 설계](../../docs/features/browser/in-chat-login/design.md) 의 "PR2 저장 표" 가 갖는다.
`user_browser` 와 수명이 달라 브라우저를 지워도 남는다. `user_id` 에 외래 키를 두어 사용자 줄이 지워지면 함께 지워진다.
`username_sealed`, `password_sealed` 는 주인의 데이터 key 로 감싼 암호문이고 AAD 는 `browser_saved_login:<id>:column:<칸>:user:<user_id>` 다. 줄 번호가 AAD 에 들어가 값 없이 줄을 넣은 뒤 같은 트랜잭션에서 채운다. 두 칸과 `content_key_id` 가 비고 `login_method` 도 비면 사용자가 지운 줄이다.
`content_key_id` 는 `user_data_key.id` 이지만 다른 암호문 칸과 같이 외래 키를 두지 않는다.
`kind` 는 줄의 종류다. `LOGIN` 은 아이디와 비밀번호나 로그인 방식의 줄이고, `SIMPLE_AUTH` 는 간편인증 본인 정보의 줄이다. 같은 사이트에 두 종류의 줄이 함께 있을 수 있고 스위치와 지우기, 기록, 전환 전의 시도 상한은 줄마다 따로다.
`identity_sealed` 는 `SIMPLE_AUTH` 줄의 본인 정보 JSON(`app`, `name`, `birth`, `gender_digit`, `rrn_back`, `phone`, `carrier` 가운데 받은 칸만)을 같은 key 로 감싼 암호문이고 AAD 의 칸 이름은 `identity_sealed` 다. 그 줄의 아이디와 비밀번호 칸은 비어 있다. 목록 응답은 이름, 휴대폰 뒤 네 자리, 앱 이름만 풀고 나머지 칸은 화면에 넣기 직전에만 푼다. 보호 수준은 [서비스 연결 설계](../../docs/features/connectors/chat-service-connection/design.md) 의 "PR8 본인 정보 저장" 이 갖는다.
`login_host` 는 저장할 때의 로그인 화면 호스트이고 저장한 값은 이 호스트에만 넣는다.
`status` 는 저장한 값의 상태다. `READY` 는 그 값으로 로그인이 끝난 값이고, `UNVERIFIED` 는 그 값으로 로그인한 적이 없어 확인 안 됨인 값이다(받은 값을 사이트에 넣지 않고 저장했거나 사이트가 로그인을 받지 않은 때). 둘 다 다시 로그인에 쓰고, `UNVERIFIED` 는 그 값으로 다시 로그인이 끝나면 `READY` 가 된다. `RECHECK` 는 비밀번호가 틀렸다는 화면이 나와 쓰지 않는 값이다. 값 제약이 없는 `VARCHAR(16)` 이라 값을 더할 때 마이그레이션이 없다. 판정과 흐름은 [대화 안 로그인 설계](../../docs/features/browser/in-chat-login/design.md) 의 "PR11 확인 안 됨 저장" 이 갖는다.
`enabled` 는 「저장과 자동 다시 로그인」 스위치다. 값을 지워도 남아 꺼 둔 저장이 지우기로 다시 켜지지 않는다.
`cookie_clear_pending` 은 저장한 로그인 값을 지운 뒤 브라우저의 쿠키 삭제를 마칠 때까지 남기는 표시다. 값과 방식을 비우는 트랜잭션에서 켜고 쿠키를 지운 뒤 끈다. 지우기에 실패하면 표시를 남기고 켜진 브라우저는 끈다. 파티션 키를 나타낼 수 없는 쿠키는 건너뛰고, 그 쿠키만으로 표시를 켜 두지 않는다.
`login_method` 는 그 사이트의 로그인 방식 JSON 이다. 간편 로그인이면 `{"kind": "PROVIDER", "label", "name", "site", "options": [{"name", "label", "site"}]}`, 사이트 자체 아이디면 `{"kind": "SITE"}` 이고, 비면 방식을 모른다. `site` 는 판단이 그 단추에 정한 제공자의 등록 도메인이고, 다시 로그인은 단추 글이 바뀌어도 `site` 가 같은 단추를 누른다. `site` 가 없는 옛 기록은 같은 글의 단추를 찾고, 간편 로그인을 다시 마치면 `site` 가 채워진다. JSON 칸이라 마이그레이션 없이 더했다. 간편 로그인으로 들어온 사이트는 값 칸이 빈 채 이 칸만 있는 줄이고, 그 줄의 `login_host` 는 방식을 기록할 때의 사이트 로그인 호스트다. 스위치가 꺼진 줄은 이 칸을 쓰지도 새로 기록하지도 않는다. 간편 로그인이면 `account` 에 그 제공자의 계정 고르기에서 고른 계정 항목 안 글 덩어리마다의 HMAC 목록(주인 데이터 key 의 쓰임별 key, 원문 없음)을 둘 수 있고, 목록 API 는 이 칸을 내보내지 않는다. 판정과 흐름은 같은 설계의 "PR7 로그인 방식 저장" 이 갖는다. `account` 는 같은 설계의 "PR9 동의와 계정 고르기" 가 갖는다.
간편 로그인 방식의 `picked: true` 는 사용자가 그 사이트에서 제공자를 고른 것으로 확인했다는 표시다. 표시가 빠진 옛 방식은 목록에 남고, 다시 로그인할 때는 카드에서 사용자가 고른다. 기존 JSON 칸의 선택 값이라 마이그레이션은 없다.
`history` 는 `{"days": [...], "attempts": [...]}` 이다. `days` 는 날(UTC)과 종류, 까닭이 같은 사건을 한 항목으로 묶어 하루의 항목 수가 종류와 까닭의 쌍 수를 넘지 않는다. 시간으로 자르지 않는다. 꺼내기마다의 줄은 `work_log` 가 갖는다. `attempts` 는 기존 시간당 제한에 쓰는 최근 1시간의 다시 로그인 시각이다. [일마다 브라우저](../../docs/features/browser/browser-per-subtask/design.md)를 켠 뒤에는 이 배열을 쓰지 않고 재로그인 진행 상태를 원래 작업에 기록한다. 값, 아이디, 대화와 실행 번호는 넣지 않는다.
갱신은 같은 트랜잭션에서 새로 읽은 줄로 하고 `version` 으로 조건을 건다. 어긋나면 새 트랜잭션에서 한 번 더 한다.

## 작업 기록 표

### work_log

에이전트가 실행한 쓰기, 보내기, 화면 조작, 셸 명령, 비밀값 꺼내기를 한 줄씩 남긴다. 결정은 [ADR-20261203 / work-log](../../docs/adr/ADR-20261203-work-log.md), 쓰는 자리와 키는 [에이전트 도구 기본 열기 설계](../../docs/features/agent/open-agent-tools/design.md) 의 "PR5 작업 기록" 이 갖는다.
줄은 실행 직전에 커밋하고, 커밋하지 못하면 그 동작을 하지 않는다. 쓰는 길은 `WorkLogWriter.record` 하나다.
`user_id` 는 그 동작을 실행한 실행의 사용자이고 외래 키(ON DELETE CASCADE)가 있다. 사용자 정리가 먼저 줄을 지우고, 사용자 줄을 지우면 남은 줄도 함께 지워진다. `agent_id`, `conversation_public_id`, `execution_id` 는 지운 에이전트와 대화, 실행이 있어 외래 키를 두지 않는다. `agent_name` 은 기록할 때의 이름이다.
`(user_id, source_key)` 가 유일하다. 같은 동작을 다시 기록하면 새 줄 없이 앞 줄을 쓴다.
`summary` 는 인자를 읽지 않고 선언한 제목과 대상으로 만든다. 받는 사람, 본문, 명령처럼 인자에서 온 것은 원문에만 둔다.
`raw_sealed` 는 ADR-047 의 가림과 플러그인의 비밀 인자 가림([ADR-20261225 / plugin-secret-arguments](../../docs/adr/ADR-20261225-plugin-secret-arguments.md))을 거친 인자 원문을 주인의 데이터 key 로 감싼 암호문이고 AAD 는 `work_log:user:<user_id>:source:<source_key>` 다. 평문은 `{"text": 원문}` 이고, 64 KiB(UTF-8)를 넘으면 `{"head": 앞 64 KiB, "bytes": 전체 바이트 수, "sha256": 전체의 해시}` 다. 셸 명령처럼 fos-ctx 가 이미 앞부분만 보낸 원문도 같은 모양이고, 그 앞부분은 잘린 JSON 을 닫은 뒤 가린다(`TruncatedJson`). 비밀값 줄은 비어 있다.
줄을 바꾸는 길은 넷이다. `result` 와 `result_at` 은 비어 있을 때 한 번만 채운다. 대화 정리가 그 대화 줄의 `raw_sealed`, `raw_key_id` 를 비우고 `raw_erased_at` 을 적는다. 사용자 정리가 그 사용자의 줄을 지운다. 다른 길은 `WorkLogPlacementTest` 가 막는다.

## 할 일과 먼저 알리기 표

### follow_up

뜻과 판정은 [`docs/features/proactive/attention/README.md`](../../docs/features/proactive/attention/README.md) 가 갖는다.
`conversation_id` 는 에이전트의 제안이면 그 실행의 대화이고, 직접 더할 때 고르지 않았으면 비어 있다. `title_key` 는 정규화한 제목의 해시이고, 같은 할 일인지 이 칸으로 본다.
**`uk_follow_up_open_title`(`user_id`, `title_key`, `open_marker`)은 같은 할 일이 열린 채 둘이 되는 것을 막는다.**
`open_marker` 는 `PROPOSED` 와 `OPEN` 이면 1 이고 끝난 상태면 비어 있다. 유일 제약은 비어 있는 값을 서로 다르다고 보므로 끝난 줄은 걸리지 않는다. 이 칸은 유일 제약에만 쓴다.
외래 키는 사용자에만 둔다. 대화와 실행이 지워져도 줄은 남는다. 대화는 숨기기만 하기 때문이다.

먼저 살펴보기의 제안도 이 표의 `PROPOSED` 줄이다([ADR-20261101 / proactive-suggestion](../../docs/adr/ADR-20261101-proactive-suggestion.md)). 새 테이블을 만들지 않고 아래 칸을 더했다. 사람이 직접 더한 할 일은 네 칸이 모두 비어 있다. 대화 중 비서가 스스로 낸 제안과 예약 작업의 시작 글을 받은 할 일은 `detail_json` 과 `detail_key_id` 만 채운다.

- `detail_json` 은 시작 글과 시작 표시, 비서가 스스로 낸 제안의 카드 글을 사용자 데이터 key 로 암호화한 JSON 이고 `detail_key_id` 가 그 key 다. 암호화가 꺼져 있으면 평문이고 key 식별자는 비어 있다. 모양은 아래에 있다.
- `dedupe_key` 는 실행 번호와 결과 블록 안의 항목 식별자(없으면 순번)의 SHA-256 16진수다. `(user_id, dedupe_key)` 가 유일해 같은 실행의 같은 결과를 다시 받아도 제안이 하나다. 모델이 정한 topic 값으로 날짜를 넘는 중복을 막지 않는다.
- `expires_at` 은 받아들이지 않은 제안이 할 일 목록에서 빠지는 시각이다. 받아들이면 비운다.

옛 발견과 문제 후보를 옮긴 줄의 `dedupe_key` 는 `legacy:<옛 테이블>:<옛 번호>`(예: `legacy:proactive_check_finding:<번호>`)이고, 옛 분류 원문이 들었던 `detail_json` 은 제안 카드의 모양을 바꿀 때 다른 옛 살펴보기 제안의 본문과 함께 비웠다. 그 옛 표와 옮기던 기동 이관 코드는 지웠고, 옮긴 줄은 다른 제안 줄과 같게 다룬다. 옮기는 방법은 [`docs/features/proactive/proactive/flow.md`](../../docs/features/proactive/proactive/flow.md) 의 "옛 발견과 문제 후보 옮기기" 가 갖는다.

**`dedupe_key` 가 있거나 본문에 `proposal` 이 있는 줄이 비서가 낸 제안에서 온 줄이다.** 앞은 살펴보기의 제안이고 뒤는 대화 중 비서가 스스로 낸 제안이다. 대화를 지우면(정리 작업이 대화 본문을 지울 때) 받아들이지 않았거나 거절한 제안 줄은 본문과 함께 지우고, 받아들여 `OPEN` 이 된 줄은 할 일이라 남기되 `detail_json` 과 `detail_key_id` 를 비운다. 받아들인 줄의 본문을 풀지 못하면 제안인지 알 수 없어 함께 비운다. 사용자가 시킨 할 일과 예약 작업의 시작 글은 그대로 둔다.
같은 제목의 열린 줄이 있으면 `uk_follow_up_open_title` 때문에 새 제안 줄을 만들지 않는다.

**`payment_action_id` 가 없고 `detail_json` 이 있는 줄은 카드에서 바로 시작할 수 있다.** 본문은 `{"startText","started":{"conversationId","afterMessageId"},"proposal":{"reason","source","offer"}}` 이다. `proposal` 은 비서가 스스로 낸 제안에만 있고 받아들인 뒤에도 남는다. `started` 는 시작 글을 대기 줄에 넣었을 때만 있다. `afterMessageId` 는 넣을 때 그 대화의 마지막 메시지 번호라, 보낸 메시지를 그 뒤에서만 찾는다. 대기 글을 취소하면 `started` 를 지운다. 뜻은 [카드 내역 설계](../../docs/features/connectors/card-statement/design.md) 의 "할 일에서 시작하기" 가 갖는다.

**`payment_action_id` 가 있는 줄이 결제 할 일이다.** 결제 넘기기를 나중에 하기로 내릴 때 Control Plane 이 결제 묶음 첫 줄(`connector_action.id`) 번호를 적어 만든다. 외래 키는 두지 않고 색인만 둔다. 승인 줄은 대화 정리가 본문만 지우고 줄을 남기기 때문이다. 사람이 이 할 일을 끝냄이나 그만둠으로 닫으면 묶음도 끝난다. 뜻은 [결제 넘기기 설계](../../docs/features/connectors/payment-handoff/design.md) 의 "다시 알림 시계와 할 일로 내리기" 가 갖는다.

## 알림 표

### notification

알림 하나다([ADR-070](../../docs/adr/ADR-070-알림은-control-plane-의-notification-테이블이-원장이고-웹은-사용자-단위-sse-로-받는다.md)).
`id` 는 Control Plane 밖으로 나가지 않는다. 화면과 API 는 `public_id` 를 쓴다.
`body` 는 빈 문자열을 받는다. 도구 인자 원문, 비밀값, 모델 답 전문을 넣지 않는다. 예약 작업 완료와 아침 브리핑 알림은 모델이 답 끝에 쓴 요약 한 줄을 80자 안으로 넣는다(`NoticeSummary`, [알림 스펙](../../docs/features/proactive/attention/spec.md) DECISION25).
`target_type` 과 `target_public_id` 는 함께 채우거나 함께 비운다. 목록 화면을 가리키는 `ADMIN_CONNECTIONS`, `CONNECTIONS`, `ADMIN_SECRETS`(관리자 "서버 비밀값"), `PUSH_SETTINGS`, `ADMIN_QUALITY`(관리자 "품질", 배포 뒤 확인 실패 알림), `SAVED_LOGINS`("내 브라우저" 의 "저장한 로그인", 막은 꺼내기 알림), `AI_SUBSCRIPTION`(설정 "AI 구독", 개인 구독 토큰의 거절과 만료 알림), `ADMIN_MODELS`(관리자 "모델", 개인 구독 provider 를 부르지 못한 알림)만 `target_type` 을 채우고 `target_public_id` 를 비운다.
`source_public_id` 는 알림을 만든 원인(승인 줄, 화면 넘기기를 적은 판정 줄)의 공개 식별자다. 원인이 끝나면 이 번호로 그 알림만 읽음으로 바꾼다. 원인을 따로 가리키지 않는 알림과 옛 알림은 비어 있다.
`target_type` 이 `EXECUTION` 이면 `target_public_id` 대신 `target_execution_id` 에 실행 기록의 루트 실행 번호를 둔다. 실행 기록 화면이 요청자의 실행만 열어 번호가 남에게 새지 않는다. API 의 `targetId` 는 이 번호의 십진수 글이다. `RESULT_MESSAGE`(기본 대화의 지켜보기 결과 메시지)도 같은 칸에 그 결과를 낸 루트 실행 번호를 둔다.
`deliver_after` 는 조용한 시간에 미룬 알림의 보낼 시각(UTC)이다. 비어 있지 않은 줄은 목록, 읽지 않은 수, 모두 읽음, 사건, 웹 푸시, 기본 대화의 알림 줄에 나오지 않는다. 적힌 시각은 미룰 때의 예정이다. `NotificationReleaser` 는 받는 사람이 지금 조용한 시간이 아니면 이 칸을 비우고 그때 보통 알림처럼 내므로, 그 사이 조용한 시간을 바꾸면 새 설정을 따른다. 보낸 줄과 미루지 않은 줄은 비어 있다.
`created_in_quiet_hours` 는 알림이 생긴 때가 그때의 설정으로 받는 사람의 조용한 시간이었는지다. 뒤에 조용한 시간을 바꿔도 고치지 않는다. 이 칸이 생기기 전의 줄은 거짓이다.
`user_id` 에만 외래 키를 둔다. 갈 곳은 지워져도 알림을 남긴다. 보관 기간이 지난 줄은 읽었는지와 상관없이 지운다.

## 예약 작업 표

### task

예약 작업 하나다. 언제 발화하고 어떻게 시작하는지는 [`docs/features/proactive/schedule/README.md`](../../docs/features/proactive/schedule/README.md) 가 갖는다([ADR-076](adr/ADR-076-예약-작업은-control-plane-이-갖고-발화한-실행은-대화-turn-경로로-돈다.md)).
일정을 본체에 두고 작업 기준으로 발화하는 근거는 [ADR-20261016 / task-schedule-columns](adr/ADR-20261016-task-schedule-columns.md)가 갖는다.

- `owner_user_id` 는 누구의 권한으로 도는가이고 바뀌지 않는다. `agent_id` 는 주인이 고칠 수 있다
- `title_key_id` 와 `instruction_key_id` 가 비어 있으면 그 칸은 평문이다. 있으면 그 데이터 key 의 암호문이고 AAD 는 `task:<id>:title:user:<owner_user_id>` 와 `task:<id>:instruction:user:<owner_user_id>` 다. 외래 키를 두지 않는다. `title` 은 암호문이 들어가도록 `VARCHAR(512)` 이고 글자 수 상한(100자)은 평문에 대해 지킨다. 읽는 곳은 `Task.title()` 과 `Task.instruction()` 이다
- `start_text` 는 이 작업의 발화가 처음 만든 할 일에 붙일 글이다(300자까지). `start_text_key_id` 가 있으면 암호문이고 AAD 는 `task:<id>:start_text:user:<owner_user_id>` 다. 읽는 곳은 `Task.startText()` 이고, 풀지 못하면 없는 것으로 본다. 화면의 고치기는 이 칸을 받지 않아 바꾸지 않고 `contentHash` 에도 넣지 않는다
- `kind` 가 `CHECK` 인 줄은 매일 깨우기이고 `instruction` 과 `model_tier` 를 비운다
- `kind` 가 `BRIEFING` 인 줄은 사용자의 아침 브리핑이다. `instruction` 은 사용자가 쓴 브리핑 전체 지침이고 비우면 빈 글이다. `model_tier` 를 비우고 `notify` 는 `NEVER`, `missed_policy` 는 `SKIP` 이다. `agent_id` 는 만들 때의 기본 비서이고 발화 때 기본 비서를 다시 찾는다. 하루 발화 수에 세지 않는다([ADR-20261130 / morning-briefing](../../docs/adr/ADR-20261130-morning-briefing.md))
- `loop_enabled` 와 `snoozed_until` 은 `CHECK` 줄만 쓰던 매일 루프의 동의와 쉬기 끝 시각(UTC)이다. 매일 루프를 지워 읽는 곳이 없고 값만 남는다. 동의는 일정의 켜짐(`state`)과 다른 동의라 따로 둔다. 기본은 동의 없음이고 쉬기는 비어 있으면 쉬지 않는다
- `conversation_id` 는 `SINGLE` 일 때 결과를 쌓는 대화다. 첫 발화가 만들기 전에는 비어 있고, `NEW_PER_RUN` 은 늘 비어 있다
- `model_tier` 가 비면 발화가 대화의 모델 선택을 건드리지 않는다
- `user_instructed_at` 은 사용자가 지금 지시를 정한 때(UTC)다. 비어 있으면 발화가 바깥 서비스를 읽기만 한다. `instruction_unconfirmed` 는 비어 있는 까닭을 나눈다. 참이면 비서가 적은 지시라 화면에서 확인하거나 고쳐야 열리고, 거짓이면 기록이 없는 옛 작업이라 화면에서 다시 저장하면 열린다. `TURN` 이고 연결이 만들지 않은 줄만 쓴다([설계](../../docs/features/proactive/scheduled-write-permission/design.md#사용자가-정한-지시))
- 외래 키는 `owner_user_id` 에만 둔다. 에이전트와 대화는 지워도 행이 남는 표라 걸지 않는다
- `connector_id` 와 `connector_task_key` 는 플러그인이 선언한 정기 작업으로 만든 `TURN` 줄의 그 플러그인 id 와 선언 `id` 다. 사람이 만든 작업은 비어 있다. `connector_paused_at` 은 연결 해제가 그 줄을 멈춘 시각(UTC)이고, 다시 연결할 때 다시 켤 줄을 알아본다. 사람이 상태를 바꾸면 비운다. 유일 색인 `uk_task_owner_connector_key(owner_user_id, connector_id, connector_task_key)` 가 지운 줄(`ARCHIVED`)도 남겨 같은 선언으로 다시 만들지 않게 한다. 수명은 [월말 지출 리뷰 설계](../../docs/features/proactive/spending-review/design.md) 의 「연결이 만든 작업의 수명」 이 갖는다([ADR-20261130 / plugin-routines](../../docs/adr/ADR-20261130-plugin-routines.md))
- `evaluation` 은 품질 평가가 만들어 발화하는 작업인지다. 참이면 그 실행을 하루 한도에서 뺀다. 기본값은 거짓이고 엔티티 저장에서 빼며 `TaskRepository.markEvaluation` 으로만 바꾼다([하루 한도 설계](../../docs/features/admin/usage-daily-quota/design.md))
- `briefing_items` 는 `BRIEFING` 줄의 서비스 지침(`connectors` 의 플러그인 id 마다 글)과 웹 서비스 목록을 담은 JSON 이고, `briefing_items_key_id` 가 있으면 그 데이터 key 의 암호문이다. 엔티티 저장에서 빼고 `BriefingItems` 가 줄을 잠근 뒤 전용 `UPDATE` 로만 쓴다. 연결을 끊거나 스위치를 꺼도 그 플러그인의 지침은 지우지 않는다. 모양은 [브리핑 맞춤 지침 설계](../../docs/features/proactive/briefing-personalization/design.md) 의 "저장" 이 갖는다

**`check_owner_user_id`, `check_agent_id` 생성 열은 `CHECK` 일 때만 주인과 에이전트 번호를 채운다.** 두 칸의 유일 제약으로 깨우기 설정 하나를 강제한다. `TURN` 줄은 두 칸이 비어 있어 걸리지 않는다.
**`briefing_owner_user_id` 생성 열은 `BRIEFING` 일 때만 주인 번호를 채운다.** 그 칸의 유일 제약(`uk_task_briefing_owner`)으로 사용자마다 브리핑 줄 하나를 강제한다. 기준 스냅샷의 스키마 파일이 갖는다.
조건 지켜보기(`WATCH`)는 두 생성 열이 비어 있어 사용자마다 여러 줄을 둔다. `trigger_type` 은 `CRON`, `missed_policy` 는 `SKIP`, `notify` 는 `ALWAYS` 로 고정한다([설계](../../docs/features/proactive/condition-watch/design.md)). 아래 두 칸은 이 종류만 쓴다.

- `resumed_at`: 멈춘 지켜보기를 사용자가 마지막으로 다시 켠 시각이다. 만들기, 발화, 멈추기, 사용자가 없는 실행은 적지 않는다. 비어 있으면 한 번도 다시 켜지 않은 것이다
- `request_message_ids`: 처음 부탁과 그 뒤에 바꾼 조건이 담긴 사용자 메시지 번호의 JSON 배열이다. 10개까지 담는다. 원문은 복사하지 않고 읽을 때마다 `chat_message` 에서 읽는다. 메시지가 지워져도 번호는 남긴다
`CHECK` 는 같은 설정 줄을 다시 쓰고, 점검 대화를 쓰므로 `conversation_mode`, `conversation_id` 로 대화를 만들지 않는다.

일정은 작업 하나의 현재값이므로 같은 `task` 줄에 둔다. `trigger_type`은 `CRON` 또는 `ONCE`다.
`cron_expr`은 반복 일정에서만 채우고, `fire_at`은 한 번 실행하는 일정에서만 채운다.
작업은 시간대를 갖지 않는다. 일정은 서비스 시간대(`assistant.service-time.zone`)로 해석한다. `missed_policy` 는 놓친 발화 처리 방식이다.
`fire_at`과 `next_fire_at`은 UTC이고, 한 번 발화한 `ONCE`는 `next_fire_at`이 비어 있다.
`last_fired_at`은 마지막으로 처리한 예정 시각이다. 일정 수정과 발화는 같은 작업 줄을 잠그고 처리한다.
`(state, next_fire_at, id)` 색인으로 발화할 작업을 찾는다.

### task_run

발화 한 번이다. `(task_id, scheduled_for)` 가 유일해, 같은 예정 시각의 발화는 서버를 다시 띄워도 하나다.

- `owner_user_id` 는 그 발화 때의 작업 주인이다. 하루 발화 수를 조인 없이 세려고 따로 둔다
- `reason` 은 `SUCCEEDED` 면 비어 있거나, 답이 `[SILENT]` 뿐이거나 지켜보기가 새 소식이 없다고 하면 `NOTHING_TO_REPORT` 다. 사이트가 막아 지켜보기를 멈춘 회차는 `FAILED` 와 `SITE_BLOCKED` 다
- 아침 브리핑의 `SKIPPED` 는 읽을 연결(맡길 곳, 기본 비서의 켜진 연결)과 줄, 멈춘 일, 웹 서비스가 모두 없으면 `NO_CONNECTIONS`, 기본 비서 profile 에 판정 plugin 이 없으면 `BLOCKED` 다
- `execution_id` 는 대화 turn 이면 루트 실행 줄을 만들고 시작할 때(Hermes 로 보내기 전)에, 스킬 맡기기로 도는 발화면 끝난 모양을 받았을 때 찬다. 도는 동안의 도구 판정이 이 값으로 예약 작업의 실행을 알아보고, 할 일을 만든 실행의 예약 작업을 찾아 시작 글을 붙인다. 적용된 칸 주석은 끝난 뒤만 적는다
- `directed_writes` 는 이 발화의 지시가 시킨 쓰기 도구의 등록 이름(`mcp__...`)을 담은 JSON 배열이다. 도는 동안 한 번 적고, 비어 있으면 읽기만 한다
- `proactive_check_id` 는 `CHECK`, `WATCH` 발화가 연 점검 줄이다. 저장과 발화 연결을 한 트랜잭션으로 끝낸다
- 외래 키는 `task_id`에 둔다. 작업은 지워도 행이 남으므로 참조를 유지한다

## 먼저 살펴보기 표

### proactive_check

살펴보기 한 번이다. 실행별 토큰과 금액은 `agent_execution` 이 갖는다. 살펴보기 한 번의 비용은 `root_execution_id` 로 그 트리의 실행 줄을 합쳐 얻는다.

- `root_execution_id` 는 유일하다. 살펴보기 트리를 나누는 기준이라 실행 줄 하나가 두 살펴보기에 속하지 않게 한다. 실행 줄을 만들기 전에 실패하면 비어 있다
- `writes_allowed` 는 시작할 때 시작 종류로 정해 옮겨 적는다(`EVENT`, `KNOWLEDGE_SEED`, `MEMORY_ORGANIZE`, `PROFILE_SEED`, `TASK_SUGGEST`, `WATCH` 만 거짓). 에이전트 설정 컬럼 `agent.proactive_check_writes_allowed` 는 코드가 읽지 않는다. 이 이미지가 배포된 것을 확인한 뒤 다음 마이그레이션이 지운다([ADR-20261203](../../docs/adr/ADR-20261203-unattended-tools.md))
- `delegate_agent_ids` 는 브리핑과 비서 제안(`TASK_SUGGEST`) 시작 때 고른 전문 에이전트의 번호 배열이다. 도중 서비스 설정이 바뀌어도 이 목록으로 맡기기를 판정한다. 맡길 곳이 없으면 빈 배열이고, 이 컬럼을 두기 전의 브리핑과 다른 계기의 살펴보기는 NULL이다
- `resume_items` 는 아침 브리핑이 짚은 멈춘 일과 웹 서비스의 로그인 안내를 기록한다(`{"version":1,"items":[{"id":"r1","stops":[...],"lead","conversationId","work","stoppedAt","resumedAt","released":[]}]}`). 답을 남긴 브리핑 줄에만 있고 번호와 열쇠, 시각만 담아 사용자 글이 없다. `resumedAt` 은 [이어 하기] 로 다시 시킨 때이고 대기 글을 취소하거나 넣기 전에 실패하면 비운다. `released` 는 다시 시키려고 닫거나 그만둔 멈춤의 열쇠로, 다시 눌러도 그만둔 일로 세지 않는다. 엔티티 저장이 덮지 않게 줄을 잠근 뒤 전용 `UPDATE` 로만 적는다. 웹 서비스의 로그인 줄 항목은 `web`(웹 서비스 번호)을 더 갖고 `stops` 가 비며, `runExecutionIds` 에 [이어 하기] 로 연 읽기 turn 과 로그인 뒤 이어 가는 turn 의 루트 실행 번호를 적는다. 브라우저 범위 판정이 이 번호로 그 서비스 하나만 읽게 한다. 두 칸이 없는 옛 항목은 멈춘 일 항목으로 읽는다. 다른 줄과 이 컬럼을 두기 전의 브리핑은 NULL이다
- `report_opened_at` 은 요청자가 「보고 열기」 를 누르거나, 점검 대화를 처음 읽거나, 그 대화에 메시지를 보낸 때 채운다
- 지운 에이전트를 정리할 때 그 에이전트의 줄을 지운다. 비용은 `agent_execution` 에 남는다. 외래 키로 이 줄을 가리키는 표는 없다
- `trigger` 는 MySQL 의 예약어라 칸 이름을 `trigger_type` 으로 둔다
- `report_json` 은 봉인한 글이고 `report_key_id` 가 그 key 번호다. 엔티티 저장이 덮지 않게 `CheckReports` 가 전용 갱신으로만 적고 지운다. 살펴보기가 도는 동안 사용자가 그 대화를 지웠으면 적지 않는다. 다섯 칸 보고에 더해 다음 살펴보기의 입력에 실을 것을 담는다. `announced` 는 「새로 알릴 것」 으로 알린 발견 가운데 주제 키가 있는 것의 `topicKey`, `sourceUrl`, `title`, `facts`(알린 사실 모두. 없으면 비어 있다), `factsCut`(결과 블록의 상한을 넘어 사실이 잘렸는지)이고, `acceptedProblemKeys` 는 받아들인 문제 후보의 정규화한 문제 키다. 화면에는 다섯 칸만 보낸다. 봉인하기 전의 평문 보고는 `V20261225014122` 가 비웠다
- `new_findings`, `reference_findings`, `tree_input_tokens`, `tree_cached_input_tokens`, `tree_output_tokens` 는 읽는 곳이 없어 지웠다(`V20261105040324`). 비용은 `root_execution_id` 로 실행 줄을 합쳐 얻는다([`docs/features/proactive/proactive/design.md`](../../docs/features/proactive/proactive/design.md))
- `trigger_type` 은 `MANUAL`, `SCHEDULED`, `EVENT`, `BRIEFING`, `KNOWLEDGE_SEED`, `MEMORY_ORGANIZE`, `PROFILE_SEED`, `TASK_SUGGEST`, `WATCH` 다. `WATCH` 줄은 조건 지켜보기의 확인 한 번이고 점검 자리를 가리키며 보고가 비어 있다. `BRIEFING` 줄은 기본 대화(`conversation.purpose = ROOM`)를 가리키고 `writes_allowed` 가 참이며 보고(`report_json`)가 비어 있다. `KNOWLEDGE_SEED` 줄은 점검 자리를 가리키고 `writes_allowed` 가 거짓이며 보고가 비어 있다. 옛 자동 실행(`AUTONOMY`)이 연 줄은 `V20261105040321` 이 지웠고 값도 지웠다. `MEMORY_ORGANIZE` 줄은 하루 정리 실행 하나이고 점검 자리를 가리키며 `writes_allowed` 가 거짓이고 보고가 비어 있다. `PROFILE_SEED` 줄은 사용자 프로필 처음 나누기나 다시 나누기 실행 하나이고 점검 자리를 가리키며 `writes_allowed` 가 거짓이고 보고가 비어 있다. "마지막 살펴보기" 조회는 기억 작업 계기(`KNOWLEDGE_SEED`, `MEMORY_ORGANIZE`, `PROFILE_SEED`)와 `TASK_SUGGEST`, `WATCH` 를 뺀다. `TASK_SUGGEST` 줄은 맡길 일 탭의 비서 제안 실행 하나이고 점검 자리를 가리키며 `writes_allowed` 가 거짓이고 보고가 비어 있다
- `WATCH` 줄의 `result_text` 는 확인한 결과(지금 상태, 알렸는지, 알림 글, 출처, 멈춘 까닭)의 봉인 JSON 이고, `resume_items` 는 그 결과를 이어서 하기로 시작한 기록 한 항목이다.
- `result_text` 는 비서 제안 실행(`TASK_SUGGEST`)이 받은 카드 목록이고 사용자 데이터 key 로 봉인한다. 지금 적는 모양은 버전 2 (`{"version":2,"cards":[{"id","title","description","evidence","why","offer","goal","steps","category","basis","readIds","readFrom"}],"skipped":[...]}`)다. `description` 은 세 칸(`evidence`, `why`, `offer`)을 붙인 글이고, `readIds`, `readFrom`, `skipped` 는 비서가 적은 읽은 곳 기록이라 대조하지 않는다. 되풀이한 부탁의 예약을 권하는 카드에만 `asks`(그 부탁의 `chat_message` 번호 배열)가 더 있고, 부탁의 글은 적지 않는다([되풀이한 부탁의 예약 제안 설계](../../docs/features/proactive/repeat-schedule/design.md)). 지난 부탁 하나로 고른 카드의 `basis` 는 `ask:<chat_message 번호>` 이고, 날짜나 공개 정보로 고른 카드는 `public:<짧은 이름>@<날짜>` 다([맞춤 제안 카드 설계](../../docs/features/proactive/custom-suggestion/design.md#근거-종류)). 버전 1(`{"version":1,"cards":[{"id","title","description","goal","steps","category","basis"}]}`)로 적은 줄도 세 칸 없이 읽는다([맡길 일 목록 설계](../../docs/features/agent/task-catalog/design.md) 의 "근거를 보이는 제안"). `result_key_id` 가 봉인한 key 번호다. 다른 계기의 줄은 둘 다 NULL 이다. 살펴보기 한 번에 목록 하나라 본체 컬럼에 둔다. 엔티티 저장이 덮지 않게 결과를 받은 뒤 비어 있을 때만 전용 조건부 `UPDATE` 로 한 번 적고, 결과(`FINDINGS`)를 적는 끝 처리보다 먼저 적는다. 실행 줄의 `output_text` 에 두지 않는 것은 다 쓴 점검 자리의 대화 정리가 그 칸을 비우기 때문이다([ADR-20261208 / task-suggestions](adr/ADR-20261208-task-suggestions.md))
- `target_collection` 은 영역 하나만 보는 하루 정리 실행(`MEMORY_ORGANIZE`, 지금은 신원 실행)의 collection 이다. `target_collections`(JSON 글 배열)는 기본 비서가 받는 영역 전부를 보는 전체 실행이 연 때의 영역 집합이고, 그 줄의 `target_collection` 은 `NULL` 이다. 두 칸이 모두 빈 하루 정리 줄은 아무 영역도 쓰지 못한다. 이 컬럼을 두기 전의 줄은 `target_collection` 하나로 읽는다. 다른 계기의 줄은 둘 다 `NULL` 이다. 실행 하나에 집합 하나라 컬럼으로 둔다. 동작은 [기억](../../docs/features/memory/memory/flow.md) 의 "하루 정리" 가 갖는다

### knowledge_seed

개인 지식 처음 채우기([`docs/features/proactive/personal-knowledge/design.md`](../../docs/features/proactive/personal-knowledge/design.md) 의 "처음 채우기(PR1)")의 사용자별 작업 상태다. 사용자와 수명이 다른 일회성 상태라 `app_user` 의 컬럼으로 두지 않았다. 모든 줄이 끝나면 코드와 함께 지운다.

- 줄은 배포 마이그레이션(`V20261201234855`)만 넣는다. 그때 있던 사용자 가운데 평가 전용 사용자를 뺀 모두가 `PENDING` 이다. 뒤에 가입한 사용자는 줄이 없다
- `state` 는 `PENDING`, `RUNNING`, `DONE`, `SKIPPED`, `FAILED` 이고 `KnowledgeSeedRepository` 의 조건부 갱신으로만 바꾼다
- `attempts` 는 실패하거나 멈춘 시도 수다. 3 이면 `FAILED` 다. `proactive_check_id` 는 마지막으로 연 살펴보기 줄이고 외래 키를 두지 않는다
- `user_id` 가 기본 키이자 외래 키(`ON DELETE CASCADE`)라 사용자를 지우면 함께 지워진다

### 지운 발견·문제 후보 표

`proactive_check_finding`(결과 블록의 발견 하나)과 `proactive_check_problem`(버전 3 의 문제 후보 하나, [ADR-093](adr/ADR-093-문제-찾기는-살펴보기-결과의-문제-후보로-받고-control-plane-이-근거와-중복을-결정적으로-검사한다.md))은 `V20261105040322` 가 지웠다. 쓰임이던 다음 입력은 제안 줄과 `proactive_check.report_json` 이 갖고, 받아들인 문제 키는 `report_json` 에 남는다([`docs/features/proactive/proactive/design.md`](../../docs/features/proactive/proactive/design.md)).

## 품질 확인 표

### quality_run

배포 뒤 확인이나 품질 평가 한 번이 한 줄이다. 뜻과 결과의 모양은 [`docs/features/admin/agent-quality/design.md`](../../docs/features/admin/agent-quality/design.md) 의 「저장: `quality_run`」 이 갖는다.

**테이블을 늘리지 않는다는 결정(2026-11-01)의 예외로 사용자가 승인했다(2026-11-20).** 확인 한 번은 예약 작업과 수명과 뜻이 다르다. `task_run` 은 예약 작업 줄과 예정 시각의 유일 제약에 매여 있고, `decision_feedback_event` 는 보관 기간이 지나면 지워진다. 정기 평가와 문항 후보도 이 표와 `result_json` 에 둔다.

- `status` 는 `RUNNING`, `PASSED`, `FAILED` 이고 끝난 줄은 다시 바뀌지 않는다
- `kind` 는 `DEPLOY_CHECK`(배포 뒤 확인), `EVAL`(묶음 평가), `SCENARIO`(시나리오)다
- `result_json` 의 모양은 `kind` 마다 다르다. `DEPLOY_CHECK` 는 기능별 결과 배열, `EVAL` 은 단계와 묶음 결과, 문항 결과를 담은 객체다. `SCENARIO` 는 정의 id 와 버전, 단계별 상태와 기대, 관측 요약을 담은 객체이고 모양은 [`docs/features/admin/scenario-checks/flow.md`](../../docs/features/admin/scenario-checks/flow.md) 가 갖는다. 고정 까닭 코드, 숫자, 대화의 공개 식별자와 실행 번호만 담고 질문과 답 본문, 도구 인자를 담지 않는다. 실패한 기능과 문항의 대화와 실행 번호는 30일 뒤 비운다
- 줄은 지우지 않는다. `requested_by_user_id` 는 사용자를 지우면 비운다(`ON DELETE SET NULL`)
- `run_slot` 은 묶음 평가와 시나리오가 설치 전체에서 함께 쓰는 실행 슬롯이다. 쥔 줄만 `QUALITY` 이고 나머지는 NULL 이며, 유일 제약 `uk_quality_run_run_slot` 이 한 줄만 쥐게 한다. 비우기를 마치거나 정리 기한이 지나 격리할 때 비운다. 배포 뒤 확인 줄은 쥐지 않는다([ADR-20261203 / quality-run-slot](adr/ADR-20261203-quality-run-slot.md))
- `deadline_at` 은 묶음 평가와 시나리오의 실행 마감이다. 지나도 RUNNING 인 줄은 실행기가 죽었다고 보고 다음 시작이나 하루 정리가 끊김으로 끝내고 슬롯을 놓는다. 옛 줄과 배포 뒤 확인은 NULL 이라 마감이 없다
- 시나리오와 묶음 평가의 `model_call_count` 는 종료 때 확인한 모델 호출 수다. `model_calls_complete` 는 집계를 마치면 참, 수집 중이거나 덜 받았으면 거짓이다. 집계 도입 전 기록과 배포 뒤 확인은 NULL 이다

### quality_model_call

시나리오와 묶음 평가가 도는 동안 같은 품질 실행 아래 호출 순번과 턴 종료를 여러 줄로 둔다. 품질 실행을 닫을 때 확인한 합계와 집계 상태를 `quality_run` 에 적고 같은 트랜잭션에서 임시 줄을 지운다. 실행 종료를 재기동이나 마감이 처리할 때도 확인한 수를 남기고 임시 줄을 지운다. 모델의 요청과 응답 본문은 저장하지 않는다. [집계 기준](../../docs/features/admin/scenario-checks/design.md#모델-호출-집계)

## 배포 받지 않기 표

### deploy_pause

배포 중 Hermes 실행을 새로 여는 요청을 받지 않은 한 번이 한 줄이다. 뜻과 상태는 [무중단 배포 설계](../../docs/features/platform/zero-downtime-deploy/design.md) 의 "상태와 데이터" 절이, 결정은 [ADR-20261203 / deploy-intake](adr/ADR-20261203-deploy-intake.md) 가 갖는다.
닫은 줄은 배포마다의 기록이라 지우지 않는다. 사용자, 대화, 에이전트를 가리키지 않는 감사 기록이라 새 표로 두었다.

- `started_at` 은 켠 시각, `drained_at` 은 운영 조회에 끊길 일이 없다고 처음 답한 시각, `closed_at` 은 닫은 시각(모두 UTC)이다. 시각은 업무 시각이라 auditing 을 쓰지 않는다
- `forced` 가 참이면 강제 배포로 켠 줄이고 켤 때 `drained_at` 을 함께 적는다
- `close_reason` 은 `RELEASED`(배포가 풂), `ABORTED`(기다리는 중 3분 접음), `AUTO_RELEASED`(끊길 일 없음 뒤 15분 저절로 풀림)다
- `open_slot` 은 열린 줄만 `OPEN` 이고 닫으면 비운다. 유일 제약 `uk_deploy_pause_open_slot` 이 열린 줄을 하나로 지킨다

## 판단 피드백 표

### decision_feedback_event

제안 하나의 사건 한 줄이다. 덧붙이기만 하고 고치지 않는다. 옛 발견을 제안 줄로 옮길 때 사건 열쇠를 `check_finding:<번호>` 에서 `follow_up:<공개 식별자>` 로 바꾼 줄이 있다. 그 이관 코드는 지웠고 옮기지 못한 옛 열쇠의 줄은 그대로 남는다. 사건의 뜻과 보관은 [`docs/features/proactive/proactive/README.md`](../../docs/features/proactive/proactive/README.md) 가 갖는다. `subject_key` 가 같은 제안의 사건을 잇는 열쇠이고, `<종류>:<식별자>` 모양이다.
사용자를 지우면 함께 지운다. 다른 사용자는 관리자여도 읽지 못한다.
`conversation_id` 의 외래 키도 `ON DELETE CASCADE` 지만 대화 줄은 지우지 않으므로, 대화를 지우면 서비스가 `conversation_id` 로 그 대화의 사건을 지운다.
실행을 지우면 그 번호 칸만 비운다(`ON DELETE SET NULL`). 살펴보기 줄을 가리키던 `source_check_id` 는 읽는 곳이 없어 지웠다(`V20261105040323`). 살펴보기와는 `origin_execution_id` 로 잇는다.
제목, 본문, 인자, 결과 글, 모델이 쓴 글을 담는 칸이 없다. 바뀐 칸은 이름만 남기고 값은 담지 않는다.

카드의 숨김, 미루기, 복원 같은 제어 사건도 이 표에 남는다. 아래 칸이 쓰인다.
지금 화면의 판정은 지워 그 노출, 열기, 동작과 제어 사건은 더 생기지 않는다([까닭](../../docs/features/proactive/attention/flow.md#후보와-trigger)). 이미 저장된 줄은 보관 기간 정리를 따른다.

| 칸 | 뜻 |
| --- | --- |
| `card_key` | 같은 항목이 다른 카드에 있을 때 숨김과 미루기의 범위를 나눈다. 값은 카드 열쇠를 대문자로 쓴 것이다. 제어 사건(`DISMISSED`, `POSTPONED`, `RESTORED`)만 갖는다 |
| `until_at` | 미루기가 끝나는 시각 |
| `event_key` | 서버가 만든 사건 열쇠. `(user_id, event_key)` 가 유일(`uk_decision_feedback_event_user_event_key`)해 같은 키의 재전송이 한 줄이 된다 |
| `subject_version` | 제어 사건에서는 그때 항목의 상태 지문이다. |
| `reason_code` | 사건을 남긴 까닭의 고정 이름이다. 지운 지금 화면의 옛 줄에는 `ATTENTION_HIDE`, `ATTENTION_SNOOZE`, `ATTENTION_RESTORE` 와 `<계기>@<판정>` 이 남아 있다 |

- `subject_type` 이 `ATTENTION_ITEM` 인 줄은 지운 지금 화면이 남긴 것이다. 저장된 줄을 읽으려고 enum 이름만 남긴다
- `OPENED` 도 지운 지금 화면의 사건이라 이름만 남긴다. `SHOWN` 은 비서 제안 카드의 본 기록이고, `subject_type` 이 `ATTENTION_ITEM` 인 `SHOWN` 만 지운 지금 화면의 옛 줄이다. `ACTED`, `RESTORED` 는 맡길 일 목록이 쓴다
- **색인 `idx_decision_feedback_event_control`(`user_id`, `card_key`, `subject_key`, `id`)이 현재 제어를 읽는다.** 카드와 항목마다 `id` 가 가장 큰 제어 사건이 현재값이다
- 제어 사건은 부르는 쪽 트랜잭션에서 필수로 저장하고 실패하면 요청도 실패한다
- 보관 기간 정리(`DecisionFeedbackCleaner`)는 카드마다 항목마다 마지막 숨김과 기한이 안 지난 미루기를 남긴다
- 옛 `attention_control`, `attention_event` 의 값은 `event_key` 가 `legacy:attention_control:<번호>`, `legacy:attention_event:<번호>` 인 줄로 복사했고 두 테이블은 지웠다. 이관한 줄은 `subject_type` 이 `ATTENTION_ITEM` 이고 판정(`attention`)과 신선도는 옮기지 않았다

하다 만 일의 이어 하기와 비서의 제안 카드도 이 표의 사건이다. 뜻은 [맡길 일 목록 설계](../../docs/features/agent/task-catalog/design.md) 의 "숨기기와 시작 기록(PR3)" 이 갖는다.

- `subject_type` 은 `TASK_CATALOG_STOP`, `subject_key` 는 멈춤 열쇠마다 `task_catalog_stop:<멈춤 열쇠>`(`action:<공개 번호>`, `ask:<메시지 번호>`, `question:<실행 번호>`), `card_key` 는 `TASK_CATALOG` 다. `conversation_id` 는 그 일의 대화라 대화를 지우면 함께 지운다
- 다시 시킴은 `DISMISSED`(`TASK_CATALOG_RESUME`), 다시 시킴 취소는 `RESTORED`(`TASK_CATALOG_RESTORE`)다. 다시 시키려고 닫거나 그만둔 멈춤은 카드 열쇠 없는 `ACTED`(`TASK_CATALOG_RELEASE`)이고 8일 안의 것만 읽는다. 없어진 맡길 일 탭이 남긴 숨김 줄(`TASK_CATALOG_HIDE`)은 새로 쓰지 않고 읽지 않는다
- `subject_version` 은 한 번에 다시 시킨 일의 대표 멈춤 열쇠다
- 비서 제안 카드는 `subject_type` 이 `TASK_CATALOG_BASIS`, `subject_key` 가 `task_catalog_basis:<근거 해시>`, `card_key` 가 `TASK_CATALOG` 다. 근거 해시는 정규화한 근거 글(`knowledge:year-end-tax@2027-01-15` 꼴)을 사용자 데이터 key 에서 뽑은 key 로 낸 HMAC-SHA256 의 앞 32자이고, KEK 가 없는 설치는 사용자 번호를 섞은 SHA-256 의 앞 32자다. 근거 글은 담지 않는다
- 제안 숨기기는 `DISMISSED`(`TASK_CATALOG_HIDE`), 시작은 `DISMISSED`(`TASK_CATALOG_START`), "이런 건 빼 줘" 는 `DISMISSED`(`TASK_CATALOG_EXCLUDE`), 되돌리기는 `RESTORED`(`TASK_CATALOG_RESTORE`)다. 시작도 제어 사건이라 보관 정리 뒤에도 마지막 제어가 남아 같은 근거를 다시 제안하지 않는다. `TASK_CATALOG_EXCLUDE` 는 적은 제안 하루에만 카드를 빼고 같은 근거를 막지 않는다. 대화가 없어 `conversation_id` 는 비어 있다
- 제안 카드가 화면에 보인 기록은 `SHOWN` 이다. `event_key` 가 `task_catalog_shown:<근거 해시>:<제안 하루의 날짜>` 라 같은 날 다시 봐도 한 줄이다. 제어 사건이 아니라 `card_key` 를 비우고 `reason_code`, `subject_version` 도 비운다. 다음 제안의 입력이 30일 안의 줄로 봤는지를 가린다. 뜻은 [맞춤 제안 카드 설계](../../docs/features/proactive/custom-suggestion/design.md#본-기록) 가 갖는다

할 일 끝내기 확인 카드도 이 표의 사건이다. 뜻은 [확인 카드 설계](../../docs/features/proactive/follow-up-confirm-card/design.md) 의 "카드 저장" 과 "카드 상태" 가 갖는다.

- `subject_type` 은 `FOLLOW_UP_CONFIRM`, `subject_key` 는 `follow_up_confirm:<답 루트 실행 번호>:<할 일 공개 식별자>` 다. `conversation_id` 는 그 대화, `origin_execution_id` 는 답의 루트 실행이다
- 카드가 생김은 `SURFACED`(주체 `AGENT`, `reason_code` `FOLLOW_UP_CONFIRM`, `card_key` 없음, `event_key` 는 `subject_key` 와 같다)이고, 그대로 둠은 `DISMISSED`(주체 `USER`, `reason_code` `FOLLOW_UP_KEEP`, `card_key` `FOLLOW_UP_CONFIRM`, `event_key` 는 `follow_up_confirm_keep:<답 루트 실행 번호>:<할 일 공개 식별자>`)다. `(user_id, event_key)` 유일로 같은 답의 같은 할 일은 한 장이고 그대로 둠도 한 줄이다
- 카드 상태는 저장하지 않는다. 읽을 때 할 일 줄의 상태와 그대로 둠 사건으로 정한다. 제목과 기한, 모델이 쓴 글은 담지 않는다
- 보관 기간 정리에서 뺀다. 대화를 지우면 `conversation_id` 로, 사용자를 지우면 외래 키로 지운다. reaction replay 읽기 모델에도 넣지 않는다

정비 사건(바로 보관 `MAINTENANCE_APPLIED` 와 새로 생기지 않는 옛 `MAINTENANCE_PROPOSED`, `MAINTENANCE_CONFIRMED`, `MAINTENANCE_DENIED`)은 같은 표에 남는다([`docs/features/memory/memory/flow.md`](../../docs/features/memory/memory/flow.md) 의 "정비 루프"). 열쇠는 `memory:<번호>`, 동작 종류(`ARCHIVE`, `DEDUP`)는 `reason_code`, 보관 사건은 보관하기 전, 옛 사건은 그때의 revision 번호가 `subject_version` 이다.
`detail`(JSON, 비어 있을 수 있음)이 보관 사건과 옛 후보 사건의 규칙 버전, 모드(`APPLY`, 옛 `PROPOSE`), 그때의 신호 값과 옛 확인 사건이 확인한 후보 사건의 번호를 담는다. 정비 사건이 아닌 줄은 비어 있다. 제목과 본문은 담지 않는다.

## 암호화 key 표

### user_data_key

사용자 한 명이나 그룹 하나의 데이터 key(DEK)를 KEK 로 감싼 것이다. 주인마다 한 줄이다.
원문 key 는 저장하지 않는다. KEK 는 데이터베이스 밖의 서버 파일에 있고, 이 표에는 어느 KEK 로 감쌌는지만 적는다.
근거와 위협 모델, 감쌀 때의 AAD 는 [ADR-20261008 / data-encryption](adr/ADR-20261008-data-encryption.md) 에 있다.

- `kek_id` 는 감싼 KEK 의 id 다. KEK 를 바꾸면 기동 작업이 새 id 로 다시 감싸고 `rewrapped_at` 을 적는다
- `user_id` 와 `group_id` 가운데 하나만 찬다(`ck_user_data_key_owner`). 그룹 줄은 그룹 기억을 암호화한다([ADR-20261103 / memory-encryption](adr/ADR-20261103-memory-encryption.md))
- `user_id` 와 `group_id` 가 각각 유일하다. 한 주인의 본문은 key 하나로 암호화한다. 같은 주인의 첫 저장 둘이 겹치면 한쪽이 이 제약에 걸려 다시 읽는다
- 사용자 정리는 `user_id` 로만 지워 그룹 줄을 건드리지 않는다. 그룹 줄은 그룹을 지우는 흐름이 생기면 함께 지운다
- `user_id` 에 외래 키를 두지 않는다. `conversation` 과 `agent_execution` 도 사용자에 외래 키가 없어, 메시지 저장이 이 표 때문에 실패하지 않게 한다

**이 줄을 지우면 그 사용자의 암호문은 누구도 풀지 못한다.** 사용자 정리가 마지막 단계에서 이 줄을 지워 본문을 없앤다([ADR-20261101 / user-purge](adr/ADR-20261101-user-purge.md)).
본문 칸 쪽은 이 표에 외래 키를 두지 않는다. 이 줄을 지우는 길을 막지 않기 위해서다.

### server_secret

서버 비밀값이다. 이름마다 한 줄이고 값은 KEK 로 바로 감싼 암호문이다. 데이터 key 층을 두지 않는다.
결정과 옮기는 값, 남기는 값은 [ADR-20261120 / server-secret](../../docs/adr/ADR-20261120-server-secret.md), 읽고 쓰는 코드는 `crypto.domain.ServerSecrets` 와 그 구현 `DatabaseServerSecrets` 가 갖는다.

- `name` 이 기본 키다. 지금 쓰는 이름은 `vapid`(웹 푸시 VAPID 키), 플러그인 OAuth 의 `oauth_app:*`, `connector_oauth_signing` 이다. `vapid` 의 값은 비밀 키와 공개 키, 연락처를 담은 JSON 이고 `meta_json` 에는 공개 키와 연락처만 둔다. OAuth 줄의 이름과 값은 [플러그인 OAuth 연결 설계](../../docs/features/connectors/connector-oauth/design.md) 의 「서버 비밀값 줄」 이 갖는다. 뒤 단계의 이름(profile key, provider key)은 그 단계가 더한다. 기존 환경에 남은 `browser_gateway` 줄은 없어진 브라우저 중계의 서명 비밀이고 읽지 않는다
- 공용 작업 지식은 제안자 집계에 `task_knowledge_proposer`, 같은 제안 판정에 `task_knowledge_proposal` 을 쓴다. Control Plane 이 처음 쓸 때 만들고 KEK 로 감싼다. 비밀값을 바꾸면 기존 지문과 더 이상 대조할 수 없다.
- 감쌀 때 AAD 는 `server_secret:<name>` 이다. 암호문을 다른 이름의 줄로 옮기면 풀리지 않는다
- `kek_id`, `sealed_value`, `prefix` 가 NULL 이면 값이 비었다. 지운 값도 줄은 남긴다. 줄이 있다는 것이 「옛 설정 가져오기를 이미 했다」 는 표지다
- `prefix` 는 화면에 보일 앞부분이다. 값이 16자 이상일 때만 앞 4자를 둔다(`SecretPrefix`)
- `meta_json` 은 비밀이 아닌 부가 값이다. 원문이나 앞부분을 넣지 않는다
- `updated_by` 는 바꾼 사용자 번호이고 외래 키가 없다. 기동 때 옛 설정에서 가져온 값이면 NULL 이다
- KEK 를 바꾸면 `DataKeyRewrapper` 가 `user_data_key` 와 함께 이 표의 옛 KEK 줄도 다시 감싼다

## 원고 생성 재시도 대응

`content_draft_creation_request`와 `content_draft_creation_call`은 응답 캐시가 아니라 소비한 생성 식별자의 대응이다.
생성 키와 전송 키, 각 식별 고정 키는 각각 BINARY(32) UNIQUE다.
범위 배열과 최초 입력 지문의 정의는 [첫 MCP 생성의 재시도 식별](../../docs/features/chat/content-draft/flow.md#첫-mcp-생성의-재시도-식별)이 갖는다.
해시로 조회한 뒤 저장한 owner·대화·profile·origin·루트와 session·호출 번호를 Java 값으로 정확히 비교한다.
본문과 암호화 key, 토큰과 서명은 두 표에 복사하지 않는다.

생성 요청의 CREATED는 최초 requestHash와 공개 draft UUID가 모두 있고 GONE은 둘 다 없다.
새 마이그레이션의 CHECK가 이 관계를 확인한다.
전송 대응은 생성 요청 행에 FK로 붙으며 cascade로 지우지 않는다.
사용자·대화·실행과 원고에는 삭제 cascade FK를 두지 않는다.
purge와 자체 만료는 기존 콘텐츠 잠금 안에서 GONE으로 바꾸고 본문을 지워도 두 대응을 보존한다.
STALE은 기존 원고와 최초 지문을 유지하므로 CAS 회복 뒤 같은 요청으로 현재 판을 읽을 수 있다.
완료된 origin에 등록된 child가 계속 호출할 수 있어 두 대응에는 원고의 30일 보관 기간을 적용하지 않는다.

<!-- 문서 양식: data-schema
남은 절:
- 관리 원칙 > 본문 칸과 운영 조회
- 플러그인 표 > product_offer
- 판단 피드백 표 > decision_feedback_event
-->
