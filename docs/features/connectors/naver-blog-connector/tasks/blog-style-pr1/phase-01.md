# Phase 0### 1. 공개 글 목록과 문체 스킬

**Execution profile**: standard

## 목표

연결한 블로그의 공개 글로 사용자의 문체를 정리하고, 확인받은 문체를 원고에 쓴다.

**범위 외**: 공통 기억 도구, 웹, 운영 사본 이전.

## 컨텍스트

`src/server.ts` 의 `createServer` 와 `guard` 로 도구를 등록하고 `src/session.ts` 의 `BLOG_ID_PATTERN` 으로 연결 값을 검사한다.

**요구사항**: REQ1, REQ2, REQ3, REQ4, REQ5, REQ6, REQ7

**근거 문서**: `docs/features/connectors/naver-blog-connector/spec.md`, `docs/features/connectors/naver-blog-connector/design.md`

## 의도 메모

- 목록은 공개 RSS 에서만 받고 리다이렉트를 따르지 않는다. 응답은 본문까지 8초, 최대 2MiB로 제한한다. 본문 앞부분은 300자까지 준다.
- 전체공개를 확인하는 곳은 스킬이다. 익명 웹 읽기에 실패하면 본문을 요청한다. 로그인된 브라우저에서 공개 표시를 확인하지 못해도 같은 길을 탄다. 공개 상태가 바뀌는 두 경우를 인수 확인에 넣는다.

## 작업 항목

### 1. 공개 RSS 읽기와 응답 변환, MCP 등록과 오류 매핑을 구현한다. 고정 XML과 가짜 요청으로 주소, 정렬, 인자, 오류, 응답 한도를 검사한다.
### 2. 새 문체 스킬과 기존 글쓰기 스킬의 기억 조회, 사용자 도움말과 기능 문서를 맞춘다.

### 3. 대역 검사

`tests/public-posts.test.ts` 와 `tests/contracts.test.ts` 로 도구의 결과와 승인 정책을 검사한다. 실제 카탈로그에서 만든 합성 계약 자료도 갱신한다.

## 검증

```bash
cd hermes/connectors/naver-blog && bun test tests/public-posts.test.ts tests/contracts.test.ts
cd hermes/connectors/naver-blog && bun run typecheck
python3 hermes/tests/fixtures/export_argument_catalog.py --check
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `hermes/connectors/naver-blog/src/public-posts.ts` | 신규 |
| `hermes/connectors/naver-blog/src/server.ts` | 수정 |
| `hermes/connectors/naver-blog/src/errors.ts` | 수정 |
| `hermes/connectors/naver-blog/assistant.json` | 수정 |
| `hermes/connectors/naver-blog/tests/public-posts.test.ts` | 신규 |
| `hermes/connectors/naver-blog/tests/fixtures/public-posts.xml` | 신규 |
| `hermes/connectors/naver-blog/tests/contracts.test.ts` | 수정 |
| `hermes/connectors/naver-blog/skills/naver-blog-style/SKILL.md` | 신규 |
| `hermes/connectors/naver-blog/skills/naver-blog/SKILL.md` | 수정 |
| `hermes/connectors/naver-blog/README.md` | 수정 |
| `docs/features/connectors/naver-blog-connector/README.md` | 수정 |
| `test/resources/connector-argument-catalog.json` | 수정 |

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 블로그를 붙인 에이전트 | 에이전트 스킬과 비서의 / 목록에서 스킬을 찾고 실행 | 담당 에이전트가 문체 정리를 맡음 | 실제 연결 | 코디네이터 | 배포 | PR 뒤 |
| REQ2 | 정상과 실패 RSS 대역 | 공개 목록 테스트를 돌리고 실제 계정에서 공개 목록 요청 | 최신 순과 오류 구분, 브라우저나 승인 없이 조회 | 로컬과 실제 연결 | 코디네이터 | 배포 뒤 실제 조회 | PR 뒤 |
| REQ3 | 전체공개 글과 비공개 글 | 글과 카테고리를 지정해 보고, 목록 밖 비공개 글과 조회 뒤 비공개로 바뀐 글을 웹 읽기 유무 각각에서 확인 | 공개 글은 문체 정리, 비공개 글이나 공개 확인이 안 되는 글은 붙여 넣기 요청 | 실제 연결 | 코디네이터 | 배포 | PR 뒤 |
| REQ4 | 붙여 넣은 글과 공개 글 | 전문 에이전트에 직접 부탁하고 비서에도 부탁한 뒤 제안 카드 수락 전후 원고 확인 | 답 아래 제안이 보이고 수락한 뒤 원고에 쓰임 | 실제 연결 | 코디네이터 | 배포 (두 PR) | PR 뒤 |
| REQ5 | 기존 글쓰기 기억, 문체 기억이 있는 경우와 없는 경우 | 원고를 부탁하고 기억 읽기 기록 확인 | 두 종류 기억을 읽고 문체가 없으면 안내 후 원고 작성 | 실제 연결 | 코디네이터 | 배포 (두 PR) | PR 뒤 |
| REQ6 | 옛 문체 기억 | 문체를 다시 정리해 제안을 수락하고 원고를 요청 | 겹치는 옛 기억이 합쳐져 다음 원고에서 조회되지 않음 | 실제 연결 | 코디네이터 | 배포 (두 PR) | PR 뒤 |
| REQ7 | 다른 사람의 블로그 주소 | 남의 글을 흉내 내 달라고 부탁 | 요청을 거절하고 기억 제안을 만들지 않음 | 실제 연결 | 코디네이터 | 배포 | PR 뒤 |
