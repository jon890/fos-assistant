import { NextResponse } from "next/server";
import { AGENT_CODE_PATTERN } from "@/lib/agent";
import { requestControlPlane } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";

type RouteContext = { params: Promise<{ code: string }> };

/** Hermes toolset 이름이다. 경로에 넣기 전에 다른 글자를 거른다. */
const TOOLSET_NAME_PATTERN = /^[a-z][a-z0-9_-]{0,63}$/;

/** 두 도구 경로의 검증과 Control Plane 응답 전달을 같은 방식으로 처리한다. */
export async function agentToolsRoute(
  request: Request,
  context: RouteContext,
  admin: boolean,
): Promise<NextResponse> {
  const { code } = await context.params;
  if (!AGENT_CODE_PATTERN.test(code)) {
    return invalid("에이전트 코드 형식이 올바르지 않아요.");
  }

  let body: unknown;
  if (request.method === "PUT") {
    const parsed = await readJsonBody(request);
    if (!parsed.ok) return parsed.response;
    body = parsed.body;
  }

  return forward(toolsPath(code, admin), body);
}

/** 도구 하나만 켜거나 끈다. 나머지 도구는 Control Plane 이 저장 직전에 읽은 상태로 둔다. */
export async function agentToolEnabledRoute(
  request: Request,
  context: { params: Promise<{ code: string; name: string }> },
  admin: boolean,
): Promise<NextResponse> {
  const { code, name } = await context.params;
  if (!AGENT_CODE_PATTERN.test(code) || !TOOLSET_NAME_PATTERN.test(name)) {
    return invalid("도구 경로 형식이 올바르지 않아요.");
  }
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  return forward(`${toolsPath(code, admin)}/${name}/enabled`, parsed.body);
}

function toolsPath(code: string, admin: boolean): string {
  return `/api/v1/${admin ? "admin/" : ""}agents/${code}/tools`;
}

function invalid(message: string): NextResponse {
  return NextResponse.json(
    { code: "VALIDATION_FAILED", message },
    { status: 400 },
  );
}

async function forward(path: string, body: unknown): Promise<NextResponse> {
  const opened = await requestControlPlane(
    path,
    body === undefined ? {} : { method: "PUT", body },
  );
  if (!opened.ok) {
    return NextResponse.json(
      { code: opened.code, message: opened.message },
      { status: opened.status },
    );
  }
  // Control Plane 본문을 그대로 보내 `missingToolsets` 같은 오류 칸을 보존한다.
  return new NextResponse(opened.response.body, {
    status: opened.response.status,
    headers: {
      "Content-Type":
        opened.response.headers.get("Content-Type") ?? "application/json",
    },
  });
}
