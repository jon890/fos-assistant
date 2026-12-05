import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callControlPlane } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";
import { rejectCrossOrigin } from "@/lib/same-origin";
import { SECTION_KEY } from "@fos/admin/lib/shared-instructions-api.ts";

export type SectionRouteContext = { params: Promise<{ key: string }> };

const BASE = "/api/v1/admin/shared-instructions";

/**
 * 공통 지침 서버 라우트의 공통 처리다. 관리자인지는 Control Plane 이 세션의 사용자로 정한다(rule-55).
 *
 * <p>열쇠 형식만 여기서 본다. 쓰기 요청은 같은 출처인지 보고 본문을 객체로 읽어 그대로 넘긴다. Control Plane 의 상태 코드와 오류 코드를
 * 그대로 돌려줘 화면이 충돌(409)과 읽지 못한 줄(500)을 구분한다.
 *
 * @param suffix 열쇠 뒤에 붙는 경로. 한 절 읽기와 저장은 빈 글이다
 */
export async function sharedInstructionRoute(
  request: Request,
  context: SectionRouteContext,
  suffix: "" | "/restore" | "/default-change",
): Promise<Response> {
  const { key } = await context.params;
  if (!SECTION_KEY.test(key)) {
    return errorResponse(
      "VALIDATION_FAILED",
      "공통 지침 절 이름이 올바르지 않아요.",
      400,
    );
  }
  const path = `${BASE}/${key}${suffix}`;
  if (request.method === "GET") return forward(path, {});

  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  return forward(path, { method: request.method, body: parsed.body });
}

/** 목록과 미리보기처럼 열쇠가 없는 읽기다. `query` 는 이미 값을 확인한 질의 글이다. */
export function sharedInstructionRead(query = ""): Promise<Response> {
  return forward(`${BASE}${query}`, {});
}

async function forward(
  path: string,
  init: { method?: string; body?: unknown },
): Promise<NextResponse> {
  const result = await callControlPlane<unknown>(path, init);
  return result.ok
    ? NextResponse.json(result.data, { status: result.status })
    : errorResponse(result.code, result.message, result.status);
}
