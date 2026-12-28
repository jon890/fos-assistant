import { startWorkPlan } from "@/lib/handoff-api";
import { serverNow } from "@/lib/server-clock";
import { taskCardKey, type TaskCard } from "@/lib/task-card";
import { planExpiresBeforeReset } from "@/lib/work-plan";
import type { PlanCardActions } from "./plan-card";

/** 하루 한도로 거절된 계획이 한도가 채워지기 전에 접힐 때의 글이다. 표의 글(0시부터 다시 시작)은 이 카드에 맞지 않는다 */
const PLAN_CLOSES_BEFORE_RESET =
  "오늘 공용 사용량을 다 썼어요. 이 계획은 0시 전에 닫히니 내일 0시 뒤에 다시 부탁해 주세요.";

/**
 * 계획 카드의 조건 보내기와 다시 시도다(plan-preview design 「시작하기」). 이기면 답의 카드로 바꾸고, 계획이 바뀌었거나 접혔으면 카드를 다시
 * 읽어 서버의 모양으로 맞춘다. 바쁨, 배포 중, 하루 한도는 계획이 그대로라 카드 안에 까닭만 보인다.
 */
export function planStartAction({
  conversationId,
  applyCard,
}: {
  conversationId: string | null;
  /** 그 열쇠의 카드를 답의 카드로 바꾼다. 카드가 비면 다시 읽기만 한다 */
  applyCard: (key: string, card: TaskCard | null) => void;
}): Required<Pick<PlanCardActions, "onStartPlan">> {
  return {
    onStartPlan: async (card, choices) => {
      if (conversationId === null || card.workId === null || !card.plan)
        return { ok: false, message: "대화를 찾지 못했어요." };
      const result = await startWorkPlan(conversationId, card.workId, {
        plannedAt: card.plan.plannedAt,
        choices,
      });
      if (result.ok) {
        applyCard(taskCardKey(card), result.data);
        return { ok: true };
      }
      if (result.code === "PLAN_CHANGED" || result.code === "PLAN_CLOSED")
        applyCard(taskCardKey(card), null);
      if (
        result.code === "SHARED_QUOTA_EXHAUSTED" &&
        planExpiresBeforeReset(card.plan, serverNow())
      )
        return { ok: false, message: PLAN_CLOSES_BEFORE_RESET };
      return { ok: false, message: result.message };
    },
  };
}
