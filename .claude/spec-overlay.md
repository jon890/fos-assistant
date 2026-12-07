# spec 저장소 설정

spec 과 technical-design 단계에서 저장소 문서 규칙을 확인한다.
technical-design 은 자기 오버레이에 명령이 없으면 이 설정을 읽는다.

| 값 | 값 |
| --- | --- |
| 문서 검사 명령 | `node --test test/repo/doc-links.test.ts test/repo/doc-files.test.ts scripts/ci/feature-covers.test.ts` |
| 기능 폴더 | `docs/features/<영역>/<기능>/`. 영역은 `scripts/docs/feature-areas.json` 의 `areas` 에서 고르고 새로 만들지 않는다 |

새 기능 폴더에는 `spec.md` 와 함께 `README.md` 를 만든다. 제목 다음 첫 줄은 `상태: 스펙만` 이고, 구현 전에는 지금 동작을 채우지 않는다.
README 에는 `scripts/ci/feature-covers.test.ts` 가 요구하는 covers 줄도 둔다. 빠지면 문서 검사 명령이 실패한다.
상태 줄을 바꾸면 `node scripts/docs/move-features.ts` 로 영역 목록을 다시 만든다. 규칙은 [ADR-20261201 / feature-areas](../docs/adr/ADR-20261201-feature-areas.md) 가 갖는다.

기능 README 는 핵심(무엇을 하는 기능인지, 처음 볼 코드와 문서)만 두고, 구현한 흐름은 같은 폴더의 `flow.md` 에 Mermaid 그림과 단계 절로 둔다. `covers:` 줄은 README 에 둔다.
꼴과 대조 날짜 규칙은 [`docs/flows/INDEX.md`](../docs/flows/INDEX.md) 가, 근거는 [ADR-20261206 / flow-docs](../docs/adr/ADR-20261206-flow-docs.md) 가 갖는다.
