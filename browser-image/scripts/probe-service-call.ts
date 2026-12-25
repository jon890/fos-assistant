// backend 자리에서 브라우저 서비스를 서명해 부른다.

/** 서비스 동작마다 이 검사가 읽는 결과 칸이다. */
export type ServiceResults = {
  ready: { chromium: boolean; operations: string[] };
  "startup.trim": { closed: number };
  "screen.tabs": { currentTabId?: string };
  "screen.read": { documentUrl: string; page?: { url?: string } };
  "screen.screenshot": { imageBase64?: string };
};
/** SERVICE_CALL 의 출력이다. 닿지 못하면 error 만 있다. */
export type ServiceAnswer<Result> = {
  status?: number;
  body?: { code?: string; result?: Result };
  signed?: boolean;
  verified?: boolean;
  error?: string;
};

// 브라우저 서비스를 backend 자리에서 부른다. 서명은 이미지 안의 서비스 원본(protocol.ts)으로 만든다.
// PROBE_MODE 가 signed 면 맞는 열쇠, wrong_key 면 다른 열쇠, unsigned 면 서명 머리 없이 보낸다.
// 응답 서명은 늘 맞는 열쇠로 확인한다.
export const SERVICE_CALL = String.raw`
const { HEADERS, authKey, signRequest, signResponse } = await import("/usr/local/lib/browser-service/protocol.ts");
const { randomBytes } = await import("node:crypto");
const address = process.env.PROBE_ADDRESS, port = Number(process.env.PROBE_PORT) + 2;
const op = process.env.PROBE_OP, method = process.env.PROBE_METHOD, mode = process.env.PROBE_MODE;
const realKey = Buffer.from(process.env.PROBE_KEY || "", "base64");
const key = mode === "wrong_key" ? randomBytes(32) : realKey;
const path = "/v1/" + op, body = method === "GET" ? "" : process.env.PROBE_BODY ?? "{}";
const parts = { method, path, caller: "system", time: String(Date.now()), deadline: "10000", nonce: randomBytes(12).toString("base64url"), body };
const headers = mode === "unsigned" ? {} : {
  [HEADERS.time]: parts.time, [HEADERS.nonce]: parts.nonce, [HEADERS.caller]: parts.caller, [HEADERS.deadline]: parts.deadline,
  [HEADERS.signature]: signRequest(authKey(key), parts),
};
try {
  const response = await fetch("http://" + address + ":" + port + path, { method, headers, body: method === "GET" ? undefined : body, signal: AbortSignal.timeout(15000) });
  const text = await response.text();
  const signature = response.headers.get(HEADERS.signature);
  const verified = signature !== null && realKey.length === 32 && signResponse(authKey(realKey), parts.nonce, response.status, text) === signature;
  console.log(JSON.stringify({ status: response.status, body: JSON.parse(text), signed: signature !== null, verified }));
} catch (error) {
  console.log(JSON.stringify({ error: error.cause?.code ?? error.name }));
}
`;
