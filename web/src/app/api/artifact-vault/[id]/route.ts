import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";

/** 보관본 하나다. 번호가 숫자가 아니면 Control Plane 에 보내지 않는다. */
export async function GET(
  _request: Request,
  context: { params: Promise<{ id: string }> },
) {
  const { id } = await context.params;
  if (!/^\d+$/.test(id))
    return errorResponse(
      "VALIDATION_FAILED",
      "내 파일 번호가 올바르지 않아요.",
      400,
    );
  const result = await callContract("get", "/api/v1/artifact-vault/{id}", {
    params: { id },
  });
  if (!result.ok)
    return errorResponse(result.code, result.message, result.status);
  return NextResponse.json(result.data);
}

/** 보관본 하나를 지운다. 번호가 숫자가 아니면 Control Plane 에 보내지 않는다. */
export async function DELETE(
  _request: Request,
  context: { params: Promise<{ id: string }> },
) {
  const { id } = await context.params;
  if (!/^\d+$/.test(id))
    return errorResponse(
      "VALIDATION_FAILED",
      "내 파일 번호가 올바르지 않아요.",
      400,
    );
  const result = await callContract("delete", "/api/v1/artifact-vault/{id}", {
    params: { id },
  });
  if (!result.ok)
    return errorResponse(result.code, result.message, result.status);
  return new NextResponse(null, { status: 204 });
}
