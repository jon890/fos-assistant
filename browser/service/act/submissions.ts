// 탭이 보낸 제출이 아직 서버의 응답을 기다리는지 본다. 저장이나 결제일 수 있다.
// Page.stopLoading 은 맨 위 이동만이 아니라 끼운 프레임의 제출과 앞 화면이 스크립트로 보낸 요청까지 끊는다(2026-12-25 실측).
// 그래서 응답 없는 이동을 끊기 전에 이것을 본다.

import type { ScreenCdp } from "../stream/stream-cdp.ts";

/** 서버의 값을 바꾸지 않는 요청이다. 끊어도 잃는 것이 없다. */
const SAFE = new Set(["GET", "HEAD", "OPTIONS"]);

interface Sent {
  requestId: string;
  frameId?: string;
  type: string;
  request: { method: string };
}

/** 탭 하나의 응답을 기다리는 제출이다. 렌더러가 다른 끼운 프레임도 함께 본다. */
export class Submissions {
  private readonly cdp: ScreenCdp;
  private readonly changed: (sending: boolean) => void;
  /** 연결의 갈래(맨 위 탭은 빈 글자)마다 요청 번호와 그 요청을 보낸 프레임이다. */
  private readonly sent = new Map<string, Map<string, string | undefined>>();
  private sending = false;

  constructor(cdp: ScreenCdp, changed: (sending: boolean) => void) {
    this.cdp = cdp;
    this.changed = changed;
  }

  /** 지켜보기 시작한다. 막힌 탭에서는 답이 늦어 기다리지 않는다. */
  start(session?: string): void {
    for (const [method, params] of [
      ["Network.enable", { maxTotalBufferSize: 0 }],
      [
        "Target.setAutoAttach",
        {
          autoAttach: true,
          waitForDebuggerOnStart: false,
          flatten: true,
          filter: [{ type: "iframe" }, { exclude: true }],
        },
      ],
    ] as const)
      void this.cdp.send(method, params, session).catch(() => {});
  }

  event(
    method: string,
    params: Record<string, unknown>,
    session: string = "",
  ): void {
    const requests = this.sent.get(session);
    switch (method) {
      case "Target.attachedToTarget":
        this.start(String(params.sessionId));
        return;
      case "Target.detachedFromTarget":
        this.sent.delete(String(params.sessionId));
        break;
      case "Network.requestWillBeSent": {
        const { requestId, frameId, type, request } = params as unknown as Sent;
        // 떠난 뒤에도 이어지는 알림(sendBeacon)은 끊기지 않는다. 303 처럼 GET 으로 넘어간 제출은 이미 응답을 받은 것이다
        if (SAFE.has(request.method) || type === "Ping")
          requests?.delete(requestId);
        else if (requests) requests.set(requestId, frameId);
        else this.sent.set(session, new Map([[requestId, frameId]]));
        break;
      }
      case "Network.responseReceived":
      case "Network.loadingFinished":
      case "Network.loadingFailed":
        requests?.delete(String(params.requestId));
        break;
      // 문서가 바뀌거나 없어지면 앞 문서가 보낸 요청의 끝을 알리지 않을 수 있다
      case "Page.frameNavigated": {
        const { id, parentId } = params.frame as {
          id: string;
          parentId?: string;
        };
        if (parentId) this.forget(id);
        else this.sent.clear();
        break;
      }
      case "Page.frameDetached":
        // 다른 렌더러로 옮겨 간 프레임은 없어진 것이 아니다. 그 요청은 옮겨 간 갈래가 끝을 알린다
        if (params.reason !== "swap") this.forget(String(params.frameId));
        break;
      default:
        return;
    }
    const sending = [...this.sent.values()].some((each) => each.size > 0);
    if (sending === this.sending) return;
    this.sending = sending;
    this.changed(sending);
  }

  private forget(frame: string): void {
    for (const requests of this.sent.values())
      for (const [id, from] of requests)
        if (from === frame) requests.delete(id);
  }
}
