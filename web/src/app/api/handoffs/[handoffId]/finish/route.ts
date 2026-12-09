import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";
import { rejectCrossOrigin } from "@/lib/same-origin";
import {
  invalidConnectorActionRequest,
  isActionId,
} from "@/lib/connector-action-route";

type Context = { params: Promise<{ handoffId: string }> };

/**
 * 화면 위 띠의 「다 했어요」 다. 대화 번호 없이 그 부탁 카드 하나를 마친다. 이어 가는 글은 서버가 넣는다.
 * 동작은 `docs/features/browser/browser-lock/design.md` 의 「PR2 화면과 API」 가 갖는다.
 */
export async function POST(request: Request, { params }: Context) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const { handoffId } = await params;
  if (!isActionId(handoffId)) return invalidConnectorActionRequest();
  const result = await callContract(
    "post",
    "/api/v1/handoffs/{handoffId}/finish",
    { params: { handoffId } },
  );
  if (!result.ok)
    return errorResponse(result.code, result.message, result.status);
  return NextResponse.json(result.data);
}
