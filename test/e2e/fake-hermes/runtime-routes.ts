import { type FakeHermesState } from "./state.ts";
import { createLifecycle, send, wait } from "./lifecycle.ts";
import { type IncomingMessage, type ServerResponse } from "node:http";
import {
  RATE_LIMITED,
  DEFAULT_RUNTIME,
  ENABLED_TOOLSETS_PATH,
  DEFAULT_API_SERVER_TOOLSETS,
  TOOLSET_CATALOG,
  MODEL_OPTIONS_PATH,
  SESSION_PATH,
  CAPABILITIES_PATH,
} from "./runtime-fixtures.ts";
/** profile 의 도구 목록, 모델 선택지와 session 조회를 처리한다. */
export function createRuntimeRoutes(
  state: FakeHermesState,
  { authorized }: ReturnType<typeof createLifecycle>,
) {
  return async (
    request: IncomingMessage,
    response: ServerResponse,
    path: string,
  ): Promise<void> => {
    const enabledToolsetsMatch = ENABLED_TOOLSETS_PATH.exec(path);
    if (enabledToolsetsMatch) {
      const profile = enabledToolsetsMatch[1]!;
      if (!authorized(request, profile))
        return send(response, 401, { error: "bad key for this profile" });
      if (state.readinessOutage === "busy")
        return send(response, 429, RATE_LIMITED);
      if (state.readinessOutage === "unavailable")
        return send(response, 503, { error: "Hermes is unavailable" });
      // Control Plane 의 Hermes read timeout(10초)보다 길게 기다려 실제 timeout 경로를 탄다.
      if (state.readinessOutage === "timeout") await wait(11_000);
      const enabled = new Set(
        state.apiServerToolsets.get(profile) ?? DEFAULT_API_SERVER_TOOLSETS,
      );
      // 실제 listener 는 목록을 `data` 로 감싼다(v0.21.3 `gateway/platforms/api_server.py` 의 `_handle_toolsets`).
      return send(response, 200, {
        object: "list",
        platform: "api_server",
        data: [
          ...TOOLSET_CATALOG.map((toolset) => ({
            ...toolset,
            enabled: enabled.has(toolset.name),
          })),
          ...(state.unknownMcpProfile === profile
            ? [
                {
                  name: "unknown-mcp",
                  label: "Unknown MCP",
                  description: "미등록 MCP 서버",
                  enabled: true,
                },
              ]
            : []),
        ],
      });
    }
    const modelMatch = MODEL_OPTIONS_PATH.exec(path);
    if (modelMatch) {
      const profile = modelMatch[1];
      if (!authorized(request, profile)) {
        return send(response, 401, { error: "bad key for this profile" });
      }
      state.modelOptionsCalls += 1;
      // 실제 응답의 모양이다. 설정하지 않은 provider 도 빈 행으로 함께 온다.
      return send(response, 200, {
        ...DEFAULT_RUNTIME,
        providers: [
          {
            slug: DEFAULT_RUNTIME.provider,
            name: "OpenAI Codex",
            authenticated: true,
            models: [
              DEFAULT_RUNTIME.model,
              "example-model-mini",
              "example-fast",
              "example-balanced",
              "example-deep",
            ],
            // 실제로 can_disable_reasoning 은 aggregator provider 의 모델에만 온다.
            // 이 대역은 reasoning 끄기(none)를 시험하려고 기본 모델에도 준다.
            // example-balanced 는 칸이 없는 모델(UNKNOWN)이다.
            capabilities: {
              [DEFAULT_RUNTIME.model]: {
                reasoning: true,
                can_disable_reasoning: true,
              },
              "example-model-mini": { reasoning: false },
              "example-fast": { reasoning: true },
              "example-balanced": {},
              "example-deep": { reasoning: true, can_disable_reasoning: false },
            },
          },
          {
            slug: "unconfigured",
            name: "Unconfigured",
            authenticated: false,
            models: [],
          },
        ],
      });
    }

    const sessionMatch = SESSION_PATH.exec(path);
    if (sessionMatch) {
      const [, profile, sessionId] = sessionMatch;
      const child = state.childUsages.get(sessionId!);
      if (!authorized(request, profile!)) {
        if (child?.profile === profile)
          child.observation?.requests.push({
            at: new Date().toISOString(),
            status: 401,
            endedAt: null,
          });
        return send(response, 401, { error: "bad key for this profile" });
      }
      if (child && child.profile === profile) {
        child.reads += 1;
        const ended = !child.delayed || child.observation?.releasedAt != null;
        child.observation?.requests.push({
          at: new Date().toISOString(),
          status: 200,
          endedAt: ended ? 1002.5 : null,
        });
        return send(response, 200, {
          object: "session",
          session: {
            id: sessionId,
            source: "subagent",
            parent_session_id: child.parent,
            model: child.model ?? "example-fast",
            started_at: 1000,
            ended_at: ended ? 1002.5 : null,
            end_reason: ended ? "agent_close" : null,
            input_tokens: 100,
            cache_read_tokens: 50,
            cache_write_tokens: 10,
            output_tokens: 20,
          },
        });
      }
      const session = state.sessions.get(sessionId!);
      if (!session) return send(response, 404, { error: "no such session" });
      // 실제 v0.21.5 는 세션 행을 session 안에 감싸고 provider 칸을 주지 않는다(저장소의 billing_provider).
      return send(response, 200, {
        object: "session",
        session: { id: sessionId, model: session.model },
      });
    }

    const capabilitiesMatch = CAPABILITIES_PATH.exec(path);
    if (capabilitiesMatch) {
      const profile = capabilitiesMatch[1];
      if (!authorized(request, profile)) {
        return send(response, 401, { error: "bad key for this profile" });
      }
      return send(response, 200, { model: "example-model", tools: [] });
    }
  };
}
