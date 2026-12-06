import { describeAdminError } from "@fos/shared/components/error-message.ts";

/** 평가 시작 결과의 안내 한 줄이다. */
export type QualityEvalMessage = { error: boolean; text: string };

/**
 * 평가 시작 요청의 결과를 안내 한 줄로 바꾼다. 202 는 새로 시작, 200 은 이미 도는 평가다.
 * 품질 화면과 공통 지침 절 화면이 함께 쓴다(공통 지침 설계의 REQ13 줄).
 *
 * @param resultPlace 결과가 보이는 곳. 품질 화면은 "여기에", 다른 화면은 "품질 화면에" 다
 */
export async function startOutcome(
  request: Promise<Response>,
  resultPlace: string,
): Promise<QualityEvalMessage> {
  try {
    const response = await request;
    const payload = (await response.json().catch(() => ({}))) as {
      code?: string;
      message?: string;
    };
    if (!response.ok) {
      return {
        error: true,
        text: describeAdminError(
          payload.code ?? "INTERNAL_ERROR",
          payload.message ?? "요청을 처리하지 못했어요.",
        ),
      };
    }
    return {
      error: false,
      text:
        response.status === 202
          ? "평가를 시작했어요. 문항을 차례로 돌려요."
          : `이미 평가가 돌고 있어요. 끝나면 결과가 ${resultPlace} 보여요.`,
    };
  } catch {
    return { error: true, text: "요청을 처리하지 못했어요." };
  }
}
