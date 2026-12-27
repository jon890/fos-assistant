// 요청의 서명을 확인한다. 거절한 요청은 동작을 시작하지 않는다.
//
// 순서: 열쇠가 없으면 no_key, 머리가 모자라거나 서명이 다르면 bad_auth,
// 시각이 앞뒤 60초 밖이거나 서비스가 뜬 시각보다 앞이거나 이미 본 한 번만 쓰는 값이면 stale_request 다.
// 한 번만 쓰는 값은 그 요청의 시각에 60초를 더한 때까지 기억한다. 받아들일 수 있는 시각의 요청은 늘 기억 안에 있다.

import {
  CALLER,
  CLOCK_SKEW_MS,
  type ErrorCode,
  HEADERS,
  MAX_DEADLINE_MS,
  NONCE,
  authKey,
  sameSignature,
  signRequest,
} from "./protocol.ts";

export interface IncomingParts {
  method: string;
  path: string;
  headers: Record<string, string | string[] | undefined>;
  body: Buffer;
}

export type Verdict =
  | { ok: true; caller: string; nonce: string; deadlineMs: number }
  | { ok: false; code: ErrorCode; nonce?: string };

function header(
  headers: IncomingParts["headers"],
  name: string,
): string | undefined {
  const value = headers[name];
  return typeof value === "string" ? value : undefined;
}

export class RequestVerifier {
  private readonly key: Buffer | null;
  private readonly startedAt: number;
  private readonly clock: () => number;
  /** 한 번만 쓰는 값과 잊어도 되는 때다. */
  private readonly seen = new Map<string, number>();

  /** key 는 컨테이너 열쇠다. 서명은 그 열쇠에서 만든 서명 열쇠로 확인한다. */
  constructor(key: Buffer | null, clock: () => number = Date.now) {
    this.key = key === null ? null : authKey(key);
    this.clock = clock;
    this.startedAt = clock();
  }

  get hasKey(): boolean {
    return this.key !== null;
  }

  verify(request: IncomingParts): Verdict {
    if (this.key === null) return { ok: false, code: "no_key" };
    const time = header(request.headers, HEADERS.time);
    const nonce = header(request.headers, HEADERS.nonce);
    const caller = header(request.headers, HEADERS.caller);
    const deadline = header(request.headers, HEADERS.deadline);
    const signature = header(request.headers, HEADERS.signature);
    if (
      time === undefined ||
      nonce === undefined ||
      caller === undefined ||
      deadline === undefined ||
      signature === undefined
    ) {
      return { ok: false, code: "bad_auth" };
    }
    if (
      !/^\d{1,15}$/.test(time) ||
      !NONCE.test(nonce) ||
      !CALLER.test(caller) ||
      !/^\d{1,9}$/.test(deadline)
    ) {
      return { ok: false, code: "bad_auth" };
    }
    const expected = signRequest(this.key, {
      method: request.method,
      path: request.path,
      caller,
      time,
      deadline,
      nonce,
      body: request.body,
    });
    if (!sameSignature(expected, signature))
      return { ok: false, code: "bad_auth" };
    // 여기부터는 맞는 열쇠로 서명한 요청이다. 응답에 서명을 붙일 수 있게 nonce 를 함께 돌려준다
    const now = this.clock();
    const sent = Number(time);
    this.forget(now);
    if (
      Math.abs(now - sent) > CLOCK_SKEW_MS ||
      sent < this.startedAt ||
      this.seen.has(nonce)
    ) {
      return { ok: false, code: "stale_request", nonce };
    }
    this.seen.set(nonce, sent + CLOCK_SKEW_MS);
    const deadlineMs = Math.min(Math.max(Number(deadline), 1), MAX_DEADLINE_MS);
    return { ok: true, caller, nonce, deadlineMs };
  }

  /** 기억하는 한 번만 쓰는 값의 수다. 테스트가 본다. */
  get remembered(): number {
    return this.seen.size;
  }

  private forget(now: number): void {
    for (const [nonce, until] of this.seen) {
      if (until < now) this.seen.delete(nonce);
    }
  }
}
