import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";
import { readJsonBody } from "@/lib/json-body";
import { rejectCrossOrigin } from "@/lib/same-origin";

/** 관리자. 배포 뒤 확인이 돌 범주와 단계다. 정하지 않았으면 두 칸 모두 null 이다. */
export async function GET() {
  const result = await callContract("get", "/api/v1/admin/quality/check-model");
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}

/** 관리자. 범주와 단계를 정한다. 그룹이 켠 범주인지와 빈 단계인지는 Control Plane 이 확인한다. */
export async function PUT(request: Request) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const { category, tier } = parsed.body;
  if (typeof category !== "string" || typeof tier !== "string") {
    return errorResponse(
      "VALIDATION_FAILED",
      "범주나 모델 단계 형식이 올바르지 않아요.",
      400,
    );
  }
  const result = await callContract(
    "put",
    "/api/v1/admin/quality/check-model",
    { body: { category, tier } },
  );
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}

/** 관리자. 정한 값을 비운다. 다음 확인부터 공용 단계로 돈다. */
export async function DELETE(request: Request) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const result = await callContract(
    "delete",
    "/api/v1/admin/quality/check-model",
  );
  return result.ok
    ? new NextResponse(null, { status: 204 })
    : errorResponse(result.code, result.message, result.status);
}
