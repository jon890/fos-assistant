import { type FakeHermesState } from "./state.ts";
import {
  createBindings,
  catalogOf,
  fakeConnector,
  verifyAnswer,
  SERVER_TOOLS,
} from "./connectors.ts";
import { createContentSnapshotRoutes } from "./content-snapshot-routes.ts";
import { type IncomingMessage, type ServerResponse } from "node:http";
import {
  CONNECTOR_CATALOG_PATH,
  CONNECTOR_CALL_PATH,
  CONNECTOR_EXECUTE_PATH,
  CONNECTORS_PATH,
  MCP_SERVER_TEST_PATH,
} from "./runtime-fixtures.ts";
import { send, readBody } from "./lifecycle.ts";
/** 플러그인 카탈로그, 도구 호출, 설치 경로를 처리한다. 보관 파일 경로는 실제 대시보드처럼 없다(사용자 비밀값 보관 PR3c). */
export function createConnectorRoutes(
  state: FakeHermesState,
  { bindingInstall }: ReturnType<typeof createBindings>,
) {
  const snapshotRoutes = createContentSnapshotRoutes(state);
  return async (
    request: IncomingMessage,
    response: ServerResponse,
    path: string,
    queryProfile: string | null,
  ): Promise<boolean> => {
    if (request.method === "GET" && path === CONNECTOR_CATALOG_PATH) {
      send(response, 200, catalogOf(state));
      return true;
    }

    if (await snapshotRoutes(request, response, path)) return true;

    const callMatch = CONNECTOR_CALL_PATH.exec(path);
    if (request.method === "POST" && callMatch !== null) {
      const connector = fakeConnector(callMatch[1]);
      if (connector === undefined) {
        send(response, 404, { error: "no such connector" });
        return true;
      }
      const body = JSON.parse((await readBody(request)) || "{}") as {
        tool?: string;
        values?: Record<string, string>;
        vault?: unknown;
      };
      // 칸 값은 본문의 `values` 로만 온다. 실제 plugin 처럼 보관 파일 이름(`vault`)은 받지 않는다(사용자 비밀값 보관 PR3c).
      if (
        typeof body.values !== "object" ||
        body.values === null ||
        body.vault !== undefined
      ) {
        send(response, 400, { error: "values is required" });
        return true;
      }
      const values = body.values;
      if (body.tool !== connector.verify.tool) {
        send(response, 200, { ok: false, error: "invalid_input" });
        return true;
      }
      state.connectorRequests.push(`call ${body.tool}`);
      send(response, 200, verifyAnswer(connector, values));
      return true;
    }

    // 대시보드의 실행 경로다. 승인 여부를 다시 보지 않고 받은 호출을 한 번 실행한 것으로 친다.
    const executeMatch = CONNECTOR_EXECUTE_PATH.exec(path);
    if (request.method === "POST" && executeMatch !== null) {
      const body = JSON.parse((await readBody(request)) || "{}") as {
        profile?: string;
        hermes_tool?: string;
        args?: unknown;
      };
      const connectorId = executeMatch[1]!;
      const bound =
        body.profile !== undefined &&
        state.boundConnectors.get(body.profile)?.has(connectorId) === true;
      if (fakeConnector(connectorId) === undefined || !bound) {
        send(response, 404, { error: "no such connector" });
        return true;
      }
      if (
        typeof body.hermes_tool !== "string" ||
        typeof body.args !== "object" ||
        body.args === null
      ) {
        send(response, 400, { error: "invalid request" });
        return true;
      }
      state.connectorToolCalls.push({
        profile: body.profile!,
        hermesTool: body.hermes_tool,
        argsJson: JSON.stringify(body.args),
        via: "execute",
      });
      send(response, 200, { ok: true, result: { saved: true } });
      return true;
    }

    if (request.method === "GET" && path === CONNECTORS_PATH) {
      // 대시보드로 만든 profile 은 관리 표식이, 미리 심어 둔 profile 은 운영자가 둔 플러그인 표식이 있는 것으로 친다.
      if (
        queryProfile === null ||
        (!state.profiles.has(queryProfile) &&
          state.keys[queryProfile] === undefined)
      ) {
        send(response, 404, { error: "no such profile" });
        return true;
      }
      const env =
        state.profiles.get(queryProfile) ??
        state.hostEnv.get(queryProfile) ??
        {};
      const toolsets = state.apiServerToolsets.get(queryProfile) ?? [];
      const states = catalogOf(state).map((connector) => {
        const binding = state.boundConnectors
          .get(queryProfile)
          ?.get(connector.id);
        const bound = binding !== undefined;
        // 실제 plugin 은 칸 값이 아니라 정의와 기록이 manifest 와 맞는지로 판정한다. 값 받기 주소로 붙인 설치는 `.env` 에 값이 없다.
        const filled =
          binding?.valuesUrl !== undefined ||
          connector.fields.every(
            (field) => !field.required || env[field.env] !== undefined,
          );
        const configured =
          filled && bound && toolsets.includes(connector.mcp_server);
        return {
          plugin: connector.id,
          enabled: bound,
          configured,
          mode: "bind",
        };
      });
      send(response, 200, {
        profile: queryProfile,
        policy_hook:
          state.policyHookInstalled.has(queryProfile) &&
          !state.policyHookOff.has(queryProfile),
        connectors: states,
      });
      return true;
    }

    if (request.method === "PUT" && path === CONNECTORS_PATH) {
      const body = JSON.parse((await readBody(request)) || "{}") as {
        profile?: string;
        plugin?: string;
        enabled?: unknown;
        bind?: {
          vault?: unknown;
          values_url?: unknown;
          values?: unknown;
          relay_url?: unknown;
        };
        sandbox_owner?: unknown;
      };
      if (
        body.profile === undefined ||
        typeof body.plugin !== "string" ||
        typeof body.enabled !== "boolean"
      ) {
        send(response, 400, { error: "invalid connector request" });
        return true;
      }
      bindingInstall(
        response,
        body.profile,
        body.plugin,
        body.enabled,
        body.bind,
        body.sandbox_owner,
      );
      return true;
    }

    const probeMatch = MCP_SERVER_TEST_PATH.exec(path);
    if (request.method === "POST" && probeMatch !== null) {
      // 그 profile 에 붙인 플러그인의 서버만 시험한다.
      const connector = catalogOf(state).find(
        (candidate) => candidate.mcp_server === probeMatch[1],
      );
      if (
        connector === undefined ||
        queryProfile === null ||
        !state.boundConnectors.get(queryProfile)?.has(connector.id)
      ) {
        send(response, 404, { error: "no such mcp server" });
        return true;
      }
      state.connectorRequests.push(`probe ${queryProfile}`);
      send(response, 200, {
        ok: true,
        tools: (SERVER_TOOLS[connector.mcp_server] ?? []).map((name) => ({
          name,
        })),
      });
      return true;
    }

    return false;
  };
}
