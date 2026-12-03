import { type FakeBinding, type FakeConnectorField, type FakeConnector, type FakeHermesState } from "./state.ts";
import { type ServerResponse } from "node:http";
import { send } from "./lifecycle.ts";
import { SANDBOX_OWNER_PATTERN, CONTROL_PLANE_MCP } from "./runtime-fixtures.ts";

/**
 * 대역이 카탈로그로 내는 시험 플러그인다. 선언 모양은 plugin 이 읽는 `assistant.json` 과 같고, 카탈로그 응답에는
 * 거기에 `mcp_server` 와 `transport` 가 더해진다. 칸의 이름과 env 이름을 어느 서비스의 것과도 다르게 둔다.
 */
export const DEMO_CONNECTOR = {
  id: "demo-notes",
  schema: 2,
  title: "검사용 메모",
  description: "검사에서만 쓰는 플러그인입니다.",
  fields: [
    {
      key: "token", env: "DEMO_TOKEN", label: "토큰", description: "검사용 토큰입니다.",
      secret: true, required: true, pattern: "^demo_[a-z]+_[0-9]{10}$",
    },
    {
      key: "scope", env: "DEMO_SCOPE", label: "범위", required: false,
      options: { tool: "list_scopes", items: "scopes", value: "id", label: "name", auto_select_single: true },
    },
  ],
  verify: { tool: "list_scopes" },
  mcp_server: "demo",
  transport: "stdio" as const,
  skills: ["demo-note-review"],
  // 도구마다의 정책이다. 확인 도구이자 선택지 도구인 `list_scopes` 는 읽기 전용이고 승인이 없다.
  // `grant` 는 대시보드 plugin 이 기본값을 채워 내는 값이다. 승인이 `required` 인 도구만 참이다.
  // `outbound` 도 기본값을 채워 낸다. 밖으로 나간다고 선언한 도구만 참이다.
  // `identifiers` 는 선언한 도구만 낸다. 칸이 없으면 Control Plane 이 빈 목록으로 읽는다.
  // `title` 과 `summary` 는 화면에 보일 말이다. `purge_notes` 는 둘 다 없어 화면이 대체 문구를 보인다.
  // `description` 은 모델이 읽는 설명이라 화면에 닿지 않아야 한다.
  tools: {
    list_scopes: {
      risk: "READ", approval: "none", grant: false, outbound: false, title: "범위 목록 보기",
      summary: "메모를 둘 범위를 읽어요.", description: "scopes 배열로 범위 id 와 name 을 돌려줍니다.",
    },
    write_note: {
      risk: "WRITE", approval: "required", title: "메모 쓰기", grant: true, outbound: false,
      summary: "메모를 한 건 남겨요.", description: "note 인자로 메모 한 건을 저장합니다.",
    },
    purge_notes: { risk: "DESTRUCTIVE", approval: "always", grant: false, outbound: false },
    // 상시 허락을 닫고 `note_id` 를 식별자로 선언한 도구다(ADR-089). Gmail 의 필터 지우기와 같은 모양이다.
    delete_note: {
      risk: "WRITE", approval: "required", title: "메모 지우기", grant: false, outbound: false, identifiers: ["note_id"],
    },
  },
};

export const DEMO_TOKEN_OK = "demo_ok_0123456789";

export const DEMO_TOKEN_BAD = "demo_bad_0123456789";

/**
 * 대역이 카탈로그로 내는 둘째 시험 플러그인다. 입력 칸이 없어 연결에 값을 받지 않고 확인 도구는 늘 통과한다.
 *
 * <p>한 에이전트에 연결 둘을 붙였을 때 도구마다 제 연결로 판정하는지 보는 데 쓴다. 서버 이름이 첫째 플러그인과 다르다.
 */
export const AGENDA_CONNECTOR = {
  id: "demo-agenda",
  schema: 2,
  title: "검사용 일정",
  description: "검사에서만 쓰는 입력 칸 없는 플러그인입니다.",
  fields: [] as FakeConnectorField[],
  verify: { tool: "list_events" },
  mcp_server: "agenda",
  transport: "stdio" as const,
  tools: {
    list_events: { risk: "READ", approval: "none", grant: false, outbound: false },
    add_event: { risk: "WRITE", approval: "required", title: "일정 쓰기", grant: true, outbound: false },
  },
};

/**
 * private snapshot 선언을 가진 합성 플러그인다. 시나리오가 `setSnapshotConnector(true)` 로 켤 때만 카탈로그에 보인다.
 *
 * <p>원고 저장 승인 줄은 `save_draft` 의 정책을 빌려 판정하므로 그 이름의 도구를 선언한다. 선언 모양은 `docs/features/chat/content-draft/README.md`
 * 의 「private snapshot 내부 transport」 를 따르며, 운영 선언과 달리 시작과 상태 조회를 켠다. 실제 서비스 이름과 겹치지 않는다.
 */
export const SNAPSHOT_CONNECTOR = {
  id: "demo-snapshot",
  schema: 2,
  title: "검사용 원고 저장",
  description: "검사에서만 쓰는 원고 저장 플러그인입니다.",
  fields: [] as FakeConnectorField[],
  verify: { tool: "list_drafts" },
  mcp_server: "snapshot",
  transport: "stdio" as const,
  tools: {
    list_drafts: { risk: "READ", approval: "none", grant: false, outbound: false },
    save_draft: { risk: "WRITE", approval: "required", title: "검사용 임시저장", grant: false, outbound: false },
  },
  snapshot: {
    protocol: "content-snapshot-v1",
    compile_tool: "compile_content_snapshot",
    start_tool: "start_content_snapshot",
    status_tool: "content_snapshot_status",
    capabilities: { compile: true, start: true, status: true },
  },
};

/** 카탈로그에 내는 플러그인들이다. */
export const FAKE_CONNECTORS: readonly FakeConnector[] = [DEMO_CONNECTOR, AGENDA_CONNECTOR];

/** 지금 카탈로그에 보이는 플러그인들이다. snapshot 플러그인은 켠 동안만 더한다. */
export function catalogOf(state: FakeHermesState): readonly FakeConnector[] {
  return state.contentSnapshot.on ? [...FAKE_CONNECTORS, SNAPSHOT_CONNECTOR] : FAKE_CONNECTORS;
}

/** MCP 서버가 실제로 내는 도구다. `hidden_tool` 은 manifest 가 선언하지 않은 도구다. */
export const SERVER_TOOLS: Record<string, string[]> = {
  [DEMO_CONNECTOR.mcp_server]: ["list_scopes", "write_note", "purge_notes", "hidden_tool"],
  [AGENDA_CONNECTOR.mcp_server]: ["list_events", "add_event"],
  [SNAPSHOT_CONNECTOR.mcp_server]: ["list_drafts", "save_draft"],
};

/** 꺼진 snapshot 플러그인도 찾는다. 카탈로그에 없을 때는 그 id 로 들어오는 요청이 없다. */
export function fakeConnector(id: string | undefined): FakeConnector | undefined {
  return [...FAKE_CONNECTORS, SNAPSHOT_CONNECTOR].find((connector) => connector.id === id);
}

/** 확인 도구의 답이다. 첫째 플러그인은 토큰을 보고, 칸이 없는 나머지 플러그인은 늘 통과한다. */
export function verifyAnswer(connector: FakeConnector, values: Record<string, string> | undefined): unknown {
  if (connector.id === AGENDA_CONNECTOR.id) return { ok: true, result: { events: [] } };
  if (connector.id === SNAPSHOT_CONNECTOR.id) return { ok: true, result: { drafts: [] } };
  return values?.token === DEMO_TOKEN_OK
    ? { ok: true, result: { scopes: [{ id: "a", name: "A" }] } }
    : { ok: false, error: "credential_rejected" };
}

/** 플러그인의 보관 값과 바인딩 설치를 흉내 낸다. */
export function createBindings(state: FakeHermesState) {
  /** 그 profile 의 `.env` 다. 대시보드로 만든 profile 은 `profiles` 의 것을 쓴다. */
  const envOf = (profile: string): Record<string, string> => {
    const managed = state.profiles.get(profile);
    if (managed !== undefined) return managed;
    const host = state.hostEnv.get(profile) ?? {};
    state.hostEnv.set(profile, host);
    return host;
  };
  /** 그 profile 에 바인딩 설치한 플러그인의 MCP 서버 이름이다. 도구 목록을 쓰는 요청이 이 이름을 모두 실어야 한다. */
  const boundServers = (profile: string): string[] =>
    [...(state.boundConnectors.get(profile)?.keys() ?? [])].flatMap((id) => fakeConnector(id)?.mcp_server ?? []);
  /** 값 받기 주소의 모양이다. 실제 plugin 의 `_values_url_ok` 처럼 http(s) 이고 공백과 제어 글자가 없다. */
  const valuesUrlValid = (value: unknown): value is string =>
    typeof value === "string" && /^https?:\/\//.test(value) && value.length <= 2048
      && ![...value].some((ch) => ch.charCodeAt(0) < 0x21 || ch.charCodeAt(0) === 0x7f);
  /** 그 플러그인의 칸 선언과 맞는 값인가. 모르는 키, 필수 칸 누락, `pattern` 위반, 두 줄 이상인 값은 받지 않는다. */
  const vaultValuesValid = (connector: FakeConnector, values: unknown): values is Record<string, string> => {
    if (typeof values !== "object" || values === null || Array.isArray(values)) return false;
    const given = values as Record<string, unknown>;
    const declared = new Set(connector.fields.map((field) => field.key));
    if (Object.entries(given).some(([key, value]) =>
      !declared.has(key) || typeof value !== "string" || value === "" || value.includes("\n"))) {
      return false;
    }
    return connector.fields.every((field) => {
      const value = given[field.key] as string | undefined;
      if (value === undefined) return !field.required;
      return field.pattern === undefined || new RegExp(field.pattern).test(value);
    });
  };

  /**
   * `PUT /api/connectors` 의 바인딩 설치와 그 떼기다. 받는 조건과 바꾸는 것은 `docs/features/connectors/connector/README.md` 의
   * 「바인딩 설치」 를 따른다.
   *
   * <p>`bind` 는 실제 plugin 의 `BIND_SHAPES` 처럼 `vault` 와, `values_url`, `values`, `relay_url` 가운데 많아야 하나를 받는다.
   * 시험 플러그인은 모두 로컬이라 `values` 와 `relay_url` 은 400 이다. `values_url` 로 붙이면 실제 plugin 처럼 칸 값을 `.env` 에 쓰지
   * 않고 정의에 그 주소를 둔다. 값을 바꿔도 정의가 그대로라 다시 붙여도 바뀐 것이 없다. `vault` 만 오면 옛 Control Plane 의 요청이다.
   *
   * <p>보관 파일로 붙이면 보관 파일의 값을 그 profile 의 `.env` 에 쓰고, 어느 쪽이든 서버 이름을 API 도구 목록에 더한다. 있던 이름은 그대로 둔다.
   * 붙기 전이던 플러그인에서 바뀐 것이 있으면 `reload_pending` 이 참이고 재시작은 필요 없다. 새 MCP 서버는 공유 gateway 가 설정
   * 맞추기 주기에 연결한다. 이미 붙어 있던 플러그인의 값이 바뀌면 `restart_required` 가 참이다. 떠 있는 서버의 env 는 재시작해야
   * 바뀌기 때문이다. 떼기는 그 이름만 빼고 env 를 지우며 `reload_pending` 이 참이고 재시작은 요구하지 않는다. 스킬 복사는 흉내 내지 않는다. 시험 플러그인에 스킬이 없다.
   */
  const bindingInstall = (
    response: ServerResponse,
    profile: string,
    plugin: string,
    enabled: boolean,
    bind: { vault?: unknown; values_url?: unknown; values?: unknown; relay_url?: unknown } | undefined,
    sandboxOwner: unknown,
  ) => {
    if (!state.profiles.has(profile) && state.keys[profile] === undefined) {
      send(response, 401, { reason: "not_marked" });
      return;
    }
    const answer = (changed: boolean, restartRequired: boolean, reloadPending: boolean) => send(response, 200, {
      profile, plugin, enabled, changed, restart_required: restartRequired, reload_pending: reloadPending,
      plugin_updated: false,
    });
    const bound = state.boundConnectors.get(profile) ?? new Map<string, FakeBinding>();
    const toolsets = state.apiServerToolsets.get(profile);
    const connector = fakeConnector(plugin);
    if (!enabled) {
      if (bind !== undefined) {
        send(response, 400, { error: "invalid connector request" });
        return;
      }
      state.connectorRequests.push(`unbind ${profile}`);
      // 카탈로그에 없는 플러그인도 실제 대시보드는 소유 기록만 보고 뗀다. 이 대역은 그 기록만 지운다.
      if (connector === undefined) {
        const removed = bound.delete(plugin);
        answer(removed, false, removed);
        return;
      }
      // 그 profile 에 붙지 않은 플러그인은 뗄 것이 없다. 실제 대시보드처럼 아무것도 바꾸지 않고 바뀐 것 없이 답한다.
      if (!bound.delete(plugin)) {
        answer(false, false, false);
        return;
      }
      const env = envOf(profile);
      for (const field of connector.fields) delete env[field.env];
      if (toolsets !== undefined) {
        state.apiServerToolsets.set(profile, toolsets.filter((name) => name !== connector.mcp_server));
      }
      answer(true, false, true);
      return;
    }
    if (bind === undefined) {
      send(response, 400, { error: "bind is required for an enabled connector" });
      return;
    }
    // Control Plane 은 바인딩 설치에 그 에이전트의 `sandbox_owner` 를 늘 싣는다(ADR-20261007 connector-owner-attachments). 빠지거나 모양이 틀리면 거절한다.
    if (typeof sandboxOwner !== "string" || !SANDBOX_OWNER_PATTERN.test(sandboxOwner)) {
      send(response, 400, { error: "sandbox_owner is required for a binding install" });
      return;
    }
    const extra = Object.keys(bind).filter((key) => !["vault", "guard", "cycle"].includes(key));
    // 실제 plugin 처럼 `cycle` 은 "off" 만 받는다.
    const cycle = (bind as { cycle?: unknown }).cycle;
    if (typeof bind.vault !== "string" || extra.length > 1 || (cycle !== undefined && cycle !== "off")
        || (extra.length === 1 && !["values_url", "values", "relay_url"].includes(extra[0]!))) {
      send(response, 400, { error: "invalid connector request" });
      return;
    }
    const vault = bind.vault;
    const valuesUrl = bind.values_url;
    if (valuesUrl !== undefined && !valuesUrlValid(valuesUrl)) {
      send(response, 400, { error: "invalid connector request" });
      return;
    }
    // 시험 플러그인은 모두 로컬이다. 실제 plugin 처럼 원격용 본문(`values`, `relay_url`)은 받지 않는다.
    if (connector !== undefined && connector.transport === "stdio" && (bind.values !== undefined || bind.relay_url !== undefined)) {
      send(response, 400, { error: "a local connector is not installed with values or relay_url" });
      return;
    }
    const stored = valuesUrl === undefined ? state.vaults.get(vault) : undefined;
    if (connector === undefined || (valuesUrl === undefined && (stored === undefined || stored.connector !== plugin))) {
      send(response, 400, { error: "no such vault for this connector" });
      return;
    }
    // 도구 목록이 없거나 Control Plane MCP 가 없는 profile 은 파일을 하나도 바꾸지 않고 거절한다.
    if (toolsets === undefined || !toolsets.includes(CONTROL_PLANE_MCP)) {
      send(response, 409, { error: "the profile conflicts with this connector" });
      return;
    }
    // 정책 hook 이 꺼진 profile 에는 새로 붙이지 않는다. 이미 붙은 플러그인을 다시 설치하는 것은 받고 hook 상태로 PENDING 에 남는다.
    if (!bound.has(plugin) && state.policyHookOff.has(profile)) {
      send(response, 409, { error: "the policy hook plugin is not enabled" });
      return;
    }
    const wasBound = bound.has(plugin);
    const env = envOf(profile);
    const previous = bound.get(plugin);
    let changed = previous?.vault !== vault || previous?.valuesUrl !== valuesUrl;
    // 실제 plugin 처럼 이미 붙은 서버의 `.env` 값이 바뀐 것만 재시작 대기로 본다.
    let envChanged = false;
    for (const field of connector.fields) {
      // 값 받기 주소로 붙이면 `.env` 에 칸 값을 두지 않는다. 실행기가 도구 호출마다 그 주소에서 값을 받는다.
      const value = stored?.values[field.key];
      if (env[field.env] !== value) {
        changed = true;
        envChanged = true;
      }
      if (value === undefined) delete env[field.env];
      else env[field.env] = value;
    }
    const next = toolsets.filter((name) => name !== "no_mcp");
    if (!next.includes(connector.mcp_server)) next.push(connector.mcp_server);
    if (next.join() !== toolsets.join()) changed = true;
    state.apiServerToolsets.set(profile, next);
    bound.set(plugin, valuesUrl === undefined ? { vault } : { vault, valuesUrl });
    state.boundConnectors.set(profile, bound);
    state.policyHookInstalled.add(profile);
    state.connectorRequests.push(`bind ${profile}`);
    const restart = wasBound && envChanged;
    answer(changed, restart, changed && !restart);
  };
  return { envOf, boundServers, vaultValuesValid, bindingInstall };
}
