/**
 * 일 카드의 단계 보기 값이다. 맡은 에이전트가 `steps` 를 참으로 남긴 보고의 칸을 차례로 하는 단계로 그린다. 모양과 줄 상태별 표시는
 * docs/features/agent/multi-task-card/design.md 의 「플러그인 카드 기다림과 단계 보기(2026-12-07)」, 플러그인 카드를 놓는 단계 종류는
 * docs/features/connectors/purchase-flow/design.md 의 「구매 단계 계약」 이 갖는다.
 * Node 테스트가 읽는 런타임 모듈이라 상대 import 를 쓴다(rule-59).
 */
import type { SubtaskLineState } from "./work-card.ts";
import type { ReportField, StageKind, WorkReport } from "./work-report.ts";
import type { ProductOffer } from "./product-offer.ts";

/** 단계 하나의 자리다. 반영한 단계, 지금 단계(반영하지 않은 첫 칸), 나머지 단계다 */
export type StepPlace = "done" | "current" | "later";

/** 지금 단계의 칸 번호다. 모든 칸이 반영됐으면 -1 이다 */
export function currentStep(fields: readonly ReportField[]): number {
  return fields.findIndex((field) => field.state !== "applied");
}

/** 칸 번호마다 단계의 자리다 */
export function stepPlaces(fields: readonly ReportField[]): StepPlace[] {
  const current = currentStep(fields);
  return fields.map((_, index) =>
    current === -1 || index < current
      ? "done"
      : index === current
        ? "current"
        : "later",
  );
}

/**
 * 줄이 끝남이고 모든 단계가 반영됐으면 단계 보기를 한 줄로 접는다. 반영하지 않은 칸이 남은 끝난 줄은 접지 않는다(multi-task-card spec
 * DECISION46)
 */
export function stepsFolded(
  state: SubtaskLineState,
  report: Pick<WorkReport, "steps" | "fields">,
): boolean {
  return (
    report.steps &&
    state === "SUCCEEDED" &&
    report.fields.every((field) => field.state === "applied")
  );
}

const PICK_STAGES: readonly StageKind[] = ["pick", "options", "seller"];
const APPROVE_STAGES: readonly StageKind[] = ["approve"];

/** 단계 안에 놓을 플러그인 카드의 종류다. 고르기 카드는 고르기 단계, 구매 승인 카드는 승인 단계에 놓는다 */
export type StepCardKind = "pick" | "approve";

/**
 * 플러그인 카드를 놓을 칸 번호다. 그 종류의 단계 가운데 아직 끝나지 않은 첫 칸이고, 보고에 그 종류의 단계가 없으면 지금 단계다
 * (purchase-flow design 「구매 단계 계약」). 그 종류의 단계가 모두 반영됐으면 끝난 카드라 그리지 않아 null 이다. 다만 사람이 아직 할
 * 일이 남은 카드(`live`)는 지금 단계에 놓고, 지금 단계도 없으면 단계 목록 아래(`fields.length`)에 놓는다.
 */
export function stepCardPlace(
  fields: readonly ReportField[],
  kind: StepCardKind,
  live: boolean,
): number | null {
  const stages = kind === "approve" ? APPROVE_STAGES : PICK_STAGES;
  const matched = fields.findIndex(
    (field) =>
      field.stage !== null &&
      stages.includes(field.stage) &&
      field.state !== "applied",
  );
  if (matched !== -1) return matched;
  const anyStage = fields.some(
    (field) => field.stage !== null && stages.includes(field.stage),
  );
  if (anyStage && !live) return null;
  const current = currentStep(fields);
  return current !== -1 ? current : live ? fields.length : null;
}

/** 고르기 단계인 칸인가. 그 칸에 누가 골랐는지 알약을 단다 */
export function pickStage(field: Pick<ReportField, "stage">): boolean {
  return field.stage !== null && PICK_STAGES.includes(field.stage);
}

/**
 * 줄 안에 그릴 고르기 카드를 만든 차례로 낸다. 가장 새 카드는 접히거나 취소되지 않았으면 그리고, 앞 카드는 구매 승인을 기다리거나 승인한 뒤 다른 결제가 끝나기를 기다리는 것만 그린다. 서버는 새
 * 카드가 생기면 열린 앞 카드만 접으므로 승인을 기다리는 앞 카드가 남을 수 있고, 그 카드도 화면에서 사라지지 않게 한다. 수명이 지난 앞 카드는 새 카드가
 * 대신한 것이라 그리지 않는다(purchase-flow design 「PR6 카드 한 장(서버)」, 「PR7 카드 한 장(웹)」). 단계 보기와 기다림 카드 자리가 같은 기준을 쓴다
 */
export function lineOffers<
  T extends Pick<ProductOffer, "offerId" | "status" | "purchaseApproval">,
>(offers: readonly T[]): T[] {
  const latest = offers.at(-1);
  return offers.filter((offer) =>
    offer === latest
      ? offer.status !== "FOLDED" && offer.status !== "CANCELLED"
      : offer.purchaseApproval?.status === "READY" ||
        offer.purchaseApproval?.status === "WAITING",
  );
}
