import { describeAdminError } from "@fos/shared/components/error-message.ts";

/** 서버가 돌려준 실제 평가 번호와 상태만 실행의 근거로 삼는다. */
export type EvalReceipt = {
  publicId: string;
  status: "RUNNING" | "PASSED" | "FAILED";
};

/** 평가 시작 결과의 안내 한 줄이다. 불확실하면 같은 요청을 다시 보내지 않는다. */
export type QualityEvalMessage = {
  error: boolean;
  text: string;
  receipt?: EvalReceipt;
  uncertain?: true;
};

const PUBLIC_ID =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

export function evalReceipt(payload: unknown): EvalReceipt | undefined {
  if (typeof payload !== "object" || payload === null) return undefined;
  const { publicId, status } = payload as {
    publicId?: unknown;
    status?: unknown;
  };
  if (
    typeof publicId !== "string" ||
    !PUBLIC_ID.test(publicId) ||
    (status !== "RUNNING" && status !== "PASSED" && status !== "FAILED")
  )
    return undefined;
  return { publicId, status };
}

/** 시작을 열기 전에 명시적으로 거절하는 서버 코드와 상태다. 중계 오류만으로 미접수를 단정하지 않는다. */
const REJECTIONS: Readonly<Record<string, number>> = {
  QUALITY_EVAL_BUNDLE_UNKNOWN: 400,
  UNAUTHENTICATED: 401,
  ACCESS_REVOKED: 401,
  FORBIDDEN: 403,
  EVALUATION_USER_MISSING: 409,
  EVALUATION_USER_NOT_READY: 409,
  QUALITY_RUN_BUSY: 409,
  SERVICE_UPDATING: 409,
};

const UNKNOWN: QualityEvalMessage = {
  error: true,
  uncertain: true,
  text: "평가 시작 여부를 확인하지 못했어요. 다시 시작하지 말고 먼저 기록을 확인해 주세요.",
};

/** 이름이 같은 다른 평가가 아니라 받은 번호의 상태만 확인한다. 읽지 못하면 기존 접수 근거를 유지한다. */
export async function readEvalReceipt(
  request: Promise<Response>,
  publicId: string,
): Promise<EvalReceipt | undefined> {
  try {
    const response = await request;
    if (!response.ok) return undefined;
    const receipt = evalReceipt(await response.json());
    return receipt?.publicId === publicId ? receipt : undefined;
  } catch {
    return undefined;
  }
}

/** 평가 시작 결과를 안내한다. 202 와 200 모두 서버가 준 평가 번호가 있어야 접수로 본다. */
export async function startOutcome(
  request: Promise<Response>,
  resultPlace: string,
): Promise<QualityEvalMessage> {
  try {
    const response = await request;
    const payload: unknown = await response.json().catch(() => null);
    if (!response.ok) {
      if (!payload || typeof payload !== "object") return UNKNOWN;
      const { code, message } = payload as {
        code?: unknown;
        message?: unknown;
      };
      if (typeof code !== "string" || !code) return UNKNOWN;
      if (REJECTIONS[code] !== response.status)
        return {
          ...UNKNOWN,
          text: `${describeAdminError(code, "응답을 확인하지 못했어요.")} ${UNKNOWN.text}`,
        };
      return {
        error: true,
        text: describeAdminError(
          code,
          typeof message === "string" ? message : "요청을 처리하지 못했어요.",
        ),
      };
    }
    const receipt = evalReceipt(payload);
    if ((response.status !== 202 && response.status !== 200) || !receipt)
      return UNKNOWN;
    return {
      error: false,
      receipt,
      text:
        response.status === 202
          ? "평가를 시작했어요. 문항을 차례로 돌려요."
          : receipt.status === "RUNNING"
            ? `이미 평가가 돌고 있어요. 끝나면 결과가 ${resultPlace} 보여요.`
            : `이미 접수된 평가예요. 결과가 ${resultPlace} 보여요.`,
    };
  } catch {
    return UNKNOWN;
  }
}
