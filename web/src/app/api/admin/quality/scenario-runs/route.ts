import { NextResponse } from "next/server";
import { callControlPlane } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";
import { readJsonBody } from "@/lib/json-body";
import { rejectCrossOrigin } from "@/lib/same-origin";

const SCENARIO_ID = /^[a-z0-9][a-z0-9-]{0,63}$/;

/** 관리자. 시나리오 실행을 최근 순으로 한 쪽 읽는다. */
export async function GET(request: Request) {
  const cursor = new URL(request.url).searchParams.get("cursor");
  const query = cursor ? `?cursor=${encodeURIComponent(cursor)}` : "";
  const result = await callControlPlane(
    `/api/v1/admin/quality/scenario-runs${query}`,
  );
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}

/**
 * 관리자. 시나리오 하나를 시작한다. 본문은 `{scenario}` 다.
 * 새로 시작하면 202, 이미 도는 같은 시나리오를 돌려주면 200 이라 상태 코드를 그대로 넘긴다. 없는 id 는 Control Plane 이 400 으로 거절한다.
 */
export async function POST(request: Request) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const scenario = parsed.body.scenario;
  if (typeof scenario !== "string" || !SCENARIO_ID.test(scenario)) {
    return errorResponse(
      "VALIDATION_FAILED",
      "시나리오 번호 형식이 올바르지 않아요.",
      400,
    );
  }
  const result = await callControlPlane("/api/v1/admin/quality/scenario-runs", {
    method: "POST",
    body: { scenario },
  });
  return result.ok
    ? NextResponse.json(result.data, { status: result.status })
    : errorResponse(result.code, result.message, result.status);
}
