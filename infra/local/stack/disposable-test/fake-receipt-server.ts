// 이 HTTP 서버는 topology 검사만 위한 합성 실행이다. 실제 평가/모델 API 가 아니다.
import { createServer } from "node:http";
import { randomUUID } from "node:crypto";
import { writeFileSync, readFileSync } from "node:fs";
import { once } from "node:events";

const ADDRESS_FILE = "/tmp/fixture-receipt-url";

export function syntheticReceiptServer(generation: string, settleMs = 500) {
  let runId: string | undefined;
  let hidden = true;
  let cleaned = false;
  return createServer(async (request, response) => {
    if (request.method === "POST" && request.url === "/start") {
      let body = "";
      for await (const chunk of request) body += chunk;
      let supplied: unknown;
      try {
        supplied = (JSON.parse(body) as { requestId?: string }).requestId;
      } catch {
        response.writeHead(400).end();
        return;
      }
      if (supplied !== generation || runId) {
        response.writeHead(409).end();
        return;
      }
      runId = randomUUID();
      // 접수한 뒤 응답을 잃는다. 첫 조회도 아직 보이지 않는 상황이다.
      response.destroy();
      setTimeout(() => {
        cleaned = true;
      }, settleMs);
      return;
    }
    if (request.method === "GET" && request.url === "/receipt/" + generation) {
      if (!runId || hidden) {
        if (runId) hidden = false;
        response.writeHead(404).end();
        return;
      }
      response.writeHead(200, { "Content-Type": "application/json" }).end(
        JSON.stringify({
          requestId: generation,
          runId,
          status: cleaned ? "FINISHED" : "ACTIVE",
          cleaned,
        }),
      );
      return;
    }
    response.writeHead(404).end();
  });
}

/** 실제로 할당된 loopback 주소만 파일로 보관한다. 고정 포트나 외부 주소는 쓰지 않는다. */
export async function startSyntheticReceiptRuntime(
  generation: string,
  addressFile = ADDRESS_FILE,
) {
  const server = syntheticReceiptServer(generation);
  server.listen(0, "127.0.0.1");
  await once(server, "listening");
  try {
    const address = server.address();
    if (!address || typeof address === "string" || !address.port)
      throw new Error("synthetic receipt address missing");
    writeFileSync(addressFile, `http://127.0.0.1:${address.port}`, {
      flag: "wx",
      mode: 0o600,
    });
    return server;
  } catch (error) {
    server.close();
    throw error;
  }
}

export function readSyntheticReceiptUrl(addressFile = ADDRESS_FILE): string {
  const url = new URL(readFileSync(addressFile, "utf8"));
  if (
    url.protocol !== "http:" ||
    url.hostname !== "127.0.0.1" ||
    !url.port ||
    url.username ||
    url.password ||
    url.pathname !== "/" ||
    url.search ||
    url.hash
  )
    throw new Error("synthetic receipt address invalid");
  return url.origin;
}

if (import.meta.main)
  await startSyntheticReceiptRuntime(process.env.FIXTURE_GENERATION!);
