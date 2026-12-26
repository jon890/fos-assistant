// 브라우저 서비스가 서명한 요청만 받고, 두 동작을 옮기기 전 규칙대로 하며, 정한 칸만 기록하는지 확인한다.

import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { randomBytes } from "node:crypto";
import {
  lstatSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  readdirSync,
  rmSync,
  statSync,
  symlinkSync,
  writeFileSync,
} from "node:fs";
import { createServer, type Server } from "node:http";
import { type AddressInfo } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test, { type TestContext } from "node:test";
import {
  ActionLog,
  type ActionEntry,
  FIELDS,
  expired,
  logFiles,
} from "../service/action-log.ts";
import { RequestVerifier } from "../service/auth.ts";
import {
  type CdpHttp,
  ChromiumUnreachable,
  type CdpPage,
  cdpHttp,
  sourceCommit,
  trimStartup,
} from "../service/operations.ts";
import {
  HEADERS,
  OPERATIONS,
  authKey,
  parseKey,
  sealKey,
  signRequest,
  signResponse,
  sameSignature,
} from "../service/protocol.ts";
import { filledValues } from "../service/filled-values.ts";
import { DialogGuard } from "../service/dialog-guard.ts";
import { FRESH_MS, QUIET_MS, ReceivedFiles } from "../service/files.ts";
import type { LoginService } from "../service/login-service.ts";
import type { ScreenService } from "../service/screen-service.ts";
import {
  HEALTH_PATH,
  type ServiceOptions,
  createService,
  readKeyFromFd,
} from "../service/server.ts";

const SERVER_SCRIPT = new URL("../service/server.ts", import.meta.url).pathname;
const signing = JSON.parse(
  readFileSync(
    new URL("./fixtures/service/signing.json", import.meta.url),
    "utf8",
  ),
);
const responses = JSON.parse(
  readFileSync(
    new URL("./fixtures/service/responses.json", import.meta.url),
    "utf8",
  ),
);

function tempDir(t: TestContext): string {
  const directory = mkdtempSync(join(tmpdir(), "browser-service-"));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  return directory;
}

test("서명 견본의 요청 서명과 응답 서명이 견본 열쇠로 다시 만들어진다(Control Plane 과 같은 계약)", () => {
  const key = parseKey(signing.key)!;
  assert.equal(authKey(key).toString("hex"), signing.authKeyHex);
  assert.equal(sealKey(key).toString("hex"), signing.sealKeyHex);
  const { signature, ...parts } = signing.request;
  assert.equal(signRequest(authKey(key), parts), signature);
  const response = signing.response;
  assert.equal(
    signResponse(authKey(key), response.nonce, response.status, response.body),
    response.signature,
  );
  assert.deepEqual(JSON.parse(response.body), responses.ready.body);
});

test("열쇠 파일 글은 32바이트 base64 만 열쇠로 읽는다", () => {
  assert.equal(parseKey(`${signing.key}\n`)?.length, 32);
  assert.equal(parseKey(""), null);
  assert.equal(parseKey(randomBytes(16).toString("base64")), null);
  assert.equal(parseKey("not base64!!"), null);
});

test("견본의 동작 목록이 서비스 원본의 목록과 같다", () => {
  assert.deepEqual(
    responses.ready.body.result.operations,
    Object.keys(OPERATIONS),
  );
});

/** 요청 머리를 만든다. 바꿀 값만 덮어쓴다. */
function signed(
  key: Buffer,
  {
    method = "GET",
    path = "/v1/ready",
    body = "",
    time = Date.now(),
    deadline = "5000",
    caller = "system",
    nonce = randomBytes(12).toString("base64url"),
  } = {},
) {
  const parts = {
    method,
    path,
    caller,
    time: String(time),
    deadline,
    nonce,
    body,
  };
  return {
    parts,
    headers: {
      [HEADERS.time]: parts.time,
      [HEADERS.nonce]: nonce,
      [HEADERS.caller]: caller,
      [HEADERS.deadline]: deadline,
      [HEADERS.signature]: signRequest(authKey(key), parts),
    } as Record<string, string>,
  };
}

test("서명 확인: 맞는 요청만 통하고, 열쇠 없음, 다른 열쇠, 바꾼 본문, 바꾼 마감, 머리 빠짐은 거절된다", () => {
  const key = randomBytes(32);
  let now = 1_000_000;
  const verifier = new RequestVerifier(key, () => now);
  now += 1000;
  const good = signed(key, {
    method: "POST",
    path: "/v1/startup.trim",
    body: "{}",
    time: now,
  });
  assert.deepEqual(
    new RequestVerifier(null).verify({
      method: "POST",
      path: "/v1/startup.trim",
      headers: good.headers,
      body: Buffer.from("{}"),
    }),
    { ok: false, code: "no_key" },
  );
  const other = signed(randomBytes(32), {
    method: "POST",
    path: "/v1/startup.trim",
    body: "{}",
    time: now,
  });
  assert.equal(
    verifier.verify({
      method: "POST",
      path: "/v1/startup.trim",
      headers: other.headers,
      body: Buffer.from("{}"),
    }).ok,
    false,
  );
  assert.deepEqual(
    verifier.verify({
      method: "POST",
      path: "/v1/startup.trim",
      headers: good.headers,
      body: Buffer.from('{"a":1}'),
    }),
    { ok: false, code: "bad_auth" },
  );
  assert.deepEqual(
    verifier.verify({
      method: "POST",
      path: "/v1/startup.trim",
      headers: { ...good.headers, [HEADERS.deadline]: "60000" },
      body: Buffer.from("{}"),
    }),
    { ok: false, code: "bad_auth" },
  );
  assert.deepEqual(
    verifier.verify({
      method: "POST",
      path: "/v1/ready",
      headers: good.headers,
      body: Buffer.from("{}"),
    }),
    { ok: false, code: "bad_auth" },
  );
  const { [HEADERS.signature]: _, ...unsigned } = good.headers;
  assert.deepEqual(
    verifier.verify({
      method: "POST",
      path: "/v1/startup.trim",
      headers: unsigned,
      body: Buffer.from("{}"),
    }),
    { ok: false, code: "bad_auth" },
  );
  assert.deepEqual(
    verifier.verify({
      method: "POST",
      path: "/v1/startup.trim",
      headers: good.headers,
      body: Buffer.from("{}"),
    }),
    { ok: true, caller: "system", nonce: good.parts.nonce, deadlineMs: 5000 },
  );
});

test("서명 확인: 60초를 벗어난 시각, 서비스가 뜨기 전 시각, 이미 본 한 번만 쓰는 값은 stale_request 다", () => {
  const key = randomBytes(32);
  let now = 10_000_000;
  const verifier = new RequestVerifier(key, () => now);
  now += 120_000;
  const request = (time: number, nonce?: string) => {
    const made = signed(key, { time, nonce });
    return verifier.verify({
      method: "GET",
      path: "/v1/ready",
      headers: made.headers,
      body: Buffer.alloc(0),
    });
  };
  assert.equal(
    (request(now - 61_000) as { code: string }).code,
    "stale_request",
  );
  assert.equal(
    (request(now + 61_000) as { code: string }).code,
    "stale_request",
  );
  // 서비스가 뜬 시각보다 앞이다(60초 안이어도)
  now = 10_000_000 + 30_000;
  assert.equal(
    (request(10_000_000 - 1) as { code: string }).code,
    "stale_request",
  );
  const nonce = "sameNonceValue0000001";
  assert.equal(request(now, nonce).ok, true);
  assert.equal((request(now, nonce) as { code: string }).code, "stale_request");
  // 시각+60초가 지나면 잊는다. 그때는 같은 시각의 요청도 60초를 벗어나 거절된다
  now += 61_000;
  request(now);
  assert.equal(verifier.remembered, 1);
});

/** CDP 의 HTTP 주소 대역이다. 부른 횟수를 센다. */
class FakeCdp implements CdpHttp {
  calls = 0;
  pagesQueue: CdpPage[][] = [];
  created: string[] = [];
  closed: string[] = [];
  down = false;
  delayMs = 0;

  private async step(signal: AbortSignal): Promise<void> {
    this.calls++;
    if (this.delayMs)
      await new Promise((resolve) => setTimeout(resolve, this.delayMs));
    if (signal.aborted) throw new Error("aborted");
    if (this.down) throw new ChromiumUnreachable("ECONNREFUSED");
  }

  async version(signal: AbortSignal): Promise<void> {
    await this.step(signal);
  }

  async pages(signal: AbortSignal): Promise<CdpPage[]> {
    await this.step(signal);
    return this.pagesQueue.shift() ?? [];
  }

  async create(url: string, signal: AbortSignal): Promise<CdpPage> {
    await this.step(signal);
    this.created.push(url);
    return { id: "NEW", url };
  }

  async close(id: string, signal: AbortSignal): Promise<void> {
    await this.step(signal);
    this.closed.push(id);
  }
}

async function listen(t: TestContext, server: Server): Promise<number> {
  await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
  t.after(() => {
    server.closeAllConnections();
    server.close();
  });
  return (server.address() as AddressInfo).port;
}

async function startService(
  t: TestContext,
  {
    key = randomBytes(32) as Buffer | null,
    allowed = "127.0.0.1",
    cdp = new FakeCdp(),
    screen = undefined as ServiceOptions["screen"],
    login = undefined as ServiceOptions["login"],
    files = undefined as ServiceOptions["files"],
    commit = responses.ready.body.result.commit as string | null,
  } = {},
) {
  const entries: ActionEntry[] = [];
  const rejected: string[] = [];
  const server = createService({
    key,
    allowed,
    cdp,
    log: { write: (entry) => void entries.push(entry) },
    rejects: { rejected: (reason) => void rejected.push(reason) },
    trimGapMs: 1,
    screen,
    login,
    files,
    attached: () => !cdp.down,
    commit,
  });
  const port = await listen(t, server);
  async function call(
    op: string,
    {
      method = OPERATIONS[op as keyof typeof OPERATIONS] ?? "POST",
      deadline = "5000",
      useKey = key,
      body = "",
    } = {},
  ) {
    const path = `/v1/${op}`;
    const made = signed(useKey ?? randomBytes(32), {
      method,
      path,
      body,
      deadline,
    });
    const response = await fetch(`http://127.0.0.1:${port}${path}`, {
      method,
      headers: made.headers,
      body: method === "GET" ? undefined : body,
    });
    const text = await response.text();
    const signature = response.headers.get(HEADERS.signature);
    const verified =
      key !== null &&
      signature !== null &&
      sameSignature(
        signResponse(authKey(key), made.parts.nonce, response.status, text),
        signature,
      );
    return {
      status: response.status,
      body: JSON.parse(text),
      signature,
      verified,
    };
  }
  return { port, call, entries, rejected, cdp };
}

test("ready 는 서명한 응답으로 이름표와 동작 목록, Chromium 응답 여부, Playwright 연결이 붙었는지, 이미지 commit 을 답하고 기록 한 줄을 남긴다", async (t) => {
  const service = await startService(t);
  const answer = await service.call("ready");
  assert.equal(answer.status, responses.ready.status);
  assert.deepEqual(answer.body, responses.ready.body);
  assert.equal(answer.verified, true);
  assert.deepEqual(
    service.entries.map(({ ms, ...rest }) => {
      assert.equal(typeof ms, "number");
      return rest;
    }),
    [
      {
        op: "ready",
        caller: "system",
        result: "ok",
        code: undefined,
        kind: undefined,
      },
    ],
  );

  service.cdp.down = true;
  assert.deepEqual(
    (await service.call("ready")).body,
    responses.ready_chromium_down.body,
  );
});

test("누르기 전의 로그인 화면 확인은 화면을 움직인 일로 적지 않아, 대화 둘이 이어 써도 뒤 대화가 받은 파일을 저장할 수 있다", async (t) => {
  const directory = tempDir(t);
  let now = Date.now() - FRESH_MS - 5_000;
  const files = new ReceivedFiles(directory, () => now);
  const service = await startService(t, {
    files,
    login: { run: async () => ({}) } as unknown as ServiceOptions["login"],
  });
  const latest = async () => {
    const { body } = await service.call("file.latest", {
      body: JSON.stringify({ conversation: "102" }),
    });
    return body.result;
  };
  files.acted("101")();
  now = Date.now() - 20;
  for (const op of [
    "login.read",
    "login.site-display",
    "login.picture",
    "login.tabs",
    "login.marked",
  ])
    assert.equal((await service.call(op, { body: "{}" })).status, 200);
  files.acted("102")();
  writeFileSync(join(directory, "문서.pdf"), "%PDF-1.4");
  now = Date.now() + QUIET_MS + 100;
  assert.equal((await latest()).file?.name, "문서.pdf");

  // 로그인이 화면을 움직인 뒤에 받은 파일은 여전히 누구의 것인지 모른다
  // 앞 파일이 이 조작보다 먼저 시작한 것이 되게 한다
  await new Promise((done) => setTimeout(done, 50));
  now = Date.now() - 5;
  await service.call("login.press", { body: "{}" });
  writeFileSync(join(directory, "로그인 뒤.pdf"), "%PDF-1.4");
  now = Date.now() + QUIET_MS + 100;
  assert.equal((await latest()).others, 1);
});

test("이미지의 commit 을 모르면 ready 의 commit 칸은 null 이다", async (t) => {
  const service = await startService(t, { commit: null });
  const answer = await service.call("ready");
  assert.equal(answer.verified, true);
  assert.equal(answer.body.result.commit, null);
});

test("SOURCE_COMMIT 은 40자리 소문자 16진수일 때만 ready 가 알릴 값이 된다", () => {
  const commit = "a".repeat(40);
  assert.equal(sourceCommit(commit), commit);
  assert.equal(sourceCommit(undefined), null);
  assert.equal(sourceCommit(""), null);
  assert.equal(sourceCommit("A".repeat(40)), null);
  assert.equal(sourceCommit("a".repeat(39)), null);
  assert.equal(sourceCommit(`${commit}\n`), null);
});

test("가려서 내보낸 주소와 이름으로 온 조작 요청은 원래 글로 바꿔 화면에 넘기고, 넣을 글은 바꾸지 않는다", async (t) => {
  filledValues.note("service-pw-1");
  const url = "https://screen.example/login?pw=service-pw-1";
  const label = "service-pw-1 다시 넣기";
  const bodies: Record<string, unknown>[] = [];
  let acted = 0;
  const service = await startService(t, {
    login: { acted: () => void acted++ } as unknown as LoginService,
    screen: {
      run: async (op, body) => {
        bodies.push(body as Record<string, unknown>);
        return op === "screen.read"
          ? { documentUrl: url, page: { url, elements: [{ label }] } }
          : responses["screen.act"].body.result;
      },
    },
  });
  const { result } = (await service.call("screen.read", { body: "{}" })).body;
  assert.ok(!JSON.stringify(result).includes("service-pw-1"));
  const shown = result.page.elements[0].label;
  await service.call("screen.act", {
    body: JSON.stringify({
      documentUrl: result.documentUrl,
      steps: [{ target: { label: shown }, text: shown }],
    }),
  });
  assert.deepEqual(bodies[1], {
    documentUrl: url,
    steps: [{ target: { label }, text: shown }],
  });
  // 비서가 직접 적거나 고르면 저장한 아이디를 낸 기억을 지우고, 누르기만 하면 둔다
  for (const [action, times] of [
    ["click", 0],
    ["type", 1],
    ["select", 2],
  ] as const) {
    await service.call("screen.act", {
      body: JSON.stringify({ steps: [{ action }] }),
    });
    assert.equal(acted, times, action);
  }
});

test("조작의 기록에는 실제로 한 단계 수만 남고, 멈춤과 주소로 가기는 서명한 견본 모양으로 답한다", async (t) => {
  const calls: unknown[][] = [];
  const service = await startService(t, {
    screen: {
      run: async (op, body, caller, _signal, inspected, deadlineMs) => {
        calls.push([op, body, caller, deadlineMs]);
        if (op === "screen.act")
          inspected?.("https://screen.example/form?q=probe-private-query");
        return responses[op].body.result;
      },
    },
  });
  const act = await service.call("screen.act", {
    body: JSON.stringify({
      actId: "act-1",
      steps: [{ text: "probe-private-text" }],
    }),
    deadline: "7000",
  });
  assert.deepEqual(act.body, responses["screen.act"].body);
  assert.equal(act.verified, true);
  assert.deepEqual(
    (
      await service.call("screen.stop", {
        body: JSON.stringify({ actId: "act-1" }),
      })
    ).body,
    responses["screen.stop"].body,
  );
  assert.deepEqual(
    (await service.call("screen.navigate", { body: "{}" })).body,
    responses["screen.navigate"].body,
  );
  assert.deepEqual(calls[0].slice(2), ["system", 7000]);
  assert.deepEqual(
    service.entries.map(({ ms: _ms, ...rest }) => rest),
    [
      {
        site: "screen.example",
        op: "screen.act",
        caller: "system",
        result: "ok",
        code: undefined,
        kind: undefined,
        steps: 2,
      },
      {
        op: "screen.stop",
        caller: "system",
        result: "ok",
        code: undefined,
        kind: undefined,
      },
      {
        op: "screen.navigate",
        caller: "system",
        result: "ok",
        code: undefined,
        kind: undefined,
      },
    ],
  );
  assert.ok(!JSON.stringify(service.entries).includes("probe-private"));
});

test("마감에 걸린 순간 닫는 중이던 알림창은 닫혔다는 답을 기다려 응답에 담는다", async (t) => {
  const dialog = {
    id: 1,
    kind: "alert",
    message: "점검 안내",
    urls: [],
    framed: false,
  };
  const screen = {
    run: (...args: Parameters<ScreenService["run"]>) => {
      const guard = new DialogGuard({
        current: () => dialog,
        moving: () => false,
        waiting: () => undefined,
        sending: () => false,
        stopped: () => {},
        watch: () => () => {},
        reply: async () => false,
        dismiss: () =>
          new Promise((done) =>
            args[3].addEventListener("abort", () =>
              setTimeout(() => done(true), 100),
            ),
          ),
      });
      args[6]!(guard);
      void guard.start("A", () => true, args[3]).catch(() => {});
      return new Promise(() => {});
    },
  } as unknown as ScreenService;
  const { call } = await startService(t, { screen });
  const { body } = await call("screen.read", { body: "{}", deadline: "300" });
  assert.equal(body.code, "timeout");
  assert.deepEqual(body.dialogs, [{ kind: "alert", message: "점검 안내" }]);
  assert.equal(body.dialog, undefined);
});

test("startup.trim 은 빈 화면 하나를 남기고 복원된 탭을 닫으며, 빈 화면이 없으면 만든다(세 번 본다)", async (t) => {
  const service = await startService(t);
  service.cdp.pagesQueue = [
    [
      { id: "A", url: "https://a.example/" },
      { id: "B", url: "about:blank" },
      { id: "C", url: "https://c.example/" },
    ],
    [{ id: "B", url: "about:blank" }],
    [{ id: "B", url: "about:blank" }],
  ];
  const answer = await service.call("startup.trim");
  assert.deepEqual(answer.body, responses["startup.trim"].body);
  assert.equal(answer.verified, true);
  assert.deepEqual(service.cdp.closed, ["A", "C"]);
  assert.deepEqual(service.cdp.created, []);

  const fresh = new FakeCdp();
  fresh.pagesQueue = [[{ id: "D", url: "https://d.example/" }], [], []];
  assert.deepEqual(await trimStartup(fresh, new AbortController().signal, 1), {
    closed: 1,
  });
  assert.deepEqual(fresh.closed, ["D"]);
  assert.equal(fresh.created[0], "about:blank");
});

test("실패 응답은 원인 code 와 오류 종류만 담고 견본과 같다. 서명이 맞는 요청의 실패에는 서명이 붙는다", async (t) => {
  const service = await startService(t);
  const unknown = await service.call("tabs.list");
  assert.deepEqual(
    [unknown.status, unknown.body, unknown.verified],
    [
      responses.unknown_operation.status,
      responses.unknown_operation.body,
      true,
    ],
  );
  // 메서드가 다른 동작도 모르는 동작이다
  assert.equal(
    (await service.call("ready", { method: "POST" })).body.code,
    "unknown_operation",
  );

  service.cdp.down = true;
  const down = await service.call("startup.trim");
  assert.deepEqual(
    [down.status, down.body, down.verified],
    [
      responses.chromium_unreachable.status,
      responses.chromium_unreachable.body,
      true,
    ],
  );

  service.cdp.down = false;
  service.cdp.delayMs = 200;
  const slow = await service.call("startup.trim", { deadline: "50" });
  assert.deepEqual(
    [slow.status, slow.body, slow.verified],
    [responses.timeout.status, responses.timeout.body, true],
  );
  for (const entry of service.entries)
    assert.deepEqual(
      Object.keys(entry).filter((name) => !FIELDS.includes(name as never)),
      [],
    );
  assert.deepEqual(
    service.entries.map((entry) => [entry.op, entry.result, entry.code]),
    [
      ["unknown", "failed", "unknown_operation"],
      ["unknown", "failed", "unknown_operation"],
      ["startup.trim", "failed", "chromium_unreachable"],
      ["startup.trim", "failed", "timeout"],
    ],
  );
});

test("지운 동작 screen.ensure 를 부르면 없는 동작으로 답하고 동작 목록에도 없다", async (t) => {
  const service = await startService(t);
  const removed = await service.call("screen.ensure", {
    method: "POST",
    body: JSON.stringify({ pluginTabs: [] }),
  });
  assert.deepEqual(
    [removed.status, removed.body, removed.verified],
    [
      responses.unknown_operation.status,
      responses.unknown_operation.body,
      true,
    ],
  );
  assert.equal("screen.ensure" in OPERATIONS, false);
  assert.equal(
    (await service.call("ready")).body.result.operations.includes(
      "screen.ensure",
    ),
    false,
  );
});

test("동작이 예상하지 못한 오류로 끝나면 internal 로 답하고 예외 메시지를 넣지 않는다", async (t) => {
  const cdp = new FakeCdp();
  cdp.pages = async () => {
    throw new TypeError("secret https://example.test/path?q=1");
  };
  const service = await startService(t, { cdp });
  const answer = await service.call("startup.trim");
  assert.deepEqual(
    [answer.status, answer.body],
    [500, { ok: false, code: "internal", kind: "TypeError" }],
  );
  assert.doesNotMatch(JSON.stringify(answer.body), /example|secret/);
});

test("열쇠 없이 뜬 서비스와 다른 열쇠의 요청은 서명 없이 거절되고 동작을 시작하지 않으며 기록을 남기지 않는다", async (t) => {
  const keyless = await startService(t, { key: null });
  const noKey = await keyless.call("ready", { useKey: randomBytes(32) });
  assert.deepEqual(
    [noKey.status, noKey.body, noKey.signature],
    [responses.no_key.status, responses.no_key.body, null],
  );
  assert.equal(keyless.cdp.calls, 0);
  assert.deepEqual(keyless.entries, []);

  const service = await startService(t);
  const bad = await service.call("startup.trim", { useKey: randomBytes(32) });
  assert.deepEqual(
    [bad.status, bad.body, bad.signature],
    [responses.bad_auth.status, responses.bad_auth.body, null],
  );
  assert.equal(service.cdp.calls, 0);
  assert.deepEqual(service.entries, []);
  assert.deepEqual(service.rejected, ["bad_auth"]);
});

test("같은 요청을 다시 보내면 서명한 stale_request 로 거절되고 동작을 시작하지 않는다", async (t) => {
  const service = await startService(t);
  const key = randomBytes(32);
  const own = await startService(t, { key });
  const made = signed(key, {
    method: "POST",
    path: "/v1/startup.trim",
    body: "{}",
  });
  const send = () =>
    fetch(`http://127.0.0.1:${own.port}/v1/startup.trim`, {
      method: "POST",
      headers: made.headers,
      body: "{}",
    });
  assert.equal((await send()).status, 200);
  const calls = own.cdp.calls;
  const again = await send();
  const text = await again.text();
  assert.deepEqual(
    [again.status, JSON.parse(text)],
    [responses.stale_request.status, responses.stale_request.body],
  );
  assert.ok(
    sameSignature(
      signResponse(authKey(key), made.parts.nonce, again.status, text),
      again.headers.get(HEADERS.signature) ?? "",
    ),
  );
  assert.equal(own.cdp.calls, calls);
  assert.equal(own.entries.length, 1);
  assert.equal(service.entries.length, 0);
});

test("loopback 에서 온 연결은 살아 있음 확인만 받고, 동작을 부르면 답 없이 닫힌다", async (t) => {
  const service = await startService(t, { allowed: "198.18.0.9" });
  const health = await fetch(`http://127.0.0.1:${service.port}${HEALTH_PATH}`);
  assert.deepEqual([health.status, await health.text()], [200, "ok"]);
  const made = signed(randomBytes(32));
  await assert.rejects(
    fetch(`http://127.0.0.1:${service.port}/v1/ready`, {
      headers: made.headers,
    }),
  );
  assert.equal(service.cdp.calls, 0);
  assert.deepEqual(service.entries, []);
});

test("CDP 의 HTTP 주소: page 만 읽고, 빈 화면을 PUT 으로 만들며, 닿지 못하면 ChromiumUnreachable 이다", async (t) => {
  const seen: string[] = [];
  const chrome = createServer((request, response) => {
    seen.push(`${request.method} ${request.url}`);
    if (request.url === "/json/list") {
      response.end(
        JSON.stringify([
          { id: "P1", type: "page", url: "about:blank" },
          { id: "W1", type: "service_worker", url: "x" },
          { id: "../x", type: "page", url: "y" },
        ]),
      );
    } else if (request.url?.startsWith("/json/new")) {
      response.end(
        JSON.stringify({ id: "P2", type: "page", url: "about:blank" }),
      );
    } else if (request.url?.startsWith("/json/close/")) {
      response.end("Target is closing");
    } else {
      response.end("{}");
    }
  });
  const port = await listen(t, chrome);
  const cdp = cdpHttp(port);
  const signal = new AbortController().signal;
  assert.deepEqual(await cdp.pages(signal), [{ id: "P1", url: "about:blank" }]);
  assert.deepEqual(await cdp.create("about:blank", signal), {
    id: "P2",
    url: "about:blank",
  });
  await cdp.close("P1", signal);
  await cdp.version(signal);
  assert.deepEqual(seen, [
    "GET /json/list",
    "PUT /json/new?about%3Ablank",
    "GET /json/close/P1",
    "GET /json/version",
  ]);
  await assert.rejects(cdp.close("../x", signal), ChromiumUnreachable);

  const closedPort = port;
  chrome.closeAllConnections();
  await new Promise((resolve) => chrome.close(resolve));
  await assert.rejects(
    cdpHttp(closedPort).version(signal),
    (error: unknown) =>
      error instanceof ChromiumUnreachable &&
      /^[A-Za-z0-9_]+$/.test(error.kind),
  );
});

test("열쇠는 fd 3 의 파이프로 받고, 비었거나 모양이 틀리면 열쇠 없이 간다", async () => {
  const script = `import { readKeyFromFd } from ${JSON.stringify(SERVER_SCRIPT)};
const key = await readKeyFromFd(); console.log(key === null ? "none" : key.toString("hex"));`;
  async function run(input: string | null): Promise<string> {
    const child = spawn(
      process.execPath,
      ["--input-type=module", "-e", script],
      {
        stdio: [
          "ignore",
          "pipe",
          "inherit",
          input === null ? "ignore" : "pipe",
        ],
      },
    );
    if (input !== null) (child.stdio[3] as NodeJS.WritableStream).end(input);
    let out = "";
    child.stdout!.on("data", (chunk) => (out += chunk));
    await new Promise((resolve) => child.once("exit", resolve));
    return out.trim();
  }
  const key = randomBytes(32);
  assert.equal(await run(key.toString("base64") + "\n"), key.toString("hex"));
  assert.equal(await run(""), "none");
  assert.equal(await run("short"), "none");
  assert.equal(await run(null), "none");
  assert.equal(typeof readKeyFromFd, "function");
});

// 동작 기록

const DAY = 24 * 60 * 60 * 1000;
const NOW = Date.parse("2026-12-09T12:00:00Z");

function logFolder(profile: string): string {
  return join(profile, ".fos-service", "log");
}

test("기록은 정한 칸만 한 줄씩 쓰고 주인만 읽는 파일로 만든다", (t) => {
  const profile = tempDir(t);
  const log = new ActionLog(profile, { clock: () => NOW, out: () => {} });
  log.write({
    op: "ready",
    caller: "tool",
    ms: 3,
    result: "ok",
    url: "https://a.example/secret?q=1",
    text: "비밀",
  } as ActionEntry);
  log.write({
    op: "startup.trim",
    caller: "system",
    ms: 9,
    result: "failed",
    code: "timeout",
    kind: "TimeoutError",
    site: "a.example",
    steps: 2,
  });
  const [name] = readdirSync(logFolder(profile));
  assert.equal(name, "actions-2026-12-09-001.jsonl");
  assert.equal(statSync(join(logFolder(profile), name)).mode & 0o777, 0o600);
  const lines = readFileSync(join(logFolder(profile), name), "utf8")
    .trim()
    .split("\n")
    .map((line) => JSON.parse(line));
  assert.deepEqual(lines[0], {
    at: "2026-12-09T12:00:00.000Z",
    op: "ready",
    caller: "tool",
    ms: 3,
    result: "ok",
  });
  assert.deepEqual(Object.keys(lines[1]), [
    "at",
    "op",
    "caller",
    "site",
    "ms",
    "result",
    "code",
    "steps",
    "kind",
  ]);
});

test("파일 하나가 상한을 넘으면 그날의 다음 순번으로 넘어가고, 다시 떠도 같은 파일에 이어 쓴다", (t) => {
  const profile = tempDir(t);
  const entry: ActionEntry = {
    op: "ready",
    caller: "tool",
    ms: 1,
    result: "ok",
  };
  const log = new ActionLog(profile, {
    clock: () => NOW,
    out: () => {},
    fileLimit: 200,
  });
  for (let i = 0; i < 4; i++) log.write(entry);
  assert.deepEqual(readdirSync(logFolder(profile)).sort(), [
    "actions-2026-12-09-001.jsonl",
    "actions-2026-12-09-002.jsonl",
  ]);
  new ActionLog(profile, {
    clock: () => NOW,
    out: () => {},
    fileLimit: 200,
  }).write(entry);
  assert.deepEqual(readdirSync(logFolder(profile)).sort(), [
    "actions-2026-12-09-001.jsonl",
    "actions-2026-12-09-002.jsonl",
    "actions-2026-12-09-003.jsonl",
  ]);
});

test("7일 지난 날짜의 파일은 뜰 때와 날짜가 바뀔 때 지우고, 오늘과 7일 안의 파일은 남긴다", (t) => {
  const profile = tempDir(t);
  mkdirSync(logFolder(profile), { recursive: true });
  for (const name of [
    "actions-2026-12-01-001.jsonl",
    "actions-2026-12-02-001.jsonl",
    "actions-2026-12-09-001.jsonl",
    "keep.txt",
  ]) {
    writeFileSync(join(logFolder(profile), name), "{}\n");
  }
  let now = NOW;
  const log = new ActionLog(profile, { clock: () => now, out: () => {} });
  log.prune();
  assert.deepEqual(readdirSync(logFolder(profile)).sort(), [
    "actions-2026-12-02-001.jsonl",
    "actions-2026-12-09-001.jsonl",
    "keep.txt",
  ]);
  log.write({ op: "ready", caller: "tool", ms: 1, result: "ok" });
  now += DAY;
  log.write({ op: "ready", caller: "tool", ms: 1, result: "ok" });
  assert.deepEqual(readdirSync(logFolder(profile)).sort(), [
    "actions-2026-12-09-001.jsonl",
    "actions-2026-12-10-001.jsonl",
    "keep.txt",
  ]);
  assert.equal(expired("actions-2026-12-02-001.jsonl", NOW), false);
  assert.equal(expired("actions-2026-12-01-001.jsonl", NOW), true);
  assert.deepEqual(
    logFiles([
      "actions-2026-12-09-010.jsonl",
      "actions-2026-12-09-002.jsonl",
      "actions-2026-12-08-001.jsonl",
    ]),
    [
      "actions-2026-12-08-001.jsonl",
      "actions-2026-12-09-002.jsonl",
      "actions-2026-12-09-010.jsonl",
    ],
  );
});

test("프로필의 기록이 상한을 넘으면 가장 오래된 파일부터 지우고 쓰는 중인 파일은 남긴다", (t) => {
  const profile = tempDir(t);
  mkdirSync(logFolder(profile), { recursive: true });
  writeFileSync(
    join(logFolder(profile), "actions-2026-12-07-001.jsonl"),
    "x".repeat(300),
  );
  writeFileSync(
    join(logFolder(profile), "actions-2026-12-08-001.jsonl"),
    "x".repeat(300),
  );
  const log = new ActionLog(profile, {
    clock: () => NOW,
    out: () => {},
    totalLimit: 700,
  });
  log.write({ op: "ready", caller: "tool", ms: 1, result: "ok" });
  log.write({ op: "ready", caller: "tool", ms: 1, result: "ok" });
  assert.deepEqual(readdirSync(logFolder(profile)).sort(), [
    "actions-2026-12-08-001.jsonl",
    "actions-2026-12-09-001.jsonl",
  ]);
});

test("기록 폴더나 .fos-service 가 링크이면 쓰지 않고 실패의 종류만 남긴다", (t) => {
  for (const linked of [".fos-service", "log"]) {
    const profile = tempDir(t);
    const outside = tempDir(t);
    if (linked === ".fos-service")
      symlinkSync(outside, join(profile, ".fos-service"));
    else {
      mkdirSync(join(profile, ".fos-service"));
      symlinkSync(outside, logFolder(profile));
    }
    const lines: string[] = [];
    new ActionLog(profile, {
      clock: () => NOW,
      out: (line) => void lines.push(line),
    }).write({ op: "ready", caller: "tool", ms: 1, result: "ok" });
    assert.deepEqual(readdirSync(outside), [], linked);
    assert.ok(
      lstatSync(join(profile, ".fos-service")).isSymbolicLink() ||
        lstatSync(logFolder(profile)).isSymbolicLink(),
    );
    assert.deepEqual(lines, [
      "browser service action log skipped kind=not_directory",
    ]);
  }
});

test("받은 파일의 이름에 넣은 비밀번호와 겹치는 글자가 있어 가려도, 비서가 그 이름으로 파일을 고른다", async (t) => {
  const directory = tempDir(t);
  let now = Date.now() - 20;
  const files = new ReceivedFiles(directory, () => now);
  files.acted("101")();
  const service = await startService(t, { files });
  const latest = async (name?: string) =>
    (
      await service.call("file.latest", {
        body: JSON.stringify({ conversation: "101", name }),
      })
    ).body.result.file;
  filledValues.note("7391");
  writeFileSync(join(directory, "명세서-7391.pdf"), "%PDF-1.4");
  now = Date.now() + QUIET_MS + 100;
  const { name, id } = await latest();
  assert.equal(name, "명세서-[가린 값].pdf");
  assert.equal((await latest(name))?.id, id);
});

test("넣은 비밀번호가 대화 번호와 겹치는 짧은 숫자여도 그 대화가 받은 파일을 찾고 읽고 지운다", async (t) => {
  const directory = tempDir(t);
  let now = Date.now() - 20;
  const files = new ReceivedFiles(directory, () => now);
  const service = await startService(t, { files });
  const conversation = "7391";
  const call = async (op: string, body = {}) =>
    (
      await service.call(op, {
        body: JSON.stringify({ conversation, ...body }),
      })
    ).body.result;
  files.acted(conversation)();
  filledValues.note(conversation);
  const content = "%PDF-1.4 " + conversation;
  writeFileSync(join(directory, "문서.pdf"), content);
  now = Date.now() + QUIET_MS + 100;
  const latest = await call("file.latest");
  // Control Plane 은 물은 대화의 번호와 다르면 저장하지 않는다
  assert.equal(latest.conversation, conversation);
  const { id } = latest.file;
  const read = await call("file.read", { id, offset: 0 });
  assert.equal(Buffer.from(read.dataBase64, "base64").toString(), content);
  assert.deepEqual(await call("file.remove", { id }), { removed: true });
});

test("비서가 저장한 값으로 로그인한 직후 받은 파일은 그 대화만 저장할 수 있고, 다른 대화는 이름도 모른다", async (t) => {
  const directory = tempDir(t);
  let now = Date.now() - FRESH_MS - 5_000;
  const files = new ReceivedFiles(directory, () => now);
  const login = {
    run: async (_op, _key, _parts, _signal, acted) => (acted("102"), {}),
  } as LoginService;
  const service = await startService(t, { files, login });
  const named = async (conversation: string) =>
    (
      await service.call("file.latest", {
        body: JSON.stringify({ conversation, name: "문서.pdf" }),
      })
    ).body.result;
  files.acted("101")();
  now = Date.now() - 20;
  assert.equal((await service.call("secret.fill", { body: "{}" })).status, 200);
  writeFileSync(join(directory, "문서.pdf"), "%PDF-1.4");
  now = Date.now() + QUIET_MS + 100;
  assert.equal((await named("102")).file?.name, "문서.pdf");
  const { file, others } = await named("101");
  assert.deepEqual({ file, others }, { file: null, others: 1 });
});
