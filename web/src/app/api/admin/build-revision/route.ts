import { NextResponse } from "next/server";
import { auth } from "@/auth";
import { callContract } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";
import { isSameOrigin } from "@/lib/same-origin";
import { webSourceCommit } from "@/lib/build-revision";
import type { BuildRevisionView } from "@fos/admin/lib/build-revision-api.ts";
import { sourceCommit } from "@fos/shared/lib/source-commit.ts";

const NO_STORE = { "Cache-Control": "no-store" };

function unavailable(status: 401 | 403 | 503): NextResponse {
  const response = errorResponse(
    status === 401
      ? "UNAUTHENTICATED"
      : status === 403
        ? "FORBIDDEN"
        : "INTERNAL_ERROR",
    "빌드 정보를 확인하지 못했어요.",
    status,
  );
  response.headers.set("Cache-Control", NO_STORE["Cache-Control"]);
  return response;
}

function denied(status: number): status is 401 | 403 {
  return status === 401 || status === 403;
}

/**
 * 백엔드의 빌드 조회가 실패했어도 지금 요청의 세션과 역할을 별도로 확인할 수 있으면 웹의 빌드 기록은 답할 수 있다.
 * 앞서 열린 관리자 화면이나 쿠키에서 역할을 추측하지 않는다. /me 는 현재 사용자만 답한다.
 */
async function currentAdmin(): Promise<true | 401 | 403 | 503> {
  try {
    const email = (await auth())?.user?.email;
    if (!email) return 401;
    const me = await callContract("get", "/api/v1/me");
    if (!me.ok) return denied(me.status) ? me.status : 503;
    if (me.status !== 200) return 503;
    const user = me.data;
    if (
      !user ||
      !Number.isSafeInteger(user.id) ||
      user.id <= 0 ||
      typeof user.email !== "string" ||
      user.email.trim().toLowerCase() !== email.trim().toLowerCase()
    )
      return 503;
    if (user.role === "ADMIN") return true;
    return user.role === "MEMBER" ? 403 : 503;
  } catch {
    return 503;
  }
}

/** 성공한 관리자 조회 또는 같은 요청의 별도 관리자 확인 뒤에만 웹의 빌드 기록을 읽어 반환한다. */
export async function GET(request: Request): Promise<NextResponse> {
  if (!isSameOrigin(request)) return unavailable(403);
  let backend: string | null | undefined;
  try {
    const result = await callContract("get", "/api/v1/admin/build-revision");
    if (result.ok && result.status === 200) {
      backend = sourceCommit(result.data?.sourceCommit);
    } else if (denied(result.status)) {
      // 관리자 경로의 명시적 거절은 다른 조회로 뒤집지 않는다.
      return unavailable(result.status);
    }
  } catch {
    // 응답을 받지 못했다. 현재 사용자의 관리자 역할을 별도로 확인한다.
  }
  if (backend === undefined) {
    const role = await currentAdmin();
    if (role !== true) return unavailable(role);
  }

  const view: BuildRevisionView = {
    webSourceCommit: await webSourceCommit(),
    backendSourceCommit: backend ?? null,
    backendLookup: backend === undefined ? "FAILED" : "SAMPLED",
  };
  return NextResponse.json(view, { headers: NO_STORE });
}
