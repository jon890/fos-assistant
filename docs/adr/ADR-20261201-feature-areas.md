## ADR-20261201 / feature-areas: 기능 문서는 영역 폴더 아래 기능 폴더 하나에 두고 README 맨 위에 진행 상태를 적는다

- **status**: `accepted`
- Date: 2026-12-01
- 개정 2026-12-06: 결정 1의 기능 폴더에 흐름 문서 `flow.md` 를 더한다. 근거는 [ADR-20261206 / flow-docs](ADR-20261206-flow-docs.md) 가 갖는다.
- 개정 2026-12-15: 옮기기가 끝나 옛 자리의 문서를 옮기던 `move-features.ts` 와 `feature-areas.json` 의 `features` 대응표를 지웠다. 목록 만들기는 `scripts/docs/area-index.ts` 가 맡는다. 결정 4, 5 가 바뀐다(사용자 결정 2026-12-15).
- 개정 2026-12-12: 파일 길이 검사를 폐지하면서 문서 길이 알림만 `scripts/checks/repo/check-doc-length.mjs` 로 옮겼다. 아래의 `check-file-length.mjs` 는 옛 이름이고, 한도와 알림 동작은 그대로다.
- [ADR-20261009 / feature-docs](ADR-20261009-feature-docs.md) 의 「루트 `docs/features/<기능>.md` 를 기능마다 하나 둔다」 와 「`features/` 아래에 하위 디렉터리를 두지 않는다」 를 대체한다. 기능 문서가 갖는 내용, `covers:`, 500줄 알림, 플러그인별 기능 문서의 예외는 그대로다.
- [ADR-20261102 / feature-loop](ADR-20261102-feature-loop.md) 1절의 자리 `docs/features/<id>/` 를 `docs/features/<영역>/<id>/` 로, 「같은 이름의 기능 파일이 있어야 한다」 를 「기능 폴더에 `README.md` 가 있어야 한다」 로 바꾼다. 스펙, 설계, 계획이 각각 갖는 것은 그대로다.

### 결정

1. 기능 하나는 `docs/features/<영역>/<id>/` 폴더 하나다.
   지금 동작은 그 폴더의 `README.md`(옛 `docs/features/<id>.md`)가, 합의한 변경은 `spec.md`, 구조는 `design.md`, PR 하나의 계획은 `tasks/<계획>/` 이 갖는다.
   기능 폴더에는 이 파일만 둔다.
2. 영역은 `scripts/docs/feature-areas.json` 의 `areas` 에 있는 것만 쓴다.
   기능이 어느 영역인지 애매하면 README 의 주제로 정하고, 영역을 새로 만들지 않는다.
   영역을 더하거나 바꾸려면 그 파일을 고치는 PR 에서 까닭을 적는다.
3. 기능 README 는 제목 다음 첫 줄에 진행 상태를 `상태: <값>` 으로 적는다.

   | 값 | 뜻 |
   | --- | --- |
   | `구현됨` | 스펙의 요구가 모두 들어왔거나, 스펙 없이 지금 동작만 적는 기능이다 |
   | `일부 구현` | 스펙의 PR 일부만 들어왔다. 무엇이 들어왔는지는 README 본문이 적는다 |
   | `설계까지` | 스펙과 설계가 있고 아직 구현하지 않았다 |
   | `스펙만` | 스펙만 있다 |
   | `종료` | 기능 제공을 끝냈다. README 에 기존 기록과 지금 이용할 수 있는 경로를 둔다 |

   구현 전 README 는 지금 동작을 억지로 채우지 않는다. 지금 어디서 비슷한 일을 하는지만 가리킨다.
4. 기능 목록 `docs/features/README.md` 와 영역 목록 `docs/features/<영역>/README.md` 는 직접 고치지 않는다.
   `node scripts/docs/area-index.ts` 가 기능 README 의 제목과 상태 줄에서 만든다. 상태의 원본은 기능 README 하나다. 플러그인을 제거한 뒤에도 당시 기능 문서는 `종료` 상태로 같은 자리에 둘 수 있다.
5. 옛 꼴(`docs/features/<id>.md`, `docs/features/<id>/spec.md`)은 다시 생기면 실패한다.
   옛 자리에 파일이 생기면 `docs/features/<영역>/<id>/` 로 직접 옮긴다.

검사는 아래가 한다.

- `test/repo/doc-files.test.ts`: 영역 폴더만 허락, 기능 폴더의 허락한 파일, 기능 README 와 상태 줄, 목록 파일이 만든 내용과 같은지 본다.
- `scripts/ci/run/check-feature-covers.mjs` 와 `scripts/ci/run/feature-covers.test.ts`: 기능 README 의 `covers:` 를 본다.
- `scripts/checks/check-file-length.mjs`: 기능 README 가 500줄을 넘으면 알린다.

### 맥락

2026-12-01 에 `docs/features/` 에는 기능 파일 49개와 기능 폴더 40개가 한 층에 놓여 있었다.
같은 기능의 파일과 폴더가 목록에서 떨어져 보였고, 구현하지 않은 기능도 기능 폴더가 있으면 같은 이름의 기능 파일이 있어야 해서 「아직 구현하지 않았다」 한 줄짜리 파일이 생겼다.
어느 기능이 어디까지 됐는지 한눈에 보이지 않았다.

### 대안 기각

- 기능 폴더만 두고 영역을 나누지 않는다: 폴더 49개가 한 층에 남아 찾기 어려운 것은 그대로다.
- 상태를 영역 목록 표에만 둔다: 기능을 고치는 PR 이 다른 파일의 표를 함께 고쳐야 하고, 둘이 어긋나도 알 수 없다.
- 영역을 기능 id 의 접두사로 나타낸다(`chat-reference`): 이미 있는 id 를 모두 바꿔야 하고 품질 묶음 id 와 코드 주석이 함께 바뀐다.

### 감당할 것

경로가 한 마디 깊어져 코드 주석과 문서의 링크가 길어진다.
영역 이름과 같은 기능(`chat`, `memory`, `proactive`)은 `docs/features/chat/chat/` 처럼 같은 이름이 두 번 나온다.
열린 PR 은 main 을 합친 뒤 이동 스크립트를 한 번 돌려야 한다.
