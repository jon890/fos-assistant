# 맡길 일 목록

상태: 일부 구현

covers: `docs/features/agent/task-catalog/spec.md`, `docs/features/agent/task-catalog/design.md`

"사용 사례" 탭을 넓힌 "맡길 일" 탭에서, 비서가 하다 만 일과 기억, 연결한 서비스로 만든 나에게 맞춘 카드와 분류별 템플릿 카드를 둘러보고, 상세 창의 "이렇게 할게요" 단계를 본 뒤 한 번 눌러 비서에게 맡기는 기능이다. 요구와 결정은 [스펙](spec.md), 구조와 데이터, PR 나눔은 [설계](design.md) 가 갖는다. 지금은 템플릿 화면(곳 이름 "맡길 일", 상세 창, 목표 글과 번호 단계를 보내는 "시작하기")과 맞춤 카드 화면이 모두 있다.

비서의 제안을 근거, 까닭, 할 일 세 마디와 실제로 읽은 근거로 고치는 일은 사용자가 2026-12-15 에 확인했고 아직 만들지 않았다. 결정과 흐름은 [스펙](spec.md) 의 "근거를 보이는 제안" 절과 DECISION29 부터 DECISION37 이 갖는다.

"맡길 일" 탭을 없애고 비서의 제안과 템플릿은 할 일 화면의 "추천" 탭으로, 하다 만 일은 보드 대기 카드의 "이어 하기" 로, 연결이 필요한 템플릿은 연결 화면의 서비스 카드 예시로 옮기는 일은 2026-12-17 에 결정을 닫았다. 보드 대기 항목의 이어 하기 열쇠(서버)와 연결 화면의 서비스 카드 예시는 만들었고, 할 일 화면의 두 탭과 맡길 일 탭 지우기는 아직 만들지 않았다. 결정은 [스펙](spec.md) 의 "맡길 일 탭 없애기" 절과 DECISION38 부터 DECISION60, 바꿀 흐름은 [흐름 문서](flow.md) 의 "바꿀 흐름" 이 갖는다.

탭의 세 절, 비서의 제안이 만들어지는 길, 상세 창의 이어 하기와 시작하기, 숨기기는 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 이어서 하기와 숨기기 API: `backend/core/src/main/java/com/bifos/assistant/taskcatalog/presentation/TaskCatalogController.java`, 카드는 `backend/core/src/main/java/com/bifos/assistant/taskcatalog/application/ResumeCards.java`
- 비서의 제안: `backend/core/src/main/java/com/bifos/assistant/taskcatalog/application/SuggestionCards.java`, 04:00 작업은 같은 폴더의 `SuggestionMorningRunner.java`
- 탭 화면: `web/src/components/use-cases/catalog-sections.tsx`, `web/src/components/use-cases/catalog-detail.tsx`, 상태는 `web/src/components/use-cases/use-task-catalog.ts`

템플릿 화면의 지금 동작은 [기본 대화 하나와 아래 탭 바](../../chat/single-chat-ui/README.md) 의 "맡길 일 탭" 이, 하다 만 일의 원본은 [작업 트리](../work-tree/README.md) 와 [어제 멈춘 일 짚기](../../proactive/resume-yesterday/README.md) 가, 시작 뒤의 계획 카드는 [계획 미리보기](../plan-preview/README.md) 가 갖는다.

## 배포 뒤 확인

04:00 비서 제안 실행은 품질 묶음으로 돌릴 수 없어(설계의 "검증 전략") 운영 실행 기록으로 확인했다. 남은 운영 확인은 없다.

- 2026-12-10 04:00 비서 제안 실행이 62초, 도구 호출 19회로 성공했다. 2026-12-09 에는 242초에 실행 시간 제한(4분)으로 멈췄고, 그 문제가 다시 생기지 않았다.
- 연결한 서비스가 하나도 없는 사용자의 비서 제안이 판정 hook 이 없다는 까닭으로 막히지 않고 열려 10초에 성공했다. Hermes 가 연결 없는 profile 의 `policy_hook` 을 거짓으로 답하던 문제를 2026-12-09 에 고친 뒤의 결과다.
