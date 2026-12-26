import { excludeSuggestion, startSuggestion } from "@/lib/task-catalog-api";
import { excludeText } from "@/lib/task-catalog";
import { startText } from "@/lib/use-cases";
import type { CatalogActions } from "./catalog-detail";
import type { TaskCatalog } from "./use-task-catalog";

/**
 * 비서의 제안 상세 창의 동작이다(task-catalog spec REQ13, REQ14, REQ15).
 *
 * <ul>
 *   <li>「시작하기」: 시작 기록을 먼저 적고 돌려받은 목표 글과 단계, 근거를 템플릿과 같은 `startText` 로 보낸다(설계 「실패와 일관성」 의 시작 기록)
 *   <li>「숨기기」: 카드를 빼고 창을 닫는다. 화면 아래 안내가 「되돌리기」 를 보인다
 *   <li>「이런 건 빼 줘」: 그 카드를 그날 목록에서 빼고 카드 제목이 든 말을 기본 대화에 보낸다. 빼지 못했으면 보내지 않고 창에 알린다(custom-suggestion spec REQ6)
 * </ul>
 */
export function catalogActions({
  catalog,
  sendInChat,
  closeDetail,
}: {
  catalog: TaskCatalog;
  sendInChat(text: string): void;
  closeDetail(): void;
}): CatalogActions {
  return {
    async start(card) {
      const started = await startSuggestion(card.id);
      if (started === null) return "failed";
      // 그날 카드에 없는 제안은 목록에서 빼고 창에 알린다.
      catalog.drop(card.id);
      if (started === "gone") return "gone";
      sendInChat(startText(started.goal, started.steps, started.evidence));
      return "started";
    },
    async exclude(card) {
      if (!(await excludeSuggestion(card.id))) return false;
      catalog.drop(card.id);
      sendInChat(excludeText(card));
      return true;
    },
    hide(card) {
      catalog.hide(card);
      closeDetail();
    },
  };
}
