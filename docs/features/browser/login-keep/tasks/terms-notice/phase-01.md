# Phase 01. terms 절 시드와 답 끝 약관 줄

**Execution profile**: standard

## 목표

쿠팡 공용 playbook 에 `terms` 절을 더하고, 답을 저장할 때 사람이 없는 실행이면 약관 줄을 붙이며 보인 사이트를 `app_user.site_notices.terms` 에 적는다.

**범위 외**: 브라우저 도구 결과의 `site_terms`, 품질 묶음, 문서 갱신(phase-02).

## 컨텍스트

**요구사항**: REQ5

**근거 문서**: `docs/features/browser/login-keep/spec.md`, `docs/features/browser/login-keep/design.md` 의 "답 끝 안내 줄", "약관 안내", "사이트마다 한 번의 기록"

- PR1 이 만든 `chat/turn/application/AnswerSiteNotices.java` 가 유지 줄을 붙이고, `user/application/SiteNotices.java` 가 `keep` 칸만 더한다. 이 phase 는 같은 두 클래스에 `terms` 를 더한다.
- 브라우저 도구는 화면을 열거나 읽을 때 `TaskKnowledgeTrail.visitScreen` 으로 그 실행에 `TASK_SITE_VISIT`(playbook 사이트 key)를 남긴다. `TaskKnowledgeTrail.visitedSites(root)` 가 실행 트리의 방문 사이트를 돌려준다.
- 공용 playbook 절 덧붙이기는 `db/migration/V20261206142758__AppendPlaybookSections.java` 가 한다. 새 마이그레이션은 예약한 `V20261206142820__coupang_terms_playbook.java` 이다.

## 의도 메모

- 사이트를 알아내는 길을 설계의 "브라우저 도구 사건의 호스트" 대신 이미 저장되는 `TASK_SITE_VISIT` 로 한다. 도구 줄 사이트(`BrowserToolSites`)는 프로세스 메모리라 답 저장 때 다시 읽을 수 없다. 설계에 개정 줄을 단다.
- 사람이 없는 실행은 범위 실행마다 그 트리 전체(하위 작업 포함)의 방문을 본다. 예약 작업의 하위 작업이 쿠팡을 열어도 결과 답에 한 번 붙어야 하기 때문이다.
- `site_notices.terms` 값은 그 playbook 의 첫 `domains` 를 `LoginSites.site` 로 바꾼 등록 도메인이다.

## 작업 항목

### 1. 쿠팡 terms 절 시드

- `backend/core/src/main/resources/playbooks/coupang-terms-20261206142820/PLAYBOOK.md`: `## 약관 {#terms}` 절. 본문 첫 줄 "쿠팡은 약관으로 AI 접속을 금지해 계정 이용이 제한될 수 있어요", 다음 줄부터 근거(2026-12-04 약관, 보도, 로그인 없는 검색도 해당, 안내만 하고 일은 멈추지 않음).
- `V20261206142820__coupang_terms_playbook.java`: 그 폴더의 절을 `V20261206142758__AppendPlaybookSections` 의 덧붙이기 로직으로 붙인다(그 클래스의 `append` 를 패키지 안에서 부를 수 있게 연다. 체크섬은 리소스로 정해져 바뀌지 않는다).

### 2. `ServicePlaybooks` 의 terms 읽기

`Optional<SiteTerms> terms(String siteKey)` 와 `Optional<SiteTerms> termsForHost(String host)`. `SiteTerms(String siteKey, String site, String notice)` 는 `memory/taskknowledge/application/dto` 에 둔다. 절 key 상수 `terms` 는 `PlaybookFormat.TERMS`.

### 3. `SiteNotices.addTerms`

`addKeep` 과 같은 잠금 읽기와 `UPDATE` 로 `terms` 배열에 더한다. 공통 로직을 칸 이름 인자로 나눈다.

### 4. `AnswerSiteNotices` 의 약관 줄

`append` 가 유지 줄 다음에 약관 줄을 붙인다. 범위 실행마다 `TaskKnowledgeTrail.visitedSites` 로 방문 사이트를 모아 `terms` 절이 있는 사이트를 고른다.
- 답 글에 안내 문장이 그대로 있으면 `addTerms` 로 적기만 한다(대화와 사람 없는 실행 모두).
- `TurnIntent.unattended(intent)` 이고 답에 문장이 없으면 `addTerms` 가 새로 더한 사이트만 문장 그대로 한 줄로 붙인다.
- `[SILENT]` 예약 답은 지금처럼 아무것도 하지 않는다.

### 5. 테스트

- `backend/core/src/test/java/com/bifos/assistant/memory/taskknowledge/application/CoupangTermsPlaybookTest.java`: 앞 버전까지 migrate 뒤 전체 migrate 하면 쿠팡 본 파일에 `{#terms}` 절이 한 번 붙고, 다시 돌려도 한 번이다.
- `backend/app/src/test/java/com/bifos/assistant/chat/LoginKeepNoticeTurnTest.java` 에 사례를 더한다: 예약 작업 답에 한 번 붙고 다음 예약 답에는 안 붙는다, 대화 답에 문장이 있으면 `terms` 에 적히고 문장이 없으면 줄을 붙이지 않는다, 사람 없는 답에 이미 문장이 있으면 줄을 더 붙이지 않는다, `[SILENT]` 은 그대로다, `keep` 칸을 지우지 않는다.
- `backend/app/src/test/java/com/bifos/assistant/user/SiteNoticesTest.java`: `addTerms` 가 `keep` 을 남긴다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*CoupangTermsPlaybookTest' --tests '*AppendPlaybookSectionsTest' :app:test --tests '*LoginKeepNoticeTurnTest' --tests '*SiteNoticesTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/resources/playbooks/coupang-terms-20261206142820/PLAYBOOK.md` | 신규 |
| `backend/core/src/main/java/db/migration/V20261206142820__coupang_terms_playbook.java` | 신규 |
| `backend/core/src/main/java/db/migration/V20261206142758__AppendPlaybookSections.java` | 수정 (append 공개 범위) |
| `backend/core/src/main/java/com/bifos/assistant/memory/taskknowledge/domain/PlaybookFormat.java` | 수정 (TERMS) |
| `backend/core/src/main/java/com/bifos/assistant/memory/taskknowledge/application/ServicePlaybooks.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/taskknowledge/application/dto/SiteTerms.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/user/application/SiteNotices.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/AnswerSiteNotices.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/memory/taskknowledge/application/CoupangTermsPlaybookTest.java` | 신규 |
| `backend/core/src/testFixtures/java/com/bifos/assistant/testsupport/TestPlaybookData.java` | 수정 (약관 절 심기) |
| `backend/app/src/test/java/com/bifos/assistant/chat/LoginKeepNoticeTurnTest.java` | 수정 (약관 줄 사례) |
| `backend/app/src/test/java/com/bifos/assistant/user/SiteNoticesTest.java` | 수정 |
| `docs/features/browser/login-keep/design.md` | 수정 (구현 개정 줄, DECISION18) |
