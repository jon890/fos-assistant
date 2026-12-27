// 합성 브라우저 컨테이너 안에서만 실행한다. 서비스 연결과 별도로 열린 창과 확인 창을 관찰한다.
import assert from "node:assert/strict";
import { randomBytes } from "node:crypto";
import { once } from "node:events";
import { setTimeout as delay } from "node:timers/promises";
import {
  HEADERS,
  authKey,
  signRequest,
  signResponse,
} from "/usr/local/lib/browser-service/server/protocol.ts";
import { limits } from "/usr/local/lib/browser-service/page/read-values.ts";
import {
  openLogin,
  sealLogin,
} from "/usr/local/lib/browser-service/login/login-codec.ts";

const port = Number(process.env.PROBE_PORT);
const addr = process.env.PROBE_ADDRESS;
const containerKey = Buffer.from(process.env.PROBE_KEY, "base64");
const key = authKey(containerKey);
const internalCdp = "http://127.0.0.1:" + (port + 1);
const service = "http://" + addr + ":" + (port + 2);
// blockedSites 는 앞 단계의 Control Plane 이 아직 보내는 칸이다. 서비스가 읽지 않고 받는지 함께 본다(REQ13).
const rules = {
  blockedSites: [],
  ownedSites: [],
  pluginTabs: [],
  excludedTabIds: [],
  busyRootTabIds: { relay: [], login: [] },
};
const site = process.env.PROBE_SITE;
async function call(op, data, caller = "tool", deadline = 5000) {
  const method = data === undefined ? "GET" : "POST";
  const sealed = op.startsWith("login.");
  const parts = {
    method,
    path: "/v1/" + op,
    caller,
    time: String(Date.now()),
    deadline: String(deadline),
    nonce: randomBytes(12).toString("base64url"),
    body: "",
  };
  if (data !== undefined)
    parts.body = JSON.stringify(
      sealed ? sealLogin(containerKey, parts, "request", data) : data,
    );
  const headers = Object.fromEntries(
    ["time", "deadline", "nonce", "caller"].map((name) => [
      HEADERS[name],
      parts[name],
    ]),
  );
  headers[HEADERS.signature] = signRequest(key, parts);
  const response = await fetch(service + parts.path, {
    method,
    body: data === undefined ? undefined : parts.body,
    headers,
    signal: AbortSignal.timeout(deadline + 2000),
  });
  const text = await response.text();
  assert.equal(
    response.headers.get(HEADERS.signature),
    signResponse(key, parts.nonce, response.status, text),
  );
  const envelope = JSON.parse(text);
  if (sealed && envelope.ok) {
    assert.doesNotMatch(text, /probe-display-(?:name|title)/);
    envelope.result = openLogin(
      containerKey,
      parts,
      "response",
      Buffer.from(JSON.stringify(envelope.result)),
    );
  }
  return envelope;
}

/** 같은 동작을 times 번 부른 시간의 중앙값(ms)이다. */
async function median(work, times = 10) {
  const taken = [];
  for (let i = 0; i < times; i++) {
    const start = performance.now();
    await work();
    taken.push(performance.now() - start);
  }
  taken.sort((a, b) => a - b);
  return (
    Math.round(
      ((taken[Math.floor((times - 1) / 2)] +
        taken[Math.ceil((times - 1) / 2)]) /
        2) *
        10,
    ) / 10
  );
}

async function cdp(path) {
  const ws = new WebSocket("ws://127.0.0.1:" + (port + 1) + path);
  await once(ws, "open", { signal: AbortSignal.timeout(5000) });
  let sequence = 0;
  const pending = new Map();
  const events = new EventTarget();
  ws.onmessage = ({ data }) => {
    const msg = JSON.parse(data);
    if (msg.id !== undefined) pending.get(msg.id)?.(msg);
    else
      events.dispatchEvent(new CustomEvent(msg.method, { detail: msg.params }));
  };
  async function send(method, params = {}) {
    const id = ++sequence;
    const answer = Promise.withResolvers();
    pending.set(id, answer.resolve);
    const timer = setTimeout(
      () => answer.reject(new Error(method + " 마감")),
      6000,
    );
    try {
      ws.send(JSON.stringify({ id, method, params }));
      const msg = await answer.promise;
      if (msg.error) throw new Error(method + " " + msg.error.code);
      return msg.result;
    } finally {
      clearTimeout(timer);
      pending.delete(id);
    }
  }
  async function evaluate(expression, contextId) {
    const reply = await send("Runtime.evaluate", {
      expression,
      contextId,
      awaitPromise: true,
      returnByValue: true,
      userGesture: true,
    });
    assert.equal(reply.exceptionDetails?.text, undefined);
    return reply.result.value;
  }
  return { send, evaluate, events, close: () => ws.close() };
}

// probe.ts 가 이 파일 뒤에 검사 파일을 붙여 한 모듈로 돌린다. 여기서 내보내는 이름은 붙인 파일이 그대로 쓴다.
export { call, cdp, delay, internalCdp, limits, median, rules, site };
