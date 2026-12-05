/**
 * 승인한 주문서 채우기(`fill_checkout`). 순서와 결과는 purchase-flow 설계 「PR1 주문서 채우기를 둘로 나눈다」 가 갖는다.
 *
 * 원문·ticket 대조 → 상품 탭 → 가격 확인 → claim → 상품 탭을 비서에게 넘김(`start`) → 비서가 화면 도구로 주문서까지 감 → 주문서 확인(`sheet`).
 * 「구매하기」 부터 주문서까지 가는 누르기는 사이트마다 다른 화면 조작이라 플러그인 코드에 두지 않는다. 비서가 화면을 읽고 작업 지식 playbook 의 요령대로 한다
 * (docs/code-architecture.md 「모델 판단을 구조로 정하는 범위」). 코드는 승인 대조, 가격 재확인, claim, 주문서 금액 확인이라는 안전 경계만 갖는다.
 * **결제 단추를 누르는 코드 경로가 없다.**
 * 단계를 적지 않은 옛 요청과 단계 `product` 의 이어 가기도 `start` 로 돈다. 단계 없이 한 번에 주문서까지 누르던 옛 채우기는 지웠다.
 */
import { createHash } from "node:crypto";
import { readResume, verifyApproval, type Authority } from "./approval.ts";
import { CHECKOUT_TOOL, OPTIONS_MAX, QUANTITY_MAX } from "./checkout.ts";
import { ToolError } from "./errors.ts";
import { FillTrace } from "./fill-trace.ts";
import { isOrderSheet } from "./fill-sheet.ts";
import { sheetSplit, startSplit } from "./fill-split.ts";
import type { Env } from "./session.ts";
import { workInTab, type TabOptions } from "./tab.ts";
import { classifyUrl } from "./urls.ts";

export { isOrderSheet };
export { runTime, type FillStage } from "./fill-trace.ts";

export type FillInput = {
  checkout: 1;
  url: string;
  optionLabels: string[];
  quantity: number;
  expectedTotalKrw: number;
};

export type FillDeps = {
  work: typeof workInTab;
  tab?: TabOptions;
  /** 주문서와 금액을 다시 묻는 간격. */
  stepMs?: number;
  /** 주문서 금액이 읽히기를 기다리는 시간. */
  waitMs?: number;
};
const DEFAULT_DEPS: FillDeps = { work: workInTab };

/** 실행 원문의 모양. 서버 스키마를 지난 값을 다시 본다. */
function checkFill(input: FillInput) {
  const target = classifyUrl(input.url);
  if (
    input.checkout !== 1 ||
    target?.kind !== "store" ||
    target.url !== input.url ||
    !Array.isArray(input.optionLabels) ||
    input.optionLabels.length > OPTIONS_MAX ||
    !Number.isSafeInteger(input.quantity) ||
    input.quantity < 1 ||
    input.quantity > QUANTITY_MAX ||
    !Number.isSafeInteger(input.expectedTotalKrw) ||
    input.expectedTotalKrw < 0
  )
    throw new ToolError("NAVER_SHOPPING_INVALID_INPUT");
}

export async function fillCheckout(
  env: Env,
  authority: Authority,
  input: FillInput,
  deps: FillDeps = DEFAULT_DEPS,
) {
  const trace = new FillTrace();
  let claimed = false;
  try {
    trace.enter("approval");
    const verified = verifyApproval(authority, CHECKOUT_TOOL, input);
    trace.run = verified.run;
    const resume = readResume(authority);
    checkFill(input);
    trace.input = {
      options: String(input.optionLabels.length),
      quantity: String(input.quantity),
      product: createHash("sha256")
        .update(input.url, "utf8")
        .digest("hex")
        .slice(0, 16),
    };
    const claim = async () => {
      claimed = true;
      await verified();
    };
    // `sheet` 는 claim 을 다시 쓰지 않는다. 단계가 없거나 `start`, `product` 면 가격을 다시 보고 claim 한 뒤 상품 탭을 비서에게 넘긴다.
    if (resume?.step === "sheet")
      return await sheetSplit(env, input, resume.tab!, deps, trace);
    return await startSplit(
      env,
      input,
      resume?.tab ?? null,
      claim,
      deps,
      trace,
    );
  } catch (error) {
    trace.end("failed", error);
    // claim 전에 사람이 해야 하는 화면에서 멈췄다. 남긴 탭에서 상품 화면부터 다시 가면 되므로 이어 갈 단계를 함께 낸다.
    // Control Plane 은 승인을 끝내지 않고 사람을 기다리고, 사람이 풀면 같은 승인으로 이 도구를 그 탭에서 한 번 더 부른다.
    if (error instanceof ToolError && error.handoff?.tab && !claimed)
      throw new ToolError(error.code, error.handoff, { step: "start" });
    throw error;
  }
}
