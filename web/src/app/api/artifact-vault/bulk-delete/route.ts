import { NextResponse } from "next/server";
import { callControlPlane } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";
import { readJsonBody } from "@/lib/json-body";

/**
 * 「내 파일」 여러 개를 한꺼번에 지운다(스펙 workspace REQ26). 번호가 정수 배열인지만 보고 Control Plane 에 넘긴다.
 * 개수 상한과 주인 확인은 Control Plane 이 한다.
 */
export async function POST(request: Request) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const { ids } = parsed.body;
  if (
    !Array.isArray(ids) ||
    ids.length === 0 ||
    !ids.every((id) => Number.isSafeInteger(id) && id > 0)
  )
    return errorResponse(
      "VALIDATION_FAILED",
      "지울 파일을 확인해 주세요.",
      400,
    );
  const result = await callControlPlane("/api/v1/artifact-vault/bulk-delete", {
    method: "POST",
    body: { ids },
  });
  if (!result.ok)
    return errorResponse(result.code, result.message, result.status);
  return NextResponse.json(result.data);
}
