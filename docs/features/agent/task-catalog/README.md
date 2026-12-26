# 맡길 일 목록

상태: 구현됨

covers: `docs/features/agent/task-catalog/spec.md`, `docs/features/agent/task-catalog/design.md`

"사용 사례" 탭을 넓힌 "맡길 일" 탭에서, 비서가 하다 만 일과 기억, 연결한 서비스로 만든 나에게 맞춘 카드와 분류별 템플릿 카드를 둘러보고, 상세 창의 "이렇게 할게요" 단계를 본 뒤 한 번 눌러 비서에게 맡기는 기능이다. 요구와 결정은 [스펙](spec.md), 구조와 데이터, PR 나눔은 [설계](design.md) 가 갖는다. 지금은 "맡길 일" 탭이 없고, 비서의 제안과 지금 맡길 수 있는 템플릿은 할 일 화면의 "추천" 탭에, 하다 만 일은 할 일 보드 대기 카드의 "이어 하기" 에, 연결이 필요한 템플릿은 연결 화면의 서비스 카드 예시에 있다.

비서의 제안을 근거, 까닭, 할 일 세 마디와 실제로 읽은 근거로 고치는 일은 사용자가 2026-12-15 에 확인했다. 서버(PR5)와 화면(PR6)을 모두 만들었다. 상세 창은 제목 아래에 근거 한 줄을 보이고, 시작하면 머리 "비서의 제안", 근거 한 줄, 구분선, 목표 글, 번호 단계의 내 말풍선이 생긴다. 근거 없이 저장된 옛 제안은 근거 줄과 머리가 없다. 결정과 흐름은 [스펙](spec.md) 의 "근거를 보이는 제안" 절과 DECISION29 부터 DECISION37 이 갖는다.

"맡길 일" 탭을 없애고 비서의 제안과 템플릿은 할 일 화면의 "추천" 탭으로, 하다 만 일은 보드 대기 카드의 "이어 하기" 로, 연결이 필요한 템플릿은 연결 화면의 서비스 카드 예시로 옮기는 일은 2026-12-17 에 결정을 닫았다. 모두 만들었다. 결정은 [스펙](spec.md) 의 "맡길 일 탭 없애기" 절과 DECISION38 부터 DECISION60 이 갖는다.

- 할 일 화면은 "진행 상황" 과 "추천" 두 탭이다. 처음은 "진행 상황" 이고 고른 탭은 주소 질의 `tab=recommend` 로 남아, "추천" 에서 대화로 갔다가 뒤로 가면 "추천" 이 열린다. 메뉴의 "할 일" 은 질의 없는 `/todo` 다
- "추천" 탭 맨 위 범주 칩이 비서의 제안과 템플릿을 함께 줄인다. 위 묶음은 "비서의 제안"("전체" 에서는 3장과 "더 보기", 칩을 고르면 모두), 아래 묶음은 "지금 맡길 수 있어요" 다. 카드가 없는 묶음은 머리도 없다. 제안 준비 요청은 "추천" 탭이 처음 열릴 때 한 번 간다
- "진행 상황" 탭 이름 옆에 대기 열의 수(대기 작업과 열린 할 일)를 보이고, 0 이면 수가 없다
- 대기 카드 가운데 이어 하기 열쇠(`resumeKey`)가 있는 카드는 접힌 앞면에 "이어 하기" 를 보인다. 대화로 옮기지 않은 답(이미 이어 가는 중, 그만둔 일)은 카드 안에 문구를 보이고, 어느 답이든 보드를 다시 읽는다
- 옛 주소 `/use-cases` 는 찾을 수 없는 화면이다

비서의 제안이 만들어지는 길, 대기 카드의 이어 하기, 상세 창의 시작하기와 숨기기는 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 대기 카드의 이어 하기 API: `backend/core/src/main/java/com/bifos/assistant/taskcatalog/presentation/TaskCatalogController.java`, 판정은 `backend/core/src/main/java/com/bifos/assistant/taskcatalog/application/ResumeCards.java`
- 비서의 제안: `backend/core/src/main/java/com/bifos/assistant/taskcatalog/application/SuggestionCards.java`, 04:00 작업은 같은 폴더의 `SuggestionMorningRunner.java`
- "추천" 탭: `web/src/components/use-cases/use-case-list.tsx`, `web/src/components/use-cases/catalog-sections.tsx`, `web/src/components/use-cases/catalog-detail.tsx`, 상태는 `web/src/components/use-cases/use-task-catalog.ts`
- 시작 글을 만들고 다시 나누는 곳: `web/src/lib/use-cases.ts` 의 `startText` 와 `readSuggestionStart`, 말풍선은 `web/src/components/chat/user-message-text.tsx`
- 할 일 화면의 두 탭: `web/src/components/todo/todo-screen.tsx`, 대기 카드의 "이어 하기" 는 `web/src/components/todo/work-card.tsx`

템플릿 카드의 지금 동작은 [기본 대화 하나와 아래 탭 바](../../chat/single-chat-ui/README.md) 의 "템플릿 카드" 가, 하다 만 일의 원본은 [작업 트리](../work-tree/README.md) 와 [어제 멈춘 일 짚기](../../proactive/resume-yesterday/README.md) 가, 시작 뒤의 계획 카드는 [계획 미리보기](../plan-preview/README.md) 가 갖는다.

## 배포 뒤 확인

04:00 비서 제안 실행은 품질 묶음으로 돌릴 수 없어(설계의 "검증 전략") 운영 실행 기록으로 확인했다.

- 2026-12-10 04:00 비서 제안 실행이 62초, 도구 호출 19회로 성공했다. 2026-12-09 에는 242초에 실행 시간 제한(4분)으로 멈췄고, 그 문제가 다시 생기지 않았다.
- 연결한 서비스가 하나도 없는 사용자의 비서 제안이 판정 hook 이 없다는 까닭으로 막히지 않고 열려 10초에 성공했다. Hermes 가 연결 없는 profile 의 `policy_hook` 을 거짓으로 답하던 문제를 2026-12-09 에 고친 뒤의 결과다.

맡길 일 탭 없애기는 아래 확인이 남았다. 사람이 연결하거나 로그인해야 하거나 로컬에서 꺼진 기능이라 머지 전에 실제로 돌리지 못했고, 그동안은 브라우저 테스트와 backend 통합 테스트가 본다.

- Gmail 을 연결한 계정의 연결 화면에서 Gmail 카드의 머리 글이 "이 연결로 할 수 있는 일" 이고, 예시 상세 창의 "시작하기" 를 누르면 대화에 목표 글과 단계가 담긴 말풍선이 생긴다
- 연결했지만 준비 중인 서비스의 예시 상세 창은 단추 없이 "연결을 마치면 맡길 수 있어요" 를 보인다
- Gmail 을 끊은 뒤 같은 예시의 상세 창은 "시작하기" 대신 "연결하기" 를 보인다
- 로그인을 기다리며 멈춘 일을 대화에서 로그인해 이어 간 뒤, 그 전에 열어 둔 보드의 "이어 하기" 를 누르면 "이미 이어 가고 있어요" 나 이미 끝난 일이라는 문구가 보이고 글을 다시 보내지 않는다
- 비서의 제안이 켜진 운영에서 "추천" 탭을 열면 "비서의 제안" 묶음이 템플릿 위에 보이고, 범주 칩이 두 묶음을 함께 줄인다

근거를 보이는 화면도 로컬에서 비서의 제안이 꺼져 있어 아래 확인이 남았다.

- 운영에서 근거가 있는 제안의 상세 창을 열면 제목 아래에 근거 한 줄이 보이고, 시작하면 "비서의 제안" 말풍선이 생기며 비서가 어느 것인지 되묻지 않고 출처를 다시 읽는다
