# 사용자 개인 지식 그래프

상태: 일부 구현

비서가 사용자의 목표, 마감, 작업 선호, 작업 사실을 문서와 링크로 쌓아 모든 에이전트가 읽고, proactive check 가 그 문서들을 보고 무엇을 말할지 정하는 기능이다. 합의한 요구는 [스펙](spec.md)이, 구조와 PR 나눔은 [설계](design.md)가 갖는다.

covers: `docs/features/proactive/personal-knowledge/spec.md`, `docs/features/proactive/personal-knowledge/design.md`

## 지금 동작

스펙의 PR1 을 세 PR 로 나눴다(코디네이터 결정 2026-12-03). 서버 쪽(가)과 처음 채우기(다)를 구현했다.

| 나눈 PR | 내용 | 상태 |
| --- | --- | --- |
| 가 | `knowledge` collection, 모든 에이전트가 받기, 모델의 지식 문서 쓰기와 보관, 고치기 제안의 key 옮기기, 답 아래 카드 문구 | 구현됨 |
| 나 | `/memory` 의 `[[key]]` 링크, 보관과 되살리기 화면, 지식 제안 검토, `?memory=` 로 문서 열기, 관리자 화면의 끌 수 없는 줄, 먼저 살펴보기 트리에서 지식 도구 받기 | 아직 |
| 다 | 처음 채우기(`KNOWLEDGE_SEED`) | 구현됨 |

- 그룹의 collection 목록 끝에 `knowledge`("개인 지식")가 늘 붙고, 찾은 에이전트는 관리자 설정과 상관없이 받는다. 관리자 저장은 이 collection 을 붙이거나 떼지 않는다. 관리자 화면은 아직 이 줄을 꺼진 줄로 보이고 바꿔도 저장되지 않는다(나 PR 이 끌 수 없는 줄로 보인다).
- 지식 문서는 `knowledge` collection 의 `USER` 범위 `DOCUMENT` 다. 그룹 범위 항목과 일반 기억 항목은 이 collection 에 만들지 않는다(`VALIDATION_FAILED`).
- 모델은 `knowledge_write` 와 `knowledge_archive` 로 지식 문서를 쓴다. 판정과 결과 글은 [기억](../../memory/memory/README.md) 의 "에이전트가 기억을 남기는 길" 이 갖는다.
- 고치기와 보관 제안을 받아들이면 새 문서가 옛 문서의 key 를 넘겨받아 대신한다. 규칙은 기억 README 의 "기억의 대체" 가 갖는다.
- 먼저 살펴보기 트리는 지식 도구를 받지 않는다. 그 트리의 제안은 답 아래 카드로 보이지 않기 때문이다(나 PR 이 검토 목록과 함께 연다).
- 지식 문서 제안은 답 아래 카드에서만 받아들이거나 거절한다. `/memory` 의 검토할 기억과 지금 화면의 판정에는 아직 오르지 않는다(나 PR).
- 배포 때 있던 사용자(평가 전용 사용자 제외)마다 한 번, `KnowledgeSeedRunner` 가 기본 비서로 살펴보기 계기 `KNOWLEDGE_SEED` 를 연다. 1분마다 도는 줄을 정리하고, 도는 줄이 없으면 기다리는 사용자 하나를 연다. 그 사용자가 자리를 쥐고 있으면(대화 turn, 예약 실행 등) 다음 사용자를 본다. 배포 중이면 미룬다.
  - 점검 대화에서 읽기 경계로 돈다. 입력은 시각과 받아들인 열린 할 일 제목(`<external-data>`)이고, 지시는 목표, 마감, 작업 선호, 작업 사실의 초안을 `knowledge_write` 제안으로 5개까지 내라고 한다. 이 트리만 살펴보기 트리에서 `knowledge_write` 를 받고 기록 상한이 5 다. 셸, 파일, 브라우저 조작은 도구 판정(`EventToolGuard`)이 막는다.
  - 답, 보고, 무소식 줄, 실패와 멈춤 알림 줄을 남기지 않는다. 사용자 하루 발화 상한에 세지 않는다. 원래 기억은 바꾸지 않는다.
  - 살펴보기 줄이 닫히고 루트 실행도 끝나면 그 트리의 지식 제안을 센다. 성공했거나 제안이 하나라도 있으면 `DONE` 이고, 제안이 있으면 기본 대화에 "검토할 지식 제안 N개가 있어요" 알림 줄 하나를 남긴다. 줄 끝의 `/memory` 링크는 웹이 "검토할 기억 열기" 단추로 그린다. 웹 푸시는 없다.
  - 기본 비서가 없거나 꺼졌거나, 그 profile 에 판정 plugin 이 없으면 `SKIPPED` 다. 그 밖의 실패는 다시 시도하고 세 번째 실패에 `FAILED` 다. 상태 칸은 [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 의 `knowledge_seed` 가 갖는다.
  - 처음 채우기가 낸 제안은 답 아래 카드가 없어 `/memory` 의 검토 목록(나 PR)에서만 보인다. 그래서 나 PR 이 먼저 배포되어야 한다.
- 기능 묶음은 `backend/src/main/resources/quality/bundles/personal-knowledge.json` 이다. 처음 채우기는 사용자마다 한 번 도는 배포 작업이라 묶음 문항으로 확인할 수 없다. 배포 뒤 실제 사용자 하나의 제안 수와 알림 줄로 확인한다.
