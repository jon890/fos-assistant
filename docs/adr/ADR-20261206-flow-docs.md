## ADR-20261206 / flow-docs: 흐름은 Mermaid 그림 중심의 흐름 문서로 나누고 기능 README 는 핵심만 둔다

- **status**: `accepted`
- Date: 2026-12-06
- [ADR-20261009 / feature-docs](ADR-20261009-feature-docs.md) 결정 1의 "그 파일은 기능의 요구와 끝에서 끝까지의 흐름을 함께 갖는다" 를 고친다. 흐름은 기능 폴더의 `flow.md` 가 갖는다.
- [ADR-20261102 / feature-loop](ADR-20261102-feature-loop.md) 2절 표의 기능 파일 칸 "지금 동작하는 기능의 요구와 끝에서 끝까지의 흐름" 을 고친다. 기능 README 는 핵심과 링크를, `flow.md` 는 흐름을 갖는다.
- [ADR-20261201 / feature-areas](ADR-20261201-feature-areas.md) 결정 1의 기능 폴더에 둘 수 있는 파일에 `flow.md` 를 더한다.
- [ADR-20261009 / docs-per-module](ADR-20261009-docs-per-module.md) 의 "루트 `docs/` 아래 하위 디렉터리를 두지 않는다" 에 `docs/flows/` 예외를 더한다.

### 결정

1. **기능 README 는 핵심만 둔다.** 처음 보는 사람과 에이전트가 읽고 무엇을 하는 기능인지, 어디를 보면 되는지 알 만큼이다. 제목, 상태 줄, `covers:` 줄, 몇 줄의 설명, 처음 볼 코드와 문서 링크를 둔다. `covers:` 줄은 README 에 그대로 둔다.
2. **기능 하나의 흐름은 기능 폴더의 `flow.md` 에 둔다.** 자리는 `docs/features/<영역>/<id>/flow.md` 다. 머리에 Mermaid 그림 하나를 두고, 그 아래 단계와 분기 절에 지금 동작의 규칙을 적는다. 에이전트가 저장소를 빠르게 훑을 때 읽는 맥락 문서 역할도 한다.
3. **여러 기능을 거치는 여정은 `docs/flows/` 에 둔다.** 흐름 하나가 파일 하나이고 [`docs/flows/INDEX.md`](../flows/INDEX.md) 가 목록과 작성 규칙을 갖는다. 기능 셋 이상을 거치는 사용자 여정일 때 만든다. 단계마다 기능의 `flow.md` 로 링크하고, 규칙과 값(상한, 문구, 상태 이름)을 다시 적지 않는다.
4. **흐름 문서는 문서 감사 때 모아서 맞춘다.** 기능 PR 마다 고치지 않는다. 머리의 `대조: YYYY-MM-DD (main <짧은 SHA>)` 줄이 마지막으로 코드와 대조한 시점이다. 감사는 대조 날짜 뒤에 그 흐름이 링크한 기능 README 나 그 기능의 covers 코드가 바뀌었으면 발견으로 올린다(`.claude/docs-audit-overlay.md`).
5. **기능을 한꺼번에 옮기지 않는다.** 이 결정의 PR 은 구조와 예시(`agent/multi-task-card`, `agent/delegated-ask`, 여정 `delegated-work`)만 옮긴다. 나머지 기능은 영역마다 뒤 PR 로 옮긴다. 옮기기 전의 기능 README 는 지금처럼 흐름을 함께 가져도 된다.

검사는 아래가 한다.

- `test/repo/doc-files.test.ts`: 기능 폴더의 `flow.md` 와 `docs/flows/` 의 `INDEX.md`, 흐름 파일만 허락한다.
- `test/repo/doc-links.test.ts`: 흐름 문서의 링크와 절 이름을 본다.
- `test/repo/doc-code-references.test.ts`: `flow.md` 와 `docs/flows/` 의 백틱 코드 이름이 코드에 있는지 본다.
- `scripts/ci/run/check-feature-covers.mjs`: covers 경로를 바꾼 PR 이 그 기능의 README 나 `flow.md` 중 하나를 고쳤으면 경고하지 않는다.

### 맥락

기능 README 는 요구와 흐름을 함께 가져 길어졌다. `agent/multi-task-card` 는 한 문단에 상태 이름, API 경로, 화면 문구가 섞여 처음 보는 사람이 무엇을 하는 기능인지 알기 어려웠다.
여러 기능을 거치는 여정은 한 장으로 볼 곳이 없었다. 예를 들어 "맡긴 일이 끝나기까지" 는 큰 작업 카드, 질문 카드, 대화 안 로그인, 브라우저 차례, 결과 다시 전달의 README 에 조각으로 나뉘어 읽는 사람이 이어 붙여야 했다.

### 대안 기각

- 모든 흐름을 `docs/flows/<영역>/<id>.md` 로 모은다: 기능을 고칠 때 기능 폴더와 흐름 폴더 두 곳을 오가야 한다.
- 지금 구조에 그림만 더한다: README 가 계속 길고, 여러 기능을 거치는 여정을 한 장으로 볼 곳이 여전히 없다.

### 감당할 것

흐름 문서는 문서 감사 주기로만 맞추므로 그 사이에 코드보다 낡을 수 있다. 읽는 사람은 `대조:` 줄의 날짜를 보고 그 뒤의 변경은 코드와 기능 README 로 확인한다.
옮기는 동안 README 에 흐름을 가진 기능과 `flow.md` 로 나눈 기능이 섞인다.
기능 README 를 가리키던 절 이름 참조는 그 절이 `flow.md` 로 가면 함께 고친다. `doc-references` 테스트가 놓친 참조를 잡는다.
