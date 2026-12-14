// 로컬 실제 검증 스택의 브라우저 전용 Docker 중계다. Control Plane 이 사용자 브라우저 컨테이너를 만들고 끄는 데만 쓴다.
// `scripts/dev/local-stack.ts` 가 node 컨테이너 안에서 이 파일 하나로 띄운다. 의존성은 없다.
// 컨테이너 경로만 넘기고, 만들기는 로컬 브라우저 이미지와 스택의 망, 프로필 루트 아래 붙이기만 받는다.
import { createServer, request } from "node:http";

const SOCKET = "/var/run/docker.sock";
const PORT = Number(process.env.PROXY_PORT ?? "2375");
const POLICY = {
  imagePrefix: process.env.PROXY_IMAGE_PREFIX ?? "",
  network: process.env.PROXY_NETWORK ?? "",
  bindRoot: process.env.PROXY_BIND_ROOT ?? "",
};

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

if (import.meta.main) {
  createServer((incoming, outgoing) => {
    const method = incoming.method ?? "GET";
    const url = incoming.url ?? "/";
    if (!allowed(method, url)) {
      outgoing.writeHead(403).end();
      return;
    }
    const chunks: Buffer[] = [];
    incoming.on("data", (chunk: Buffer) => chunks.push(chunk));
    incoming.on("end", () => {
      const body = Buffer.concat(chunks);
      if (
        url.startsWith("/containers/create") &&
        !allowedCreate(body.toString("utf-8"), POLICY)
      ) {
        outgoing.writeHead(403).end();
        return;
      }
      const forward = request(
        {
          socketPath: SOCKET,
          method,
          path: url,
          headers: {
            "content-type":
              incoming.headers["content-type"] ?? "application/json",
            "content-length": body.length,
          },
        },
        (answer) => {
          outgoing.writeHead(answer.statusCode ?? 502, answer.headers);
          answer.pipe(outgoing);
        },
      );
      forward.on("error", () => outgoing.writeHead(502).end());
      forward.end(body);
    });
  }).listen(PORT, "0.0.0.0");
}
