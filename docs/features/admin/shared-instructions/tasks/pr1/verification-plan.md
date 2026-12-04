# 공통 지침 PR1 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 고친 적 없는 그룹의 관리자, 같은 그룹의 MEMBER, 다른 그룹의 관리자 | `SharedInstructionAdminTest` 의 목록 읽기 사례를 실행한다 | 열한 절 모두 `DEFAULT` 이고 지금 글과 기본값이 같다. MEMBER 는 `FORBIDDEN`, 다른 그룹의 저장은 보이지 않는다 | H2 통합 테스트(`./gradlew test`) | worker | 없음 | PR 전 |
| REQ2 | 두 그룹의 평가 사용자와 에이전트, 가짜 Hermes | `SharedInstructionRunTest` 를 실행한다 | 저장한 그룹의 실행 지침에서 "이 서비스의 기능" 절 자리에 더한 문장이 있고 다른 그룹 실행에는 없다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ2 | 줄이 없는 그룹 | `SharedInstructionsEquivalenceTest` 를 지우기 전 phase 에서 실행한다 | 세 범위 결과의 SHA-256 이 main 의 값과 같다 | 단위 테스트 | worker | 없음 | PR 전 |
| REQ3 | 관리자 | `SharedInstructionAdminTest` 의 공백 저장, 세 배 길이, 빈 줄과 `#` 줄, 기본값과 같은 글 사례 | 공백은 `SHARED_INSTRUCTION_BLANK` 이고 줄이 없거나, 고친 절이면 이력과 지금 글이 그대로다. 세 배 길이는 저장된다. 기본값과 같은 글은 `DEFAULT` 로 읽힌다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ4 | 관리자 | 한 절을 21번 저장한다 | 이력 20개, 첫 저장본 없음, 버전마다 저장한 사람 이름과 때 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ5 | 다섯 번 고친 절 | 버전 3 과 기본값으로 차례로 되돌린다 | 지금 글과 조립 결과의 그 절이 버전 3 본문이고 이력 맨 위에 새 버전, 기본값으로 되돌린 뒤 `DEFAULT` 와 되돌린 관리자의 마지막 저장 칸, 조립은 기본값 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ6 | `baseDefault` 가 지금 기본값과 다른 줄 | 목록을 읽고 `KEEP`, `ADOPT` 를 보낸다 | `DEFAULT_CHANGED` 와 두 기본값이 오고 조립은 고친 글을 쓴다. `KEEP` 뒤 `MODIFIED`, `ADOPT` 뒤 `DEFAULT` | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ7 | 같은 버전을 읽은 두 관리자 | 같은 `revision` 으로 차례로 저장하고, 줄이 없는 절에 동시에 첫 저장을 보낸다 | 뒤 저장은 `SHARED_INSTRUCTION_CONFLICT` 이고 이력은 하나만 늘었다 | H2 통합 테스트와 PR CI 의 MySQL 검사(`SharedInstructionAdminMysqlTest`) | worker | push | PR 전 |
| REQ1, REQ2 | 배포된 운영 | 배포 뒤 고친 그룹이 없는 상태에서 실행 기록의 지침 지문이 배포 전과 같은지 본다 | 지문이 바뀌지 않는다 | 운영 | 코디네이터 | 배포 | PR 뒤 |
| REQ4 | 관리자 | 64KB 를 넘는 글을 저장하고 다시 읽는다 | 저장되고 같은 글로 읽힌다. MySQL 에서는 마이그레이션이 넓힌 `MEDIUMTEXT` 컬럼에 쓴다 | H2 통합 테스트와 PR CI 의 MySQL 검사(`SharedInstructionAdminMysqlTest`, 마이그레이션 스키마 대조 `MysqlMigrationTest`) | worker | push | PR 전 |
