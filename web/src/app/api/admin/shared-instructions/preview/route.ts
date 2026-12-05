import { errorResponse } from "@/lib/api-response";
import { PREVIEW_SCOPES } from "@fos/admin/lib/shared-instructions-api.ts";
import { sharedInstructionRead } from "@/app/api/admin/shared-instructions/route-helper";

/** 관리자. 실행 종류 하나에 들어가는 공통 지침 전체 글과 글자 수다. `scope` 는 세 실행 종류 가운데 하나다. */
export async function GET(request: Request) {
  const scope = new URL(request.url).searchParams.get("scope");
  if (!PREVIEW_SCOPES.some((item) => item.code === scope)) {
    return errorResponse(
      "VALIDATION_FAILED",
      "실행 종류가 올바르지 않아요.",
      400,
    );
  }
  return sharedInstructionRead(`/preview?scope=${scope}`);
}
