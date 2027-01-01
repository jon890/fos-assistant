import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";
import { readJsonBody } from "@/lib/json-body";
import { rejectCrossOrigin } from "@/lib/same-origin";
import { PUBLIC_ID } from "@fos/admin/lib/quality-api.ts";

const BUNDLE_ID = /^[a-z0-9][a-z0-9-]{0,63}$/;
const TIER = /^[A-Z_]{1,32}$/;

/** 관리자. 평가를 최근 순으로 한 쪽 읽는다. */
export async function GET(request: Request) {
  const cursor = new URL(request.url).searchParams.get("cursor");
  const result = await callContract("get", "/api/v1/admin/quality/evals", {
    query: { cursor: cursor || undefined },
  });
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}

/**
 * 관리자. 평가를 시작한다. 본문은 `{bundles, tier, requestId}` 이고 묶음이 비면 전체, 단계가 없으면 평가 사용자에게 걸리는 기본 단계다.
 * 새로 시작하면 202, 이미 도는 평가를 돌려주면 200 이라 상태 코드를 그대로 넘긴다. 묶음 id 와 단계 값의 뜻은 Control Plane 이 확인한다.
 */
export async function POST(request: Request) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const bundles = parsed.body.bundles ?? [];
  const tier = parsed.body.tier ?? null;
  const requestId = parsed.body.requestId ?? null;
  const expectedAdminId = parsed.body.expectedAdminId ?? null;
  if (
    !Array.isArray(bundles) ||
    !bundles.every(
      (bundle) => typeof bundle === "string" && BUNDLE_ID.test(bundle),
    ) ||
    (tier !== null && (typeof tier !== "string" || !TIER.test(tier))) ||
    (requestId !== null &&
      (typeof requestId !== "string" || !PUBLIC_ID.test(requestId))) ||
    ((requestId !== null || expectedAdminId !== null) &&
      (typeof expectedAdminId !== "number" ||
        !Number.isSafeInteger(expectedAdminId) ||
        expectedAdminId < 1))
  ) {
    return errorResponse(
      "VALIDATION_FAILED",
      "평가 묶음이나 모델 단계 형식이 올바르지 않아요.",
      400,
    );
  }
  const result = await callContract("post", "/api/v1/admin/quality/evals", {
    body: {
      bundles,
      ...(tier === null ? {} : { tier }),
      ...(requestId === null ? {} : { requestId }),
      ...(expectedAdminId === null ? {} : { expectedAdminId }),
    },
  });
  return result.ok
    ? NextResponse.json(result.data, { status: result.status })
    : errorResponse(result.code, result.message, result.status);
}
