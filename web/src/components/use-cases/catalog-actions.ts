import { resumeNoticeOf } from "@/components/chat/briefing-resume";
import { CATALOG_RESUME_KEY } from "@/lib/task-catalog";
import { resumeCatalogStop, startSuggestion } from "@/lib/task-catalog-api";
import { startText } from "@/lib/use-cases";
import type { CatalogActions } from "./catalog-detail";
import type { TaskCatalog } from "./use-task-catalog";

/**
 * 맞춤 카드 상세 창의 동작이다(task-catalog spec REQ8, REQ13, REQ14, REQ15).
 *
 * <ul>
 *   <li>「이어 하기」: 다시 시켰으면(`RESUMED`) 서버가 기본 대화의 대기 줄에 넣었으므로 대화로 간다. 살아 있는 카드면(`LIVE`) 결과를 탭 사이 저장소에
 *       두고 대화로 가고, 대화 화면이 브리핑의 [이어 하기] 와 같은 함수로 그 카드로 간다. 이미 풀린 일이면 창에 브리핑과 같은 문구를 보인다
 *   <li>「시작하기」: 시작 기록을 먼저 적고 돌려받은 목표 글과 단계를 템플릿과 같은 `startText` 로 보낸다(설계 「실패와 일관성」 의 시작 기록)
 *   <li>「숨기기」: 카드를 빼고 창을 닫는다. 화면 아래 안내가 「되돌리기」 를 보인다
 * </ul>
 */
export function catalogActions({
  catalog,
  sendInChat,
  goToChat,
  closeDetail,
}: {
  catalog: TaskCatalog;
  sendInChat(text: string): void;
  goToChat(): void;
  closeDetail(): void;
}): CatalogActions {
  return {
    async resume(card) {
      const result = await resumeCatalogStop(card.id);
      if (result.ok && result.data.outcome === "RESUMED") {
        goToChat();
        return null;
      }
      if (result.ok && result.data.outcome === "LIVE") {
        try {
          sessionStorage.setItem(
            CATALOG_RESUME_KEY,
            JSON.stringify(result.data),
          );
        } catch {
          // 저장소를 막은 브라우저는 대화 맨 아래에 머문다.
        }
        goToChat();
        return null;
      }
      // 이미 풀린 일은 다시 읽으면 목록에서 빠진다. 창은 문구를 보인 채 둔다.
      if (result.ok) catalog.reloadResume();
      return { notice: resumeNoticeOf(result) ?? "", settled: result.ok };
    },
    async start(card) {
      const started = await startSuggestion(card.id);
      if (started === null) return "failed";
      // 그날 카드에 없는 제안은 목록에서 빼고 창에 알린다.
      catalog.drop(card.id);
      if (started === "gone") return "gone";
      sendInChat(startText(started.goal, started.steps));
      return "started";
    },
    hide(target) {
      catalog.hide(target);
      closeDetail();
    },
  };
}
