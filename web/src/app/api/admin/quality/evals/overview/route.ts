import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";

/** 관리자. 고른 기간의 평가를 모아 센 값이다. 숫자인 `days` 와 아는 `source` 만 넘기고 범위는 Control Plane 이 확인한다. */
export async function GET(request: Request) {
  const { searchParams } = new URL(request.url);
  const days = searchParams.get("days");
  const source = searchParams.get("source");
  const result = await callContract(
    "get",
    "/api/v1/admin/quality/evals/overview",
    {
      query: {
        days: days && /^\d{1,3}$/.test(days) ? days : undefined,
        source:
          source === "ALL" || source === "OPERATIONS" ? source : undefined,
      },
    },
  );
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
