// 기본 플러그인의 계약이다. 새 플러그인은 `defineConnector` 에 선언과 도구, 클라이언트를 넘기고, 시작과 도구 등록, 오류 감싸기는 여기가 맡는다.
// 이 자리에는 node_modules 가 없으므로 npm 패키지를 import 하지 않는다. MCP SDK 는 플러그인이 `sdk` 로 넘긴다.
import { serveWithoutProxy, startServer } from "../runtime/mcp-runtime.ts";
import type { createConnectorReport } from "./errors.ts";

/** `assistant.json` 에서 공통 구현이 읽는 칸이다. 파일을 그대로 import 해 넘긴다. */
export type ConnectorManifest = {
  id: string;
  tools: Record<string, { description: string; risk: string }>;
  verify: { tool: string };
};

/** 도구 입력의 칸 하나다. zod 스키마가 갖춘 Standard Schema 의 타입 자리만 읽어 zod 를 import 하지 않는다. */
type Field = {
  readonly "~standard": { readonly types?: { readonly output: unknown } };
};
export type ToolShape = Record<string, Field>;
type Output<F extends Field> = NonNullable<F["~standard"]["types"]>["output"];
type OptionalKeys<Shape extends ToolShape> = {
  [Key in keyof Shape]: undefined extends Output<Shape[Key]> ? Key : never;
}[keyof Shape];
/** 도구가 받는 입력이다. `undefined` 가 될 수 있는 칸은 없어도 되는 칸이다. */
export type ToolInput<Shape extends ToolShape> = {
  [Key in Exclude<keyof Shape, OptionalKeys<Shape>>]: Output<Shape[Key]>;
} & { [Key in OptionalKeys<Shape>]?: Output<Shape[Key]> };

/** 도구 하나를 등록한다. 설명과 읽기 표시는 선언에서 오므로 이름과 입력, 할 일만 준다. */
export type RegisterTool<Call> = <Shape extends ToolShape>(
  name: string,
  schema: Shape,
  run: (input: ToolInput<Shape>, call: Call) => Promise<unknown>,
) => void;

type ToolServer<Transport> = {
  registerTool(
    name: string,
    config: {
      description: string;
      /** 플러그인이 넘긴 스키마를 그대로 건넨다. SDK 의 스키마 타입은 zod 를 써야 적을 수 있다. */
      inputSchema: never;
      annotations: { readOnlyHint?: boolean };
    },
    run: (input: never) => Promise<unknown>,
  ): unknown;
  connect(transport: Transport): Promise<void>;
};

/** 새 플러그인을 만드는 사람이 채우는 것이다. */
export type ConnectorDefinition<Options, Call, Transport, Server> = {
  manifest: ConnectorManifest;
  /** `createConnectorReport` 로 만든 오류 처리다. */
  report: ReturnType<typeof createConnectorReport>;
  minimumBunVersion: readonly [number, number, number];
  /** 플러그인의 `node_modules` 에 있는 MCP SDK 의 두 클래스다. */
  sdk: {
    McpServer: new (info: { name: string; version: string }) => Server;
    StdioServerTransport: new () => Transport;
  };
  /**
   * 서버 하나가 쓸 설정을 읽고, 도구 호출마다 부를 함수를 돌려준다. 그 함수가 만든 값이 도구의 `call` 이다.
   * 토큰과 전체 시간 상한은 호출마다 새로 만드는 값에만 둔다. 여기서 자격 증명을 요구하지 않아야 값 없이 떠서 도구 목록을 낸다.
   */
  openClient: (options?: Options) => () => Call;
  /** 도구 묶음을 등록하는 함수들이다. 도구 목록의 순서가 이 순서다. */
  tools: ReadonlyArray<(register: RegisterTool<Call>) => void>;
};

/**
 * 묶음 파일의 진입점이다. Bun 하한을 확인하고 프록시 없는 프로세스에서 서버를 표준 입출력에 잇는다.
 * 도구 등록이 `defineConnector` 의 계약과 달라 서버를 직접 만드는 플러그인도 시작은 이 함수로 한다.
 */
export function startConnector<Transport>(options: {
  report: { service: string; logStartFailure: (error: unknown) => void };
  minimumBunVersion: readonly [number, number, number];
  StdioServerTransport: new () => Transport;
  createServer: () => { connect(transport: Transport): Promise<void> };
}) {
  return startServer({
    service: options.report.service,
    minimumBunVersion: options.minimumBunVersion,
    run: () =>
      serveWithoutProxy(() =>
        options.createServer().connect(new options.StdioServerTransport()),
      ),
    logStartFailure: options.report.logStartFailure,
  });
}

export function defineConnector<
  Options,
  Call,
  Transport,
  Server extends ToolServer<Transport>,
>(definition: ConnectorDefinition<Options, Call, Transport, Server>) {
  const { manifest, report, sdk } = definition;

  /** 값 없이 떠서 도구 목록을 낸다. */
  function createServer(options?: Options): Server {
    const server = new sdk.McpServer({
      name: `fos-${manifest.id}`,
      version: "1.0.0",
    });
    const openCall = definition.openClient(options);
    const register: RegisterTool<Call> = (name, schema, run) => {
      const declared = manifest.tools[name];
      if (!declared) throw new Error(`assistant.json 에 없는 도구다: ${name}`);
      server.registerTool(
        name,
        {
          description: declared.description,
          inputSchema: schema as never,
          annotations: declared.risk === "READ" ? { readOnlyHint: true } : {},
        },
        // SDK 가 바로 위 스키마로 확인한 값만 넘긴다.
        (input) => report.guard(name, () => run(input, openCall())),
      );
    };
    for (const registerTools of definition.tools) registerTools(register);
    return server;
  }

  const start = () =>
    startConnector({
      report,
      minimumBunVersion: definition.minimumBunVersion,
      StdioServerTransport: sdk.StdioServerTransport,
      createServer: () => createServer(),
    });

  return { createServer, start };
}
