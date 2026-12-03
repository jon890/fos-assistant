/**
 * 주문서 채우기의 진단 줄 추적(design.md 「채우기 진단」). 단계마다 들어갈 때와 끝날 때 줄을 남긴다.
 * 주소, 화면 글, 옵션 글, ticket 은 남기지 않는다.
 */
import { CHECKOUT_TOOL } from "./checkout.ts";
import { diagnosticCode, logDiagnostic, StepFailed } from "./errors.ts";

/** 채우기의 단계. 진단 줄의 `stage` 다. 순서는 design.md 「채우기 진단」 이 갖는다. */
export type FillStage =
  | "approval"
  | "tab"
  | "login"
  | "price"
  | "buy_ready"
  | "claim"
  | "pre_buy"
  | "buy"
  | "layer"
  | "buy_now"
  | "sheet";

/** 실행 시각 낱말. UTC 의 `yyyymmdd.hhmmss` 다. 진단 줄의 관문을 지나도록 숫자와 `.` 만 쓴다. */
export function runTime(at: Date) {
  const iso = at.toISOString();
  return `${iso.slice(0, 10).replaceAll("-", "")}.${iso.slice(11, 19).replaceAll(":", "")}`;
}

/**
 * 지금 단계와 끝 줄을 남겼는지. 단계에 들어갈 때 `<단계>` 줄을, 끝날 때 `<단계>.failed`·`<단계>.unknown`·`done` 줄 하나를 남긴다.
 * 안쪽에서 `NAVER_SHOPPING_CHECKOUT_FAILED` 로 바꾸기 전의 오류 이름을 남기려고 끝 줄은 바꾸는 자리에서 먼저 쓴다.
 * 모든 줄에 실행을 시작한 시각(`at`)을, 승인 대조 뒤에는 실행 연결 키(`run`, Control Plane 실행 줄의 `ticket_id`)를 넣는다.
 * 끝 줄에는 입력의 모양(`options`, `quantity`, `product`)도 넣는다. 운영은 실행 인자를 복호화하지 않으므로 이 줄로 어느 갈래였는지 본다.
 * 같은 profile 기록에 여러 실행의 줄이 섞여도 승인 줄과 바로 대조하려는 것이다.
 */
export class FillTrace {
  stage: FillStage = "approval";
  run: string | undefined;
  /** 끝 줄에만 넣는 입력의 모양. 옵션 글 수, 수량, 상품 주소 해시 앞 16자리다. 옵션 글과 주소는 넣지 않는다. */
  input: { options: string; quantity: string; product: string } | undefined;
  private readonly at = runTime(new Date());
  private ended = false;

  enter(stage: FillStage) {
    this.stage = stage;
    logDiagnostic(CHECKOUT_TOOL, stage, [], undefined, this.context());
  }

  private context(reason?: string) {
    return { at: this.at, run: this.run, reason };
  }

  /** `reason` 은 오류 없이 끝난 까닭의 고정 낱말이다. 오류가 있으면 오류 이름을 싣는다. */
  end(
    outcome: "failed" | "unknown" | "done",
    error?: unknown,
    reason?: string,
    reasons: string[] = [],
  ) {
    if (this.ended) return;
    this.ended = true;
    const stage = outcome === "done" ? "done" : `${this.stage}.${outcome}`;
    logDiagnostic(
      CHECKOUT_TOOL,
      stage,
      reasons,
      error === undefined ? reason : diagnosticCode(error),
      {
        ...this.context(error instanceof StepFailed ? error.reason : undefined),
        ...this.input,
      },
    );
  }
}
