import type { CdpSession } from "./cdp.ts";
import { ToolError } from "./errors.ts";

/** 받아 둔 응답 하나. 본문은 부를 때 `Network.getResponseBody` 로 받는다. */
type Captured = { url: string; status: number; done: boolean };

/** 응답 본문을 다시 묻는 간격. */
const RESPONSE_POLL_MS = 50;

/**
 * 탭 하나가 받은 응답을 기억한다(`Network` 사건). `watch` 가 고른 주소의 응답만 기억하고 본문은 부를 때 받는다.
 * 요청을 새로 보내지 않는다. 상품 화면이 따로 부르는 상품 요청과 혜택 요청의 응답을 읽을 때 쓴다(2026-12-01 실측).
 */
export function watchResponses(session: CdpSession, remaining: () => number) {
  const captured = new Map<string, Captured>();
  let keepUrl: (url: URL) => boolean = () => false;
  session.onEvent("Network.responseReceived", (event) => {
    const raw = event?.response?.url;
    if (typeof event?.requestId !== "string" || typeof raw !== "string") return;
    let url: URL;
    try {
      url = new URL(raw);
    } catch {
      return;
    }
    if (!keepUrl(url)) return;
    captured.set(event.requestId, {
      url: raw,
      status: Number(event.response.status),
      done: false,
    });
  });
  session.onEvent("Network.loadingFinished", (event) => {
    const seen = captured.get(event?.requestId);
    if (seen) seen.done = true;
  });
  session.onEvent("Network.loadingFailed", (event) => {
    captured.delete(event?.requestId);
  });

  /** 기억할 주소를 정하고 응답 받기를 켠다. 이동 전에 불러야 받는다. 켜지 못해도 읽기는 잇는다(응답을 기다리다 `null` 이 된다). */
  async function watch(keep: (url: URL) => boolean) {
    keepUrl = keep;
    try {
      await session.send("Network.enable", {}, remaining());
    } catch (error) {
      if (error instanceof ToolError && error.handoff) throw error;
    }
  }

  /** `want` 가 고른 다 받은 응답 가운데 마지막 것의 본문 글. `waitMs` 안에 없거나 본문을 받지 못하면 `null` 이다. */
  async function response(
    want: (url: URL) => boolean,
    waitMs: number,
  ): Promise<string | null> {
    const until = Date.now() + Math.min(waitMs, remaining());
    while (true) {
      const found = [...captured]
        .filter(
          ([, seen]) =>
            seen.done && seen.status === 200 && want(new URL(seen.url)),
        )
        .at(-1);
      if (found) {
        try {
          const body = await session.send<{
            body?: unknown;
            base64Encoded?: unknown;
          }>("Network.getResponseBody", { requestId: found[0] }, remaining());
          if (typeof body?.body !== "string") return null;
          return body.base64Encoded === true
            ? Buffer.from(body.body, "base64").toString("utf8")
            : body.body;
        } catch (error) {
          // 사람이 브라우저를 넘겨받았으면 그대로 넘긴다. 본문이 이미 버려진 응답은 받지 못한 것으로 본다.
          if (error instanceof ToolError && error.handoff) throw error;
          return null;
        }
      }
      if (Date.now() >= until) return null;
      await Bun.sleep(
        Math.min(RESPONSE_POLL_MS, Math.max(1, until - Date.now())),
      );
    }
  }

  return { watch, response };
}
