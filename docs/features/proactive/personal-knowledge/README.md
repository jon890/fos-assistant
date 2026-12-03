# 사용자 개인 지식 그래프

상태: 일부 구현

비서가 사용자의 목표, 마감, 작업 선호, 작업 사실을 문서와 링크로 쌓아 모든 에이전트가 읽고, proactive check 가 그 문서들을 보고 무엇을 말할지 정하는 기능이다. 합의한 요구는 [스펙](spec.md)이, 구조와 PR 나눔은 [설계](design.md)가 갖는다.

covers: `docs/features/proactive/personal-knowledge/spec.md`, `docs/features/proactive/personal-knowledge/design.md`

## 지금 동작

스펙의 PR1 을 세 PR 로 나눴다(코디네이터 결정 2026-12-03). 그 가운데 첫째인 서버 쪽만 구현했다.

| 나눈 PR | 내용 | 상태 |
| --- | --- | --- |
| 가 | `knowledge` collection, 모든 에이전트가 받기, 모델의 지식 문서 쓰기와 보관, 고치기 제안의 key 옮기기, 답 아래 카드 문구 | 구현됨 |
| 나 | `/memory` 의 `[[key]]` 링크, 보관과 되살리기 화면, 지식 제안 검토, `?memory=` 로 문서 열기, 관리자 화면의 끌 수 없는 줄, 먼저 살펴보기 트리에서 지식 도구 받기 | 구현됨 |
| 다 | 처음 채우기(`KNOWLEDGE_SEED`) | 아직 |

- 그룹의 collection 목록 끝에 `knowledge`("개인 지식")가 늘 붙고, 찾은 에이전트는 관리자 설정과 상관없이 받는다. 관리자 저장은 이 collection 을 붙이거나 떼지 않는다. 관리자 화면에는 항상 받는 영역으로 보인다.
- 지식 문서는 `knowledge` collection 의 `USER` 범위 `DOCUMENT` 다. 그룹 범위 항목과 일반 기억 항목은 이 collection 에 만들지 않는다(`VALIDATION_FAILED`).
- 모델은 `knowledge_write` 와 `knowledge_archive` 로 지식 문서를 쓴다. 판정과 결과 글은 [기억](../../memory/memory/README.md) 의 "에이전트가 기억을 남기는 길" 이 갖는다.
- 여러 턴에 걸친 작업은 사용자가 끝났다고 말했거나 요청한 일을 모두 마쳤을 때 요약하고, 다음에 비슷한 일을 할 때 도울 수 있는 일 하나를 권한다. 앞으로도 쓸 작업 방식이나 선호를 알게 되면 `knowledge_write` 로 남기고, 도구가 돌려준 저장 또는 제안 결과를 같은 답에 알린다. 작업 중간에는 마무리 인사를 붙이지 않는다.
- 고치기와 보관 제안을 받아들이면 새 문서가 옛 문서의 key 를 넘겨받아 대신한다. 규칙은 기억 README 의 "기억의 대체" 가 갖는다.
- 먼저 살펴보기 트리도 지식 도구를 받는다. 새 문서, 고치기, 보관을 제안으로만 남긴다.
- `/memory` 의 검토할 기억에서 지식 문서 제안을 받아들이거나 거절한다. 고치기와 보관 제안에는 대신할 문서의 제목이 보인다.
- 문서 탭에서 `[[key]]` 링크를 누르면 같은 사용자의 지식 문서가 열린다. `/memory?memory=<번호>` 주소로도 문서를 열 수 있다.
- 지식 문서는 문서 탭에서 보관하거나 되살린다. 보관한 문서는 따로 모아 보이고 링크로도 열 수 있다.
- 기능 묶음은 `backend/src/main/resources/quality/bundles/personal-knowledge.json` 이다.
