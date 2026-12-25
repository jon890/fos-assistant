import { INTENTS, type ChoiceIntent } from "./contract.ts";
import { amount, object, quantity, revision, text, uuid } from "./fields.ts";
import { VARIANTS_MAX } from "./limits.ts";

/** 미리 읽기 본문이다. 모양이 틀리면 `null` 이다. 서버 라우트가 계약 칸만 옮긴다 */
export function safePreviewBody(value: unknown) {
  const body = object(value);
  if (!body) return null;
  const selection = safeSelection(body);
  return selection && { ...selection };
}

/** 마지막 선택 본문이다. 모양이 틀리면 `null` 이다 */
export function safeCommitBody(value: unknown) {
  const body = object(value);
  if (!body || !INTENTS.includes(body.intent as ChoiceIntent)) return null;
  const selection = safeSelection(body);
  return selection && { ...selection, intent: body.intent as ChoiceIntent };
}

/** 금액 인상 확인 본문이다. 모양이 틀리면 `null` 이다 */
export function safeConfirmBody(value: unknown) {
  const body = object(value);
  if (!body || !revision(body.revision) || typeof body.accept !== "boolean")
    return null;
  return { revision: body.revision as number, accept: body.accept };
}

function safeSelection(body: Record<string, unknown>) {
  if (
    !revision(body.revision) ||
    !text(body.candidateId, 200) ||
    !Array.isArray(body.optionIds) ||
    body.optionIds.length > VARIANTS_MAX ||
    !body.optionIds.every((id) => text(id, 200)) ||
    !quantity(body.quantity) ||
    !amount(body.pointsKrw) ||
    (body.cardId !== undefined && !uuid(body.cardId))
  )
    return null;
  return {
    revision: body.revision as number,
    candidateId: body.candidateId as string,
    optionIds: [...(body.optionIds as string[])],
    quantity: body.quantity as number,
    pointsKrw: body.pointsKrw as number,
    ...(body.cardId === undefined ? {} : { cardId: body.cardId as string }),
  };
}
