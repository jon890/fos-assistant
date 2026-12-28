// 로컬 실제 검증 스택의 브라우저 전용 Docker 중계다. Control Plane 이 사용자 브라우저 컨테이너를 만들고 끄는 데만 쓴다.
// compose.yml 이 이 폴더의 파일을 node 컨테이너에 붙여 띄운다. 패키지 의존성은 없다.
// 컨테이너 경로만 넘기고, 만들기는 로컬 브라우저 이미지와 스택의 망, 프로필 루트 아래 붙이기만 받는다.
// 슬롯 여럿이 Docker socket 하나를 함께 쓰므로, 목록과 개별 조작은 이 스택의 망에 붙은 컨테이너로 좁힌다.
import { existsSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import {
  createServer,
  request,
  type Server,
  type ServerResponse,
} from "node:http";
import { RequestBlock, type BlockRequest } from "./request-block.ts";
import { startSandboxProxy } from "./sandbox-proxy.ts";

const SOCKET = "/var/run/docker.sock";
/** 시나리오가 정한 요청 막기를 켜고 끄는 경로다. 회귀 실행기가 이 컨테이너 안에서 부른다. */
const BLOCK_ROUTE = "/request-block";
/** 모의 가게만 여는 브라우저 붙이기를 켜고 끄는 경로다. 모의 가게의 실행기가 이 컨테이너 안에서 부른다. */
const STORE_BROWSER_ROUTE = "/store-browser";
const PORT = Number(process.env.PROXY_PORT ?? "2375");
const POLICY = {
  imagePrefix: process.env.PROXY_IMAGE_PREFIX ?? "",
  network: process.env.PROXY_NETWORK ?? "",
  bindRoot: process.env.PROXY_BIND_ROOT ?? "",
};
/** 이 슬롯의 Control Plane 주소다. 브라우저 컨테이너를 만들 때 환경 변수로 넣는다. */
const BACKEND_ADDRESS = process.env.PROXY_BACKEND_ADDRESS ?? "";

/** 받는 경로다. Control Plane 의 `DockerProxyBrowserRuntime` 이 부르는 것과 같다. */
const ALLOWED: [string, RegExp][] = [
  ["GET", /^\/containers\/json(\?.*)?$/],
  ["POST", /^\/containers\/create(\?.*)?$/],
  ["POST", /^\/containers\/[A-Za-z0-9_.-]+\/(start|stop)(\?.*)?$/],
  ["DELETE", /^\/containers\/[A-Za-z0-9_.-]+(\?.*)?$/],
  ["GET", /^\/containers\/[A-Za-z0-9_.-]+\/json(\?.*)?$/],
];

export function allowed(method: string, url: string): boolean {
  return ALLOWED.some(([m, pattern]) => m === method && pattern.test(url));
}

/** 만들기 본문에서 받는 조건이다. 로컬 브라우저 이미지, 스택의 망, 프로필 루트 아래 붙이기만 받는다. */
export type CreatePolicy = {
  imagePrefix: string;
  network: string;
  bindRoot: string;
};

/**
 * 만들기 본문이 Control Plane 의 브라우저 생성 본문(DockerProxyBrowserRuntime.createBody)과 같은 범위인지 본다.
 * 다른 이미지, 다른 망, 특권, 능력 더하기, 장치, 프로필 루트 밖 붙이기로 컨테이너를 만들지 못하게 한다.
 */
export function allowedCreate(body: string, policy: CreatePolicy): boolean {
  let parsed: { Image?: unknown; HostConfig?: Record<string, unknown> };
  try {
    parsed = JSON.parse(body);
  } catch {
    return false;
  }
  const host = parsed.HostConfig ?? {};
  const binds = Array.isArray(host.Binds) ? host.Binds : [];
  const root = policy.bindRoot.replace(/\/+$/, "") + "/";
  return (
    typeof parsed.Image === "string" &&
    policy.imagePrefix !== "" &&
    parsed.Image.startsWith(policy.imagePrefix) &&
    host.NetworkMode === policy.network &&
    host.Privileged !== true &&
    host.CapAdd === undefined &&
    host.Devices === undefined &&
    host.Mounts === undefined &&
    host.PidMode === undefined &&
    host.IpcMode === undefined &&
    policy.bindRoot !== "" &&
    binds.every(
      (bind) =>
        typeof bind === "string" &&
        bind.startsWith(root) &&
        !bind.includes("/../"),
    )
  );
}

/**
 * 목록 요청의 거르기 조건에 이 스택의 망을 더한다. 다른 슬롯의 Control Plane 이 만든 브라우저 컨테이너는
 * 같은 라벨을 달고 있어, 망으로 좁히지 않으면 남의 컨테이너를 고아로 보고 지운다.
 */
export function scopedListUrl(url: string, network: string): string {
  const parsed = new URL(url, "http://proxy");
  let filters: Record<string, unknown> = {};
  try {
    filters = JSON.parse(parsed.searchParams.get("filters") ?? "{}");
  } catch {
    filters = {};
  }
  filters.network = [network];
  parsed.searchParams.set("filters", JSON.stringify(filters));
  return `${parsed.pathname}${parsed.search}`;
}

/** 만들기 본문의 환경 변수에 이 슬롯의 Control Plane 주소를 넣는다. 같은 이름이 있으면 바꾼다. */
export function withBackendAddress(body: string, address: string): string {
  if (address === "") return body;
  const parsed = JSON.parse(body) as { Env?: string[] };
  const env = (parsed.Env ?? []).filter(
    (entry) => !entry.startsWith("BROWSER_BACKEND_ADDRESS="),
  );
  env.push(`BROWSER_BACKEND_ADDRESS=${address}`);
  parsed.Env = env;
  return JSON.stringify(parsed);
}

/**
 * 시작 스크립트가 이름으로 찾는 `chromium` 앞에 실행기가 준 파일을 읽기 전용으로 붙인다. 이미지는 그대로 둔다.
 * 그 파일은 원래 Chromium 을 모의 가게만 여는 인자로 띄운다.
 */
export function withStoreBrowser(body: string, program: string): string {
  if (program === "") return body;
  const parsed = JSON.parse(body) as { HostConfig: { Mounts?: object[] } };
  // Binds 는 없는 파일을 폴더로 만들어 원래 Chromium 이 뜬다. Mounts 는 만들기가 실패한다
  parsed.HostConfig.Mounts = [
    {
      Type: "bind",
      Source: program,
      Target: "/usr/local/bin/chromium",
      ReadOnly: true,
    },
  ];
  return JSON.stringify(parsed);
}

/** 개별 컨테이너 경로의 id 다. 목록과 만들기 경로면 null 이다. */
export function containerId(url: string): string | null {
  const match = url.match(/^\/containers\/([A-Za-z0-9_.-]+)(\/|\?|$)/);
  return match && match[1] !== "json" && match[1] !== "create"
    ? match[1]
    : null;
}

/** Docker socket 에 요청을 그대로 보낸다. `accepted` 는 Docker 가 받아들인 요청의 답을 돌려주기 전에 기다릴 일이다. */
function forward(
  socketPath: string,
  method: string,
  url: string,
  body: Buffer,
  contentType: string,
  outgoing: ServerResponse,
  accepted: () => Promise<void> = async () => {},
): void {
  const sent = request(
    {
      socketPath,
      method,
      path: url,
      headers: { "content-type": contentType, "content-length": body.length },
    },
    async (answer) => {
      const status = answer.statusCode ?? 502;
      try {
        if (status < 400) await accepted();
      } catch (error) {
        console.error((error as Error).message);
        answer.resume();
        outgoing.writeHead(500).end();
        return;
      }
      outgoing.writeHead(status, answer.headers);
      answer.pipe(outgoing);
    },
  );
  sent.on("error", () => outgoing.writeHead(502).end());
  sent.end(body);
}

/** 그 컨테이너가 이 스택의 망에 붙어 있으면 참이다. 없는 컨테이너는 Docker 가 404 로 답하게 참으로 둔다. */
function onNetwork(
  socketPath: string,
  id: string,
  network: string,
): Promise<boolean> {
  return new Promise((done) => {
    const asked = request(
      { socketPath, method: "GET", path: `/containers/${id}/json` },
      (answer) => {
        const chunks: Buffer[] = [];
        answer.on("data", (chunk: Buffer) => chunks.push(chunk));
        answer.on("end", () => {
          if (answer.statusCode === 404) return done(true);
          try {
            const parsed = JSON.parse(Buffer.concat(chunks).toString("utf-8"));
            done(network in (parsed.NetworkSettings?.Networks ?? {}));
          } catch {
            done(false);
          }
        });
      },
    );
    asked.on("error", () => done(false));
    asked.end();
  });
}

/**
 * 요청 막기를 켜고(PUT) 읽고(GET) 끈다(DELETE). 이 컨테이너 안에서 온 요청만 받는다.
 * 같은 망의 브라우저가 연 화면이 막기를 끄지 못하게 한다.
 */
async function answerBlock(
  block: RequestBlock,
  method: string,
  body: Buffer,
  outgoing: ServerResponse,
): Promise<void> {
  const reply = (status: number, value: unknown) =>
    outgoing
      .writeHead(status, { "content-type": "application/json" })
      .end(JSON.stringify(value));
  try {
    if (method === "PUT")
      await block.on(JSON.parse(body.toString("utf-8")) as BlockRequest);
    if (method === "DELETE") return void reply(200, await block.off());
    reply(200, block.report());
  } catch (error) {
    reply(500, { message: (error as Error).message });
  }
}

/** `storeBrowserFile` 은 붙일 파일의 자리를 적어 두는 곳이다. 이 컨테이너를 새로 만들어도 남는 볼륨이라, 실행기가 끄지 않는 한 실제 사이트를 여는 브라우저로 돌아가지 않는다. */
export function createProxy(
  socketPath: string,
  policy: CreatePolicy,
  backendAddress: string,
  block: RequestBlock,
  storeBrowserFile = "/sandbox-proxy/store-browser",
): Server {
  const storeBrowser = () =>
    existsSync(storeBrowserFile) ? readFileSync(storeBrowserFile, "utf-8") : "";
  return createServer((incoming, outgoing) => {
    const method = incoming.method ?? "GET";
    const url = incoming.url ?? "/";
    const inside =
      [BLOCK_ROUTE, STORE_BROWSER_ROUTE].includes(url) &&
      incoming.socket.remoteAddress === "127.0.0.1" &&
      ["PUT", "GET", "DELETE"].includes(method);
    if (!inside && !allowed(method, url)) {
      outgoing.writeHead(403).end();
      return;
    }
    const chunks: Buffer[] = [];
    incoming.on("data", (chunk: Buffer) => chunks.push(chunk));
    incoming.on("end", async () => {
      let body = Buffer.concat(chunks);
      if (inside && url === STORE_BROWSER_ROUTE) {
        // 여기서 던지면 Hermes 실행 공간의 소켓을 맡은 이 프로세스까지 끝난다
        try {
          if (method === "PUT") {
            const { program } = JSON.parse(body.toString("utf-8"));
            writeFileSync(storeBrowserFile, String(program));
          }
          if (method === "DELETE") rmSync(storeBrowserFile, { force: true });
          outgoing.end(JSON.stringify({ program: storeBrowser() }));
        } catch (error) {
          const { message } = error as Error;
          outgoing.writeHead(500).end(JSON.stringify({ message }));
        }
        return;
      }
      if (inside) return void answerBlock(block, method, body, outgoing);
      const contentType =
        incoming.headers["content-type"] ?? "application/json";
      if (url.startsWith("/containers/create")) {
        if (!allowedCreate(body.toString("utf-8"), policy)) {
          outgoing.writeHead(403).end();
          return;
        }
        body = Buffer.from(
          withStoreBrowser(
            withBackendAddress(body.toString("utf-8"), backendAddress),
            storeBrowser(),
          ),
        );
        forward(socketPath, method, url, body, contentType, outgoing);
        return;
      }
      if (url.startsWith("/containers/json")) {
        forward(
          socketPath,
          method,
          scopedListUrl(url, policy.network),
          body,
          contentType,
          outgoing,
        );
        return;
      }
      const id = containerId(url);
      if (id !== null && !(await onNetwork(socketPath, id, policy.network))) {
        outgoing.writeHead(403).end();
        return;
      }
      const starting = id !== null && /\/start(\?|$)/.test(url);
      // 받는 경로 가운데 읽기와 켜기를 뺀 나머지는 멈추기와 지우기다
      if (id !== null && method !== "GET" && !starting) block.stopping(id);
      forward(
        socketPath,
        method,
        url,
        body,
        contentType,
        outgoing,
        starting ? () => block.started(id) : undefined,
      );
    });
  });
}

if (import.meta.main) {
  const { SANDBOX_IMAGE, SANDBOX_NETWORK, SANDBOX_ROOT } = process.env;
  if (SANDBOX_IMAGE && SANDBOX_NETWORK && SANDBOX_ROOT)
    startSandboxProxy("/sandbox-proxy/docker.sock", {
      image: SANDBOX_IMAGE,
      network: SANDBOX_NETWORK,
      root: SANDBOX_ROOT,
    });
  createProxy(
    SOCKET,
    POLICY,
    BACKEND_ADDRESS,
    new RequestBlock(SOCKET, POLICY.network, "/tmp/request-block.json"),
  ).listen(PORT, "0.0.0.0");
}
