# Phase 02. 공통 항목 넣기와 사이트 파일 정리 데이터 마이그레이션

**Execution profile**: standard

## 목표

배포 한 번에 공통 항목의 첫 본문을 넣고, 관리자가 고치지 않은 사이트 파일을 정리본으로 바꾸며, 고친 파일에는 남은 겹친 줄을 표시한다.

**범위 외**: 런타임 편집과 표시(phase 01), 도구와 지침(phase 03).

## 컨텍스트

**요구사항**: REQ1, REQ5

**근거 문서**: `docs/features/browser/browser-playbook/design.md` 의 "첫 본문", "배포가 사이트 파일을 한 번 정리하기", "실패와 일관성"

- 앞 전환 마이그레이션 `backend/core/src/main/java/db/migration/V20261206142728__SeedServicePlaybooks.java` 의 리소스 읽기와 체크섬 방식을 따른다. 원래 본문은 그 마이그레이션의 `originals()` 다.
- 새 마이그레이션은 `V20261206142748__SeedBrowserPlaybook.java` 이고 리소스는 `playbooks/browser-seed-20261206142748/PLAYBOOK.md` 와 `playbooks/browser-cleanup-20261206142748/<사이트>/<경로>` 다.

## 의도 메모

- 사이트 이름을 코드에 두지 않는다. 정리 대상은 리소스 폴더가 정한다.
- 정리본은 절 key 를 더하거나 옮기지 않는다. 리소스 테스트가 본다.
- 갱신은 `WHERE id = ? AND revision = 1` 이고 바뀐 줄 수가 1 이 아니면 실패한다.

## 작업 항목

### 1. 리소스

공통 항목 첫 본문(절 `read-first`, `popups`, `expand`, `next-page`, `frames`, `verify-after`, `slow-page`, `handoff`)과 올리브영, 쿠팡, 네이버 쇼핑 파일의 정리본을 쓴다. 횟수와 사이트 이름, 승인과 결제 규칙은 공통 본문에 넣지 않는다.

### 2. 마이그레이션

설계 1~5 단계를 한 트랜잭션에서 한다. 이력 줄은 `changed_by_user_id` 를 비운다. 겹친 줄은 원래 본문에 있고 정리본에 없는 줄(빈 줄, `#` 줄 제외)을 앞뒤 공백과 목록 기호를 뺀 뒤 비교한다.

### 3. 이 phase 를 검증하는 `backend/core/src/test/java/com/bifos/assistant/memory/taskknowledge/application/BrowserPlaybookSeedTest.java`

리소스 테스트(정리본과 나머지 초기값 합친 형식 검사, 절 key 목록 같음, 첫 본문의 형식과 개인 정보, 다른 사이트의 `title` 과 `domains` 값 없음)와 마이그레이션 테스트(빈 DB, 공통 항목이 이미 있는 DB, 고친 사이트 파일이 있는 DB).

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*BrowserPlaybookSeedTest' --tests '*ServicePlaybookSeedTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/db/migration/V20261206142748__SeedBrowserPlaybook.java` | 신규 |
| `backend/core/src/main/resources/playbooks/browser-seed-20261206142748/PLAYBOOK.md` | 신규 |
| `backend/core/src/main/resources/playbooks/browser-cleanup-20261206142748/` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/memory/taskknowledge/application/BrowserPlaybookSeedTest.java` | 신규 |
