import type { ReplyTarget } from "@/lib/reply";
import type { TaskCard } from "@/lib/task-card";
import { PLAN_EDIT_PREFIX, type PlanChoice } from "@/lib/work-plan";
import type { Turn } from "./message-types";

/**
 * 「고칠게요」 가 정할 답장 대상과 입력창 글이다(plan-preview spec REQ8, DECISION18). 답장 대상은 그 계획이 붙은 답이고 인용 상자의 글은
 * 계획 카드의 일 이름이다. 한 답에 계획이 둘일 수 있어 누른 계획의 일 번호를 함께 보낸다. 고르던 조건은 보낼 때 카드에서 읽는다. 그 답이 아직 저장되지 않았으면 null 이다.
 *
 * <p>`focus` 는 입력창에 커서를 두고 글 끝으로 옮긴다. 입력창이 그 글로 다시 그려진 뒤 옮기도록 다음 그리기에서 한다.
 */
export function planEditTarget(
  turns: readonly Turn[],
  card: Pick<TaskCard, "answerExecutionId" | "workId" | "workTitle" | "title">,
  choices: () => PlanChoice[],
): { reply: ReplyTarget; draft: string; focus: () => void } | null {
  const answer = turns.find(
    (turn) =>
      turn.role === "ASSISTANT" &&
      typeof turn.id === "number" &&
      card.answerExecutionId !== null &&
      turn.executionId === card.answerExecutionId,
  );
  const { workId } = card;
  if (!answer || typeof answer.id !== "number" || workId === null) return null;
  return {
    reply: {
      messageId: answer.id,
      role: "ASSISTANT",
      excerpt: card.workTitle ?? card.title ?? "이렇게 할게요",
      available: true,
      images: [],
      attachmentId: null,
      imagePath: null,
      planEdit: () => ({ planWorkId: workId, planChoices: choices() }),
    },
    draft: PLAN_EDIT_PREFIX,
    focus: () =>
      requestAnimationFrame(() => {
        const box = document.querySelector<HTMLTextAreaElement>(
          'textarea[aria-label="메시지"]',
        );
        if (!box) return;
        box.focus();
        box.setSelectionRange(box.value.length, box.value.length);
      }),
  };
}
