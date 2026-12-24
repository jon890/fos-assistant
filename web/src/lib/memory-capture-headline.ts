import type { MemoryCapture } from "./memory-capture-api.ts";

/** 개인 지식 문서의 기록인가. 카드가 고치기와 고쳐서 받아들이기를 숨긴다. */
export const documentCapture = (capture: MemoryCapture) =>
  capture.document === true;

/** 대화에서 기억을 지운 기록인가. 본문 없이 「지웠어요」 줄로 그린다. */
export const forgetCapture = (capture: MemoryCapture) =>
  capture.kind === "FORGOTTEN" || capture.kind === "FORGOTTEN_PART";

/**
 * 기록 줄의 머리 글이다. 제안이면 받아들이면 어떻게 되는지, 저장된 기록이면 무엇을 했는지 쓴다(ADR-20261203 / personal-knowledge).
 * 지식 문서의 고치기와 보관 제안은 대신할 문서가 있을 때만 그 뜻을 쓴다.
 */
export function captureHeadline(capture: MemoryCapture): string {
  if (forgetCapture(capture)) {
    return capture.kind === "FORGOTTEN_PART"
      ? "기억 일부를 지웠어요"
      : "지웠어요";
  }
  if (capture.taskKnowledge) {
    if (capture.kind === "ARCHIVED")
      return `${capture.title} 요령을 보관했어요`;
    return `${capture.title} 요령을 ${capture.kind === "UPDATED" ? "고쳤어요" : "남겼어요"}`;
  }
  const replacing = (capture.replacedTitles ?? []).length > 0;
  if (capture.status === "PROPOSED") {
    if (!documentCapture(capture)) return "받아들이면 기억해요";
    if (capture.archive) return "받아들이면 보관해요";
    return replacing
      ? "받아들이면 이 문서를 대신해요"
      : "받아들이면 지식에 남겨요";
  }
  if (capture.kind === "ARCHIVED") return "지식을 보관했어요";
  if (documentCapture(capture)) {
    return capture.kind === "UPDATED" ? "지식을 고쳤어요" : "지식에 남겼어요";
  }
  return capture.kind === "UPDATED" ? "기억을 고쳤어요" : "기억했어요";
}
