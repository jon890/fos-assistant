# 맞춤 제안 카드

상태: 구현됨

covers: `docs/features/proactive/custom-suggestion/spec.md`, `docs/features/proactive/custom-suggestion/design.md`

"추천" 탭의 비서의 제안이 사용자의 기억과 지난 대화, 지금 하는 일을 함께 보고 그날 맡길 만한 일을 고르게 하는 기능이다. 참고할 개인 내용이 적은 날에는 날짜와 공개 정보로 고른다.
흐름 그림은 [흐름](flow.md), 요구와 결정은 [스펙](spec.md), 구조와 PR 나눔은 [설계](design.md) 가 갖는다.

비서가 고르는 쪽(지난 부탁과 이미 맡긴 일의 입력, 고르는 지시, 근거 종류)과 본 기록, 상세 창의 "이런 건 빼 줘" 를 만들었다. "이런 건 빼 줘" 라는 말은 비서가 말한 날, 범위, 기간과 함께 기억에 남기고, 다시 보여 달라고 하면 같은 기억을 고친다.

비서의 제안이 열리고 보이는 틀은 [맡길 일 목록](../../agent/task-catalog/README.md) 이 갖는다. 이 기능은 그 제안을 고르는 재료와 판단을 갖는다.

## 처음 볼 곳

- 입력 재료: `backend/core/src/main/java/com/bifos/assistant/taskcatalog/application/SuggestionCards.java`, 같은 폴더의 `EntrustedWorks.java`(이미 맡긴 일과 최근 끝난 일), `DelegatedWorkNames.java`(제목 없이 맡긴 일의 이름)와 `RepeatAskFacts.java`(지난 부탁)
- 입력 글: `backend/core/src/main/java/com/bifos/assistant/proactive/check/suggest/application/TaskSuggestInput.java`, 결과 받기와 저장: 같은 폴더의 `TaskSuggestReceiver.java` 와 `TaskSuggestResults.java`
- 숨김, 빼 달라고 함, 시작, 본 기록: `backend/core/src/main/java/com/bifos/assistant/taskcatalog/application/CatalogBasisLedger.java`
- 상세 창의 단추와 본 기록을 보내는 화면: `web/src/components/use-cases/catalog-actions.ts`, 같은 폴더의 `use-shown-suggestions.ts`
- 고르는 지시의 글: [`task-suggestions` 지시문](../../../../backend/core/src/main/resources/db/instructions/README.md). 조립은 입력 글과 같은 폴더의 `TaskSuggestInstructions.java`
- 품질 묶음: `backend/quality/src/main/resources/quality/bundles/task-catalog.json` 의 "맞춤 제안 고르기" 문항
