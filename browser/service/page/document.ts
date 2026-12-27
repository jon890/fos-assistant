import type { CDPSession, Protocol } from "playwright-core";
import { allowSite, ScreenFailure, type SiteRules } from "../server/sites.ts";
import { DeadlineExceeded } from "../server/operations.ts";

export function checkedDocument(input: string, rules: SiteRules) {
  allowSite(input, rules);
  const url = new URL(input);
  if (
    url.protocol !== "https:" ||
    url.port ||
    url.username ||
    url.password ||
    url.href.includes("#")
  ) {
    throw new ScreenFailure("blocked_site");
  }
  return url.href;
}

type Paused = Protocol.Fetch.requestPausedPayload;
export function documentRequest(event: Paused, frame: string, url: string) {
  return (
    event.frameId === frame &&
    event.resourceType === "Document" &&
    !!event.requestId &&
    event.request.method === "GET" &&
    event.request.url === url
  );
}

function header(
  headers: Protocol.Fetch.HeaderEntry[],
  name: string,
  limit: number,
) {
  const value = headers.find((h) => h.name.toLowerCase() === name)?.value;
  return value?.trim() && value.length <= limit ? value : undefined;
}

/** 멈춘 첫 응답만 읽는다. 호출자는 성공과 실패 모두에서 탭을 닫아 가로챈 응답을 폐기한다. */
export async function firstDocument(
  session: CDPSession,
  url: string,
  signal: AbortSignal,
) {
  const { frameTree } = await session.send("Page.getFrameTree");
  const frame = frameTree.frame.id;
  await session.send("Network.setBypassServiceWorker", { bypass: true });
  await session.send("Emulation.setScriptExecutionDisabled", { value: true });
  await session.send("Fetch.enable", {
    patterns: [{ requestStage: "Request" }, { requestStage: "Response" }],
  });
  signal.throwIfAborted();
  const request = Promise.withResolvers<Paused>();
  const response = Promise.withResolvers<Paused>();
  // 탐색 실패가 응답 대기보다 먼저 올 수도 있다.
  void response.promise.catch(() => {});
  let first = true;
  const paused = (event: Paused) => {
    (first ? request : response).resolve(event);
    first = false;
  };
  const fail = (reason: Error) => {
    request.reject(reason);
    response.reject(reason);
  };
  const abort = () => fail(new DeadlineExceeded());
  session.on("Fetch.requestPaused", paused);
  signal.addEventListener("abort", abort, { once: true });
  try {
    void session.send("Page.navigate", { url }).then(
      (result) => {
        if (result.errorText) fail(new ScreenFailure("page_unreachable"));
      },
      () => fail(new ScreenFailure("page_unreachable")),
    );
    const initial = await request.promise;
    if (
      !documentRequest(initial, frame, url) ||
      initial.responseStatusCode ||
      initial.responseErrorReason
    )
      throw new ScreenFailure("blocked_site");
    await session.send("Fetch.continueRequest", {
      requestId: initial.requestId,
    });
    const result = await response.promise;
    if (
      !documentRequest(result, frame, url) ||
      result.requestId !== initial.requestId
    )
      throw new ScreenFailure("blocked_site");
    const status = result.responseStatusCode;
    if (!status || status < 100 || status > 599)
      throw new ScreenFailure("page_unreachable");
    const headers = result.responseHeaders ?? [];
    const base = { beforeUrl: url, afterUrl: result.request.url, status };
    if (status >= 300 && status < 400)
      return { ...base, location: header(headers, "location", 2048) };
    const contentType = header(headers, "content-type", 256);
    if (
      status !== 200 ||
      !["text/html", "application/xhtml+xml"].includes(
        contentType?.split(";")[0].trim().toLowerCase() ?? "",
      )
    )
      return base;
    const { stream } = await session.send("Fetch.takeResponseBodyAsStream", {
      requestId: result.requestId,
    });
    const chunks: Buffer[] = [];
    let total = 0;
    for (;;) {
      signal.throwIfAborted();
      const chunk = await session.send("IO.read", {
        handle: stream,
        size: 64 * 1024,
      });
      const bytes = Buffer.from(
        chunk.data,
        chunk.base64Encoded ? "base64" : "utf8",
      );
      total += bytes.length;
      if (total > 2_000_000) throw new ScreenFailure("too_large");
      chunks.push(bytes);
      if (chunk.eof) break;
    }
    return {
      ...base,
      htmlBase64: Buffer.concat(chunks, total).toString("base64"),
      contentType,
    };
  } finally {
    session.off("Fetch.requestPaused", paused);
    signal.removeEventListener("abort", abort);
  }
}
