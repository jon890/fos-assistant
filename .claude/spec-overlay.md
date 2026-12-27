# spec 저장소 설정

spec 과 technical-design 단계에서 저장소 문서 규칙을 확인한다.

| 값 | 값 |
| --- | --- |
| 문서 검사 명령 | `node --test test/repo/doc-links.test.ts test/repo/doc-files.test.ts scripts/ci/run/feature-covers.test.ts` |
| 기능 폴더 | `docs/features/<영역>/<기능>/`. 영역은 `scripts/docs/feature-areas.json` 의 `areas` 에서 고르고 새로 만들지 않는다 |

새 기능 폴더에는 `spec.md` 와 함께 `README.md` 를 만든다. 제목 다음 첫 줄은 `상태: 스펙만` 이고, 구현 전에는 지금 동작을 채우지 않는다.
README 에는 `scripts/ci/run/feature-covers.test.ts` 가 요구하는 covers 줄도 둔다. 빠지면 문서 검사 명령이 실패한다.

기능 README 의 양식과 기능 폴더의 파일마다 갖는 것은 [기능 문서](../docs/features/README.md#기능-readme-의-양식) 가 갖는다.
기존 기능을 바꾸면 그 기능의 `spec.md` 를 이번 변경의 내용으로 새로 쓴다. 앞 스펙에서 계속 지킬 규칙은 README 의 「정한 규칙」 절로 옮기고, 그 절은 지우지 않는다.
