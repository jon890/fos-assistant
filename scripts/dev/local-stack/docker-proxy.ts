// 로컬 실제 검증 스택의 브라우저 전용 Docker 중계다. Control Plane 이 사용자 브라우저 컨테이너를 만들고 끄는 데만 쓴다.
// `scripts/dev/local-stack.ts` 가 node 컨테이너 안에서 이 파일 하나로 띄운다. 의존성은 없다.
// 운영의 중계처럼 정책을 다 보지 않는다. 컨테이너 경로만 넘기고, 만들기는 로컬 브라우저 이미지만 받는다.
import { createServer, request } from "node:http";

const SOCKET = "/var/run/docker.sock";
const PORT = Number(process.env.PROXY_PORT ?? "2375");
const IMAGE_PREFIX = process.env.PROXY_IMAGE_PREFIX ?? "";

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

/** 만들기 본문의 이미지가 로컬 브라우저 이미지인지 본다. 다른 이미지로 컨테이너를 만들지 못하게 한다. */
export function allowedCreate(body: string, prefix: string): boolean {
  try {
    const parsed = JSON.parse(body) as { Image?: unknown };
    return (
      typeof parsed.Image === "string" &&
      prefix !== "" &&
      parsed.Image.startsWith(prefix)
    );
  } catch {
    return false;
  }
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
        !allowedCreate(body.toString("utf-8"), IMAGE_PREFIX)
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
