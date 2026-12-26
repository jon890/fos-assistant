// 평가 API 로 묶음 하나를 돌리고 끝날 때까지 기다린다.
import { adminToken, call } from "../../../infra/local/shared/api.ts";
import type { EvalView, PinnedModel } from "../run-eval.ts";
import { RegressError } from "./error.ts";

/**
 * 평가를 다시 읽는 간격이다. 서버는 통과한 문항의 대화를 판정 뒤 바로 지운다. 간격이 길면 규칙만으로 판정하는 문항의 답을 읽기 전에 지워진다.
 */
const POLL_MS = 500;
/** 시나리오 한 번의 기다림 상한이다. 묶음의 문항 상한이 먼저 끊으므로 넉넉히 둔다. */
const RUN_WAIT_MS = 60 * 60_000;

export async function anyEvalRunning(): Promise<boolean> {
  const response = await call(adminToken(), "GET", "/admin/quality/evals");
  if (!response.ok)
    throw new RegressError(
      `도는 평가가 있는지 읽지 못했다: HTTP ${response.status}`,
    );
  const { items } = (await response.json()) as { items: EvalView[] };
  return items.some(({ status }) => status === "RUNNING");
}

/** 평가의 모델을 고정하는 값이다. 비어 있으면 평가 사용자에게 걸리는 모델로 돈다. */
export type ModelPin = { model?: PinnedModel; tier?: string };

export async function runEval(
  token: string,
  bundleId: string,
  pin: ModelPin,
  watch: (view: EvalView) => Promise<void> = async () => {},
): Promise<EvalView> {
  const started = await call(token, "POST", "/admin/quality/evals", {
    bundles: [bundleId],
    ...pin,
  });
  if (started.status !== 202) {
    const parsed = (await started.json().catch(() => ({}))) as {
      code?: string;
    };
    throw new RegressError(
      `평가를 시작하지 못했다: HTTP ${started.status} ${parsed.code ?? ""}`,
    );
  }
  let view = (await started.json()) as EvalView;
  const deadline = Date.now() + RUN_WAIT_MS;
  while (view.status === "RUNNING") {
    if (Date.now() > deadline)
      throw new RegressError(`평가 ${view.publicId} 가 끝나지 않았다`);
    await new Promise((done) => setTimeout(done, POLL_MS));
    view = (await (
      await call(token, "GET", `/admin/quality/evals/${view.publicId}`)
    ).json()) as EvalView;
    await watch(view);
  }
  return view;
}
