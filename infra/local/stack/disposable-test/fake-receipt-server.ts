// 이 HTTP 서버는 topology 검사만 위한 합성 실행이다. 실제 평가/모델 API 가 아니다.
import { createServer } from "node:http";
import { randomUUID } from "node:crypto";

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

if (import.meta.main)
  syntheticReceiptServer(process.env.FIXTURE_GENERATION!).listen(
    8080,
    "127.0.0.1",
  );
