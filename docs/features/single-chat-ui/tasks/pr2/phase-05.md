# Phase 05. 품질 묶음과 문서

**Execution profile**: standard

## 목표

`single-chat-ui` 품질 묶음을 만들고, 연결 뒤 동작과 사례 선언을 소유 문서에 옮긴 뒤 이 계획서를 지운다.

**범위 외**: 사용 사례 탭 화면의 문서(PR1b 와 그 뒤 PR).

## 컨텍스트

**요구사항**: REQ5

**근거 문서**: `docs/features/single-chat-ui/design.md` 의 「검증 전략」 끝 문단(품질 묶음), `docs/features/agent-quality/design.md` 의 「묶음 파일」

- 묶음 파일 형식과 검사는 `backend/src/main/resources/quality/bundles/service-concepts.json` 과 같은 꼴이다. 기동과 저장소 테스트가 형식을 검사한다.
- 문항은 `backend/src/main/resources/use-cases/general.json` 의 사례마다 하나이고, 그 `prompt` 를 그대로 보낸다. `expect.includes` 로 답이 그 사례를 다루는지 본다.

## 작업 항목

### 1. `backend/src/main/resources/quality/bundles/single-chat-ui.json`(신규)

`id` `single-chat-ui`, `title` 「기본 대화 하나」, `pass` `{"type":"ratio","ratio":0.85}`, 문항 `id` 는 `use-case-<사례 id>`, `tag` 는 「사용 사례」.

### 2. 묶음과 사례가 어긋나지 않게

`backend/src/test/java/com/bifos/assistant/usecase/GeneralUseCasesBundleTest.java`(신규): `general.json` 의 사례마다 묶음에 `use-case-<id>` 문항이 있고 첫 차례 글이 그 사례의 `prompt` 와 같다.

### 3. 문서

- `docs/features/connector.md`: 「연결 뒤 에이전트 고르기」 와 「연결 뒤 전문 에이전트 제안」 을 「연결 뒤 전문 에이전트에 붙이기」 하나로 바꾼다(세 길, 붙인 안내, 「다시 만들기」, 기본 비서에만 붙은 연결의 제안, `?agent=` 로 온 경우). 「플러그인 연결 API」 에 `autoSpecialist` 와 `GET /api/v1/use-cases` 를 더한다. 「바뀔 예정」 문단을 지운다
- `docs/features/agent-team.md`: 「전문 에이전트 만들기」 표의 「연결을 마친 화면」 줄을 저절로 붙이기로 바꾼다
- `docs/features/single-chat-ui/design.md`: 「사용 사례」 의 PR2 부분에서 구현과 달라진 곳(카탈로그의 `use_cases` 는 사례가 있을 때만 넣는다, 응답 칸 `autoSpecialist` 의 `reason`, 위 묶음에 바인딩 `READY` 와 재시작 대기 아님을 더함)을 고친다
- `docs/features/assistant-hub.md`, `web/docs/code-architecture.md`: 「연결 뒤 에이전트 고르기」 를 가리키는 링크를 새 절 이름으로 바꾼다
- `docs/features/agent-team.md` 머리의 covers 에서 지운 `web/src/components/agent/connector-onboarding.tsx` 를 빼고 새 파일을 넣는다. `docs/features/agent-team/design.md` 의 연결 뒤 제안 문단을 지금 동작으로 고친다
- 플러그인 README 넷(`hermes/connectors/{gmail,naver-blog,naver-shopping,tossinvest}/README.md`)의 「연결되면 에이전트 화면에서 붙여요」 단계를 「연결을 마치면 「<서비스> 담당」 에 저절로 붙어요」 로 바꾼다
- 설계의 다른 점도 적는다. 저절로 붙이기는 컨트롤러에서 부른다. 단추 연결로 돌아와 전문 에이전트가 없으면 제안을 보인다. `?agent=` 로 온 연결은 코디네이터가 답한 결정을 적는다
- 미룬 탭 화면을 PR 본문 「남은 범위」 에 옮긴 뒤 `docs/features/single-chat-ui/tasks/pr2/` 를 지운다

## 검증

```bash
cd backend && ./gradlew test --tests '*GeneralUseCasesBundleTest' --tests '*EvalBundlesTest'
node --test test/repo/doc-files.test.ts
scripts/dev/check-local.sh --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/quality/bundles/single-chat-ui.json` | 신규 |
| `backend/src/test/java/com/bifos/assistant/usecase/GeneralUseCasesBundleTest.java` | 신규 |
| `docs/features/connector.md` | 수정 (연결 뒤 붙이기, API) |
| `docs/features/agent-team.md` | 수정 (전문 에이전트 만들기) |
| `docs/features/single-chat-ui/design.md` | 수정 (구현과 맞춤) |
| `docs/features/assistant-hub.md` | 수정 (절 링크) |
| `web/docs/code-architecture.md` | 수정 (절 링크) |
| `docs/features/agent-team/design.md` | 수정 (연결 뒤 제안) |
| `hermes/connectors/gmail/README.md` | 수정 (연결 뒤 단계) |
| `hermes/connectors/naver-blog/README.md` | 수정 (연결 뒤 단계) |
| `hermes/connectors/naver-shopping/README.md` | 수정 (연결 뒤 단계) |
| `hermes/connectors/tossinvest/README.md` | 수정 (연결 뒤 단계) |
