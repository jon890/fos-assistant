// 로컬 실제 검증 스택의 브라우저 전용 Docker 중계다. Control Plane 이 사용자 브라우저 컨테이너를 만들고 끄는 데만 쓴다.
// `infra/local/local-stack.ts` 가 node 컨테이너 안에서 이 파일 하나로 띄운다. 의존성은 없다.
// 컨테이너 경로만 넘기고, 만들기는 로컬 브라우저 이미지와 스택의 망, 프로필 루트 아래 붙이기만 받는다.
// 슬롯 여럿이 Docker socket 하나를 함께 쓰므로, 목록과 개별 조작은 이 스택의 망에 붙은 컨테이너로 좁힌다.
import { createServer, request, type ServerResponse } from "node:http";
import { startSandboxProxy } from "./sandbox-proxy.ts";

const SOCKET = "/var/run/docker.sock";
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

/** 개별 컨테이너 경로의 id 다. 목록과 만들기 경로면 null 이다. */
export function containerId(url: string): string | null {
  const match = url.match(/^\/containers\/([A-Za-z0-9_.-]+)(\/|\?|$)/);
  return match && match[1] !== "json" && match[1] !== "create"
    ? match[1]
    : null;
}

/** Docker socket 에 요청을 그대로 보낸다. */
function forward(
  method: string,
  url: string,
  body: Buffer,
  contentType: string,
  outgoing: ServerResponse,
): void {
  const sent = request(
    {
      socketPath: SOCKET,
      method,
      path: url,
      headers: { "content-type": contentType, "content-length": body.length },
    },
    (answer) => {
      outgoing.writeHead(answer.statusCode ?? 502, answer.headers);
      answer.pipe(outgoing);
    },
  );
  sent.on("error", () => outgoing.writeHead(502).end());
  sent.end(body);
}

/** 그 컨테이너가 이 스택의 망에 붙어 있으면 참이다. 없는 컨테이너는 Docker 가 404 로 답하게 참으로 둔다. */
function onNetwork(id: string, network: string): Promise<boolean> {
  return new Promise((done) => {
    const asked = request(
      { socketPath: SOCKET, method: "GET", path: `/containers/${id}/json` },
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

if (import.meta.main) {
  const { SANDBOX_IMAGE, SANDBOX_NETWORK, SANDBOX_ROOT } = process.env;
  if (SANDBOX_IMAGE && SANDBOX_NETWORK && SANDBOX_ROOT)
    startSandboxProxy("/sandbox-proxy/docker.sock", {
      image: SANDBOX_IMAGE,
      network: SANDBOX_NETWORK,
      root: SANDBOX_ROOT,
    });
  createServer((incoming, outgoing) => {
    const method = incoming.method ?? "GET";
    const url = incoming.url ?? "/";
    if (!allowed(method, url)) {
      outgoing.writeHead(403).end();
      return;
    }
    const chunks: Buffer[] = [];
    incoming.on("data", (chunk: Buffer) => chunks.push(chunk));
    incoming.on("end", async () => {
      let body = Buffer.concat(chunks);
      const contentType =
        incoming.headers["content-type"] ?? "application/json";
      if (url.startsWith("/containers/create")) {
        if (!allowedCreate(body.toString("utf-8"), POLICY)) {
          outgoing.writeHead(403).end();
          return;
        }
        body = Buffer.from(
          withBackendAddress(body.toString("utf-8"), BACKEND_ADDRESS),
        );
        forward(method, url, body, contentType, outgoing);
        return;
      }
      if (url.startsWith("/containers/json")) {
        forward(
          method,
          scopedListUrl(url, POLICY.network),
          body,
          contentType,
          outgoing,
        );
        return;
      }
      const id = containerId(url);
      if (id !== null && !(await onNetwork(id, POLICY.network))) {
        outgoing.writeHead(403).end();
        return;
      }
      forward(method, url, body, contentType, outgoing);
    });
  }).listen(PORT, "0.0.0.0");
}
