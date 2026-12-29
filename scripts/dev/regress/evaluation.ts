// 평가 API 로 묶음 하나를 돌리고 끝날 때까지 기다린다.
import { adminToken, call } from "../../../infra/local/shared/api.ts";
import { readQualityBundles } from "../../../infra/local/shared/quality-bundles.ts";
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
  if (pin.model) checkPinnedItems(view, bundleId, pin.model);
  return view;
}

// 규칙을 통과하면 반드시 뜻을 묻는 문항은 시나리오 원본에서 찾는다.
// 답변 품질처럼 대화 내용에 따라 달라지는 채점 횟수는 실행 번호를 가진 서버가 확인한다.
function checkPinnedItems(view: EvalView, bundleId: string, pin: PinnedModel) {
  const text = readQualityBundles().files.get(`${bundleId}.json`);
  if (!text) throw new RegressError("모델 사용 기록을 확인할 묶음이 없다");
  const bundle = JSON.parse(text) as {
    pass?: { type?: string };
    questions: { id: string; expect?: { meaning?: string } }[];
  };
  const questions = new Map(bundle.questions.map((q) => [q.id, q]));
  for (const item of view.items) {
    if (item.status !== "PASSED") continue;
    const question = questions.get(item.question);
    const needsJudge =
      bundle.pass?.type !== "answer-quality" &&
      question?.expect?.meaning !== undefined;
    if (
      item.bundle === bundleId &&
      question &&
      matchesPin(item, pin, needsJudge)
    )
      continue;
    view.status = "FAILED";
    item.status = "FAILED";
    item.reasonCode = "MODEL_MISMATCH";
  }
}

function matchesPin(
  item: EvalView["items"][number],
  pin: PinnedModel,
  needsJudge: boolean,
): boolean {
  const matches = (line: { provider: string | null; model: string | null }) =>
    line?.provider === pin.provider && line.model === pin.model;
  const { usage, usageByModel } = item;
  if (
    !Array.isArray(usage?.served) ||
    !usage.served.length ||
    !usage.served.every(matches) ||
    !Array.isArray(usageByModel)
  )
    return false;
  let executions = 0;
  let answered = false;
  let judged = false;
  for (const line of usageByModel) {
    if (
      !line?.provider?.trim() ||
      !line.model?.trim() ||
      !Number.isSafeInteger(line.executions) ||
      line.executions <= 0 ||
      typeof line.judge !== "boolean"
    )
      return false;
    if (line.judge) {
      if (!matches(line)) return false;
      judged = true;
    } else {
      // 합계에는 고정 대상 밖인 화면 판단도 있다. 답변 모델 전부는 위에서 served 로 대조한다.
      executions += line.executions;
      answered ||= matches(line);
    }
  }
  return answered && executions === usage.executions && (!needsJudge || judged);
}
