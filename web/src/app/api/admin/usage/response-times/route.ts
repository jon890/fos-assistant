import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";
import type { components } from "@/lib/contracts/generated/control-plane";

const KINDS: readonly components["schemas"]["ResponseTimeKind"][] = [
  "DELEGATED",
  "BROWSER",
  "TOOL",
  "CHAT",
];

/**
 * 관리자. 응답 시간 탭이 단계를 바꾸거나 더 보기를 누를 때 묶음을 다시 읽는다.
 *
 * 브라우저가 보낸 것 가운데 단계, 종류, 앞 묶음 번호만 넘긴다. 누구의 실행인지는 세션이 정하고,
 * 관리 권한은 Control Plane 이 확인한다.
 */
export async function GET(request: Request) {
  const asked = new URL(request.url).searchParams;
  const tier = asked.get("tier") || undefined;
  const kindValue = asked.get("kind");
  const kind = KINDS.find((each) => each === kindValue);
  const beforeValue = Number(asked.get("before"));
  const before =
    Number.isInteger(beforeValue) && beforeValue > 0 ? beforeValue : undefined;

  const result = await callContract(
    "get",
    "/api/v1/admin/usage/response-times",
    {
      query: { tier, kind, before },
    },
  );
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
