import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { createHash, randomBytes } from "node:crypto";
import { EventEmitter, on, once } from "node:events";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { createServer } from "node:http";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { setTimeout as delay } from "node:timers/promises";
import { BrowserWindows } from "../../service/server/windows.ts";
import test from "node:test";
import { StreamCodec } from "../../service/stream/stream-codec.ts";
import { connectBrowser, ScreenCdp } from "../../service/stream/stream-cdp.ts";
import { selectors, chromium } from "playwright-core";
import { safeClose } from "../../service/act/dialogs.ts";
import { KeptFrames } from "../../service/act/followed-frames.ts";
import { LoginService } from "../../service/login/login-service.ts";
import { LoginPage } from "../../service/login/login-page.ts";
import { press } from "../../service/login/login-fill.ts";
import type { LoginRequest } from "../../service/login/login-request.ts";
import {
  loginForm,
  passwordFieldHash,
} from "../../service/login/login-form.ts";
import { loginWatch } from "../../service/login/login-watch.ts";
import { createService } from "../../service/server/server.ts";
import {
  authKey,
  HEADERS,
  RETRYABLE,
  signRequest,
  signResponse,
} from "../../service/server/protocol.ts";
import { openLogin, sealLogin } from "../../service/login/login-codec.ts";
import {
  validateLogin,
  MAX_AUTH_APPS,
} from "../../service/login/login-request.ts";
import { frameNumber } from "../../service/page/frames.ts";
import { selectorEngine } from "../../service/page/page-read.ts";
import { loginScreenExpression } from "../../service/login/login-screen.ts";
import { pageExpression } from "../../service/page/page-read.ts";
import { ScreenFailure } from "../../service/server/sites.ts";
import { typedCodes } from "../../service/page/typed-codes.ts";
import { filledValues } from "../../service/act/filled-values.ts";
import { readScreen } from "../../service/page/screenshot.ts";
import { Openings } from "../../service/act/openings.ts";
import { idleOpenings } from "../support/idle-openings.ts";

const key = randomBytes(32);
const secret = "synthetic-pw-8xY";
const phone = "01076548923";
const samples = [
  secret,
  "823761",
  "합성인물",
  "19971125",
  phone,
  "가상의답안",
  "ZP36RF",
  phone.slice(3),
];
/** HTTPS 읽기의 요소와 양식 식별자는 브라우저 내부에서 만든 UUID v4 다. 일반 글과 이름표, 다른 칸은 그대로 검사한다. */
function withoutPinnedIdentities(result: unknown): unknown {
  const object = (value: unknown): value is Record<string, unknown> =>
    value !== null && typeof value === "object" && !Array.isArray(value);
  const generated = (value: unknown) =>
    typeof value === "string" &&
    /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/.test(
      value,
    );
  if (!object(result) || !Array.isArray(result.frames)) return result;
  return {
    ...result,
    frames: result.frames.map((frame: unknown) => {
      if (
        !object(frame) ||
        !object(frame.screen) ||
        !Array.isArray(frame.screen.elements)
      )
        return frame;
      return {
        ...frame,
        screen: {
          ...frame.screen,
          elements: frame.screen.elements.map((element: unknown) => {
            if (!object(element)) return element;
            return {
              ...element,
              ...(generated(element.identity) ? { identity: undefined } : {}),
              ...(generated(element.formIdentity)
                ? { formIdentity: undefined }
                : {}),
            };
          }),
        },
      };
    }),
  };
}

/** 브라우저가 붙인 16진수 번호와 문서를 연 시각을 뺀 결과다. 숫자뿐인 입력값이 거기 우연히 들어 있을 수 있다. */
const withoutBrowserNumbers = (result: unknown) =>
  JSON.stringify(withoutPinnedIdentities(result), (key, value) =>
    key === "timeOrigin" ? undefined : value,
  ).replace(/(?<![0-9A-Za-z])[0-9A-Fa-f]{32,}(?![0-9A-Za-z])/g, "");
const base = {
  site: "example.test",
  host: "id.example.test",
  purpose: "login",
};
const executablePath = process.env.TEST_CHROMIUM;

for (const [shape, controls, labels] of [
  [
    "라디오",
    '<label><input type="radio" id="first" name="gender">가온</label><label><input type="radio" id="second" name="gender" checked>누리</label>',
    ["가온", "누리"],
  ],
  [
    "역할 라디오",
    '<button type="button" role="radio" aria-checked="false" id="first">가온</button><button type="button" role="radio" aria-checked="true" id="second">누리 선택됨</button>',
    ["가린 선택지", "가린 선택지"],
  ],
] as const) {
  test(
    `로그인 요약에서 본인 정보 ${shape}의 켜짐은 안 보이고 내부 확인과 다른 선택지는 그대로다`,
    { skip: !executablePath },
    async (t) => {
      const browser = await chromium.launch({
        executablePath,
        args: ["--no-sandbox", "--disable-dev-shm-usage", "--no-proxy-server"],
      });
      t.after(() => browser.close());
      const page = await browser.newPage();
      await page.route("https://example.test/", (route) =>
        route.fulfill({
          contentType: "text/html; charset=utf-8",
          body: `<form>${controls}
        <label><input type="checkbox" id="agree" checked>약관 동의</label>
        <label><input type="radio" name="method" id="email" checked>이메일</label>
        <label><input type="radio" name="method" id="phone">전화</label>
        <button id="submit">인증 요청</button></form>`,
        }),
      );
      await page.goto("https://example.test/");
      await page.evaluate(() =>
        document.documentElement.setAttribute(
          "data-fos-gender-choices",
          JSON.stringify(["가온", "누리"]),
        ),
      );
      const digest = await page.evaluate(loginScreenExpression({ pin: true }));
      const choices = digest.elements.filter((el) =>
        ["first", "second"].includes(el.id),
      );
      assert.deepEqual(
        choices.map((el) => el.label),
        labels,
      );
      for (const choice of choices) assert.ok(!("checked" in choice));
      for (const [id, checked] of [
        ["agree", true],
        ["email", true],
        ["phone", false],
      ])
        assert.equal(
          digest.elements.find((el) => el.id === id).checked,
          checked,
        );
      assert.ok(
        !("checked" in digest.elements.find((el) => el.id === "submit")),
      );
      const anchors = await page.evaluate(
        loginScreenExpression({
          pin: true,
          anchorNumbers: [
            ...choices.map((el) => el.n),
            digest.elements.find((el) => el.id === "submit").n,
          ],
        }),
      );
      const picked = anchors.elements.filter((el) =>
        ["first", "second"].includes(el.id),
      );
      assert.deepEqual(
        picked.map((el) => el.checked),
        [false, true],
      );
      assert.deepEqual(
        picked.map((el) => el.identity),
        choices.map((el) => el.identity),
      );
      assert.ok(picked.every((el) => el.label !== "가린 선택지"));
      assert.ok(
        [...anchors.authFields, ...anchors.authControls].includes(choices[0].n),
      );
    },
  );
}

for (const attribute of ["disabled", "aria-disabled"] as const) {
  test(
    `로그인 요약에서 본인 정보 단추의 ${attribute} 표시로 선택한 쪽을 구별할 수 없다`,
    { skip: !executablePath },
    async (t) => {
      const browser = await chromium.launch({
        executablePath,
        args: ["--no-sandbox", "--disable-dev-shm-usage", "--no-proxy-server"],
      });
      t.after(() => browser.close());
      const page = await browser.newPage();
      await page.route("https://example.test/", (route) =>
        route.fulfill({
          contentType: "text/html; charset=utf-8",
          body: `<button type="button" id="first" onclick="window.presses=(window.presses||0)+1">가온</button>
          <button type="button" id="second" onclick="window.presses=(window.presses||0)+1">누리</button>
          <button type="button" id="ordinary" ${attribute}="true">다른 단추</button>
          <button type="button" id="safe" onclick="window.presses=(window.presses||0)+1">계속</button>`,
        }),
      );
      await page.goto("https://example.test/");
      await page.evaluate(() =>
        document.documentElement.setAttribute(
          "data-fos-gender-choices",
          JSON.stringify(["가온", "누리"]),
        ),
      );
      // 실제 읽기와 누르기 경계를 같은 격리된 문서에서 검사한다.
      const request = {
        site: "example.test",
        host: "example.test",
        purpose: "work",
      } as LoginRequest;
      const login = new LoginPage(
        await page.context().newCDPSession(page),
        new AbortController().signal,
        request,
        new Set(),
        async () => {},
      );
      await login.read();
      request.documents = login.documents;
      request.frameId = login.top.document.id;
      const observed = [];
      for (const id of ["first", "second"]) {
        await page.evaluate(
          ({ attribute, id }) => {
            for (const choice of ["first", "second"]) {
              const button = document.getElementById(choice)!;
              if (choice === id) button.setAttribute(attribute, "true");
              else button.removeAttribute(attribute);
            }
          },
          { attribute, id },
        );
        await login.read();
        const digest = login.result().frames[0].screen;
        const choices = digest.elements.filter((el) =>
          ["first", "second"].includes(el.id),
        );
        assert.equal(choices.length, 2);
        assert.ok(
          choices.every((el) => el.disabled === false && el.pressable === true),
        );
        observed.push(choices);
        request.target = choices.find((el) => el.id === id)!;
        await assert.rejects(press(login), { code: "page_changed" });
        assert.throws(() => login.result(), { code: "page_changed" });
        const selected = login.target.screen.elements.find(
          (el) => el.id === id,
        );
        if (attribute === "disabled") assert.equal(selected, undefined);
        else assert.equal(selected.disabled, true);
        const ordinary = digest.elements.find((el) => el.id === "ordinary");
        if (attribute === "disabled") assert.equal(ordinary, undefined);
        else assert.equal(ordinary.disabled, true);
      }
      assert.deepEqual(observed[0], observed[1]);
      assert.equal(await page.evaluate(() => window.presses || 0), 0);
      await login.read();
      request.target = login
        .result()
        .frames[0].screen.elements.find((el) => el.id === "safe")!;
      assert.deepEqual(await press(login), { pressed: true });
      assert.equal(await page.evaluate(() => window.presses), 1);
    },
  );
}

test("결과에서 입력값을 찾을 때 브라우저가 붙인 번호와 시각은 빼고, 글과 짧은 숫자에 남은 값은 찾는다", () => {
  const code = samples[1];
  const id = code.padEnd(32, "A");
  const opened = { id, loader: id + id, timeOrigin: Number("1798" + code) };
  assert.ok(JSON.stringify(opened).includes(code));
  assert.ok(!withoutBrowserNumbers(opened).includes(code));
  for (const left of [
    { value: code },
    { text: `인증번호 ${code}` },
    { code: Number(code) },
  ])
    assert.ok(withoutBrowserNumbers({ ...opened, ...left }).includes(code));
});

test("읽기 결과의 UUID 식별자에 입력값과 같은 숫자가 있어도 요소의 식별자만 빼고 일반 글과 잘못된 번호는 찾는다", () => {
  const code = samples[1];
  const uuid = `f1${code}-abcd-4abc-8abc-1234abcdef01`;
  const element = { identity: uuid, formIdentity: uuid, label: "선택" };
  const result = (extra: Record<string, unknown> = {}) => ({
    frames: [{ screen: { elements: [{ ...element, ...extra }] } }],
  });
  assert.ok(!withoutBrowserNumbers(result()).includes(code));
  for (const key of ["text", "label", "value", "name", "id"]) {
    for (const value of [code, uuid, Number(code)])
      assert.ok(withoutBrowserNumbers(result({ [key]: value })).includes(code));
  }
  for (const malformed of [
    code,
    uuid.replace("-4abc-", "-5abc-"),
    uuid.replace("-8abc-", "-7abc-"),
    uuid.toUpperCase(),
    "x" + uuid,
  ])
    for (const key of ["identity", "formIdentity"])
      assert.ok(
        withoutBrowserNumbers(result({ [key]: malformed })).includes(code),
      );
  assert.ok(
    withoutBrowserNumbers({ ...result(), identity: uuid }).includes(code),
  );
  // 기존 16진수 브라우저 번호 정규화와 별개로, 이 새 규칙은 하이픈 없는 잘못된 요소 번호를 지우지 않는다.
  const malformed = uuid.replaceAll("-", "");
  assert.ok(
    JSON.stringify(
      withoutPinnedIdentities(result({ identity: malformed })),
    ).includes(code),
  );
});

test("봉인은 컨테이너, 방향, 동작과 서명 머리가 맞아야 풀리고 태그를 바꾸면 거절한다", () => {
  const fixture = JSON.parse(
    readFileSync(
      new URL("../fixtures/service/login.json", import.meta.url),
      "utf8",
    ),
  );
  const { parts, plain, sealed } = fixture;
  const k = Buffer.from(fixture.key, "base64");
  for (const direction of ["request", "response"] as const) {
    const v = sealed[direction];
    assert.deepEqual(
      sealLogin(k, parts, direction, plain, Buffer.from(v.iv, "base64")),
      v,
    );
    const bytes = Buffer.from(JSON.stringify(v));
    assert.deepEqual(openLogin(k, parts, direction, bytes), plain);
    for (const [other, p, d, b] of [
      [key, parts, direction, bytes],
      [k, parts, direction === "request" ? "response" : "request", bytes],
      [k, { ...parts, path: "/v1/login.auth" }, direction, bytes],
      [k, { ...parts, caller: "system" }, direction, bytes],
      [k, { ...parts, nonce: "other" }, direction, bytes],
      [
        k,
        parts,
        direction,
        Buffer.from(
          JSON.stringify({ ...v, tag: Buffer.alloc(16).toString("base64") }),
        ),
      ],
    ])
      assert.throws(() => openLogin(other, p, d, b), /invalid_login_request/);
  }
  assert.ok(RETRYABLE["login.read"] && RETRYABLE["login.picture"]);
  for (const op of [
    "login.fill",
    "login.auth",
    "login.close",
    "login.release",
    "cookies.clear",
  ])
    assert.equal(RETRYABLE[op], false);
});

test("호출 주체, 문서와 칸 조건, 중복, 바이트 상한, 앞 단계 제출을 Chromium에 닿기 전에 검사한다", () => {
  const doc = {
    id: "A",
    parent: null,
    loader: "L",
    url: "https://id.example.test/",
    timeOrigin: 1,
  };
  const field = {
    n: 0,
    kind: "password",
    signature: "a".repeat(64),
    identity: "b".repeat(36),
  };
  const r = {
    ...base,
    tabId: "A",
    frameId: "A",
    documents: [doc],
    mode: "judged",
    submitted: false,
    fields: [field],
    values: { password: secret },
    submit: null,
  };
  validateLogin("login.fill", "login", r);
  for (const patch of [
    { site: undefined },
    { tabId: "" },
    { documents: [] },
    { frameId: "other" },
    { submit: undefined },
    { fields: [field, field] },
    { values: { password: "한".repeat(171) } },
    { fields: [{ ...field, kind: "code" }], values: { code: samples[1] } },
    { values: { unknown: "x" } },
    { fields: [{ ...field, signature: null }] },
  ])
    assert.throws(
      () => validateLogin("login.fill", "login", { ...r, ...patch }),
      /invalid_login_request/,
    );
  assert.throws(() => validateLogin("login.fill", "system", r));
  assert.throws(() => validateLogin("login.read", "tool", r));
  assert.throws(() =>
    validateLogin("cookies.clear", "login", { domains: ["example.test"] }),
  );
  for (const url of [
    "http://id.example.test",
    "https://id.example.test.evil.test",
    "https://127.0.0.1/",
  ])
    assert.throws(
      () =>
        validateLogin("login.fill", "login", {
          ...r,
          documents: [{ ...doc, url }],
        }),
      /blocked_site/,
    );
});

test("제출 감지의 사건은 그림 연결과 다른 열쇠로 봉인하고 한 번만 받는다", () => {
  const nonce = randomBytes(12).toString("base64url");
  const writer = new StreamCodec(key, nonce, "response", "login.watch");
  const reader = new StreamCodec(key, nonce, "response", "login.watch");
  const value = { type: "submitted", values: { password: secret } };
  const bytes = writer.seal(value);
  assert.ok(!bytes.includes(secret));
  assert.throws(() => new StreamCodec(key, nonce, "response").open(bytes));
  assert.deepEqual(reader.open(bytes), value);
  assert.throws(() => reader.open(bytes));
});

function sealedRequest(
  op: string,
  request: object,
  caller = op === "cookies.clear" ? "system" : "login",
) {
  const parts = {
    method: "POST",
    path: "/v1/" + op,
    caller,
    time: "1",
    nonce: "test",
    deadline: "1",
    body: "",
  };
  parts.body = JSON.stringify(sealLogin(key, parts, "request", request));
  return parts;
}

function testWindows(t, cdp, connection) {
  const directory = mkdtempSync(join(tmpdir(), "fos-login-"));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  return new BrowserWindows(cdp, connection, directory);
}

test("사이트 표시를 읽는 동안 최상위 문서나 주소가 바뀌면 그 후보를 돌려주지 않는다", async () => {
  const url = "https://id.example.test/login";
  const initial = { id: "F1", loaderId: "L1", url };
  const display = { siteName: "합성 이름", title: "합성 제목", iconUrls: [] };
  for (const after of [
    initial,
    { ...initial, loaderId: "L2" },
    { ...initial, url: url + "?account=changed" },
  ]) {
    let reads = 0;
    const worlds: string[] = [];
    const session = {
      send: async (method, args) => {
        if (method === "Page.getFrameTree")
          return {
            frameTree: {
              frame: reads++ === 0 ? initial : after,
              childFrames: [
                { frame: { id: "F2", parentId: "F1", loaderId: "L3", url } },
              ],
            },
          };
        if (method === "Page.createIsolatedWorld") {
          worlds.push(args.frameId);
          return { executionContextId: 1 };
        }
        assert.equal(method, "Runtime.callFunctionOn");
        assert.deepEqual(args.arguments, [{ value: url }]);
        return { result: { value: display } };
      },
    };
    const windows = {
      openings: idleOpenings,
      exclusive: (_, run) => run(),
      snapshot: async () => ({ tabs: [{ id: "T1", url }] }),
      isLogin: () => true,
      session: async () => ({ session, drop: async () => {} }),
    };
    const login = new LoginService(windows);
    const parts = sealedRequest("login.site-display", { ...base, tabId: "T1" });
    const answer = login.run(
      "login.site-display",
      key,
      parts,
      new AbortController().signal,
    );
    if (after === initial) {
      const envelope = await answer;
      assert.deepEqual(
        openLogin(
          key,
          parts,
          "response",
          Buffer.from(JSON.stringify(envelope)),
        ),
        display,
      );
    } else {
      await assert.rejects(answer, { code: "page_changed" });
    }
    assert.deepEqual(worlds, ["F1"]);
  }
});

test("판단이 본 작업 탭의 공개 표시도 최상위 머리만 읽는다", async () => {
  const url = "https://id.example.test/login";
  const display = { siteName: "합성 이름", title: "합성 제목", iconUrls: [] };
  const session = {
    send: async (method: string) => {
      if (method === "Page.getFrameTree")
        return { frameTree: { frame: { id: "F1", loaderId: "L1", url } } };
      if (method === "Page.createIsolatedWorld")
        return { executionContextId: 1 };
      return { result: { value: display } };
    },
  };
  const login = new LoginService({
    openings: idleOpenings,
    exclusive: (_, run) => run(),
    snapshot: async () => ({ tabs: [{ id: "T1", url }] }),
    isLogin: () => false,
    session: async () => ({ session, drop: async () => {} }),
  });
  const work = sealedRequest("login.site-display", {
    ...base,
    tabId: "T1",
    purpose: "work",
  });
  assert.deepEqual(
    openLogin(
      key,
      work,
      "response",
      Buffer.from(
        JSON.stringify(
          await login.run(
            "login.site-display",
            key,
            work,
            new AbortController().signal,
          ),
        ),
      ),
    ),
    display,
  );
  const asLogin = sealedRequest("login.site-display", {
    ...base,
    tabId: "T1",
    purpose: "login",
  });
  await assert.rejects(
    login.run("login.site-display", key, asLogin, new AbortController().signal),
    { code: "page_changed" },
  );
});

test("로그인과 표지 확인, 임시 탭의 명령이 멈추면 요청 중단 때 세션을 떼고 다음 작업을 실행한다", async (t) => {
  const tab = { id: "A", url: "https://id.example.test/" };
  for (const [op, request] of [
    ["login.read", { ...base, tabId: tab.id }],
    ["login.marked", {}],
    ["cookies.clear", { domains: [base.site] }],
  ] as const) {
    const started = Promise.withResolvers<void>();
    const blocked = Promise.withResolvers<never>();
    let detached = false;
    const windows = testWindows(
      t,
      {
        create: async () => tab,
        close: async () => {},
        pages: async () => [],
      },
      {
        session: async () => ({
          session: {
            send: () => {
              started.resolve();
              return blocked.promise;
            },
          },
          drop: async () => {
            detached = true;
            blocked.reject(new Error("detached"));
          },
        }),
      },
    );
    windows.snapshot = async () => ({ currentTabId: tab.id, tabs: [tab] });
    windows.isLogin = () => true;
    const controller = new AbortController();
    const result = new LoginService(windows).run(
      op,
      key,
      sealedRequest(op, request),
      controller.signal,
    );
    await started.promise;
    const next = windows.exclusive(
      new AbortController().signal,
      async () => "next",
    );
    controller.abort();
    assert.equal(detached, true, op);
    await assert.rejects(result, { message: "timeout" }, op);
    assert.equal(await next, "next", op);
  }
});

test("로그인 뒤 같은 사이트의 작업 주소로만 돌아가고 다른 사이트나 공개되지 않은 주소, 비서 도구의 요청은 옮기지 않고 거절한다", async () => {
  const work = "https://id.example.test/work";
  const login = "https://id.example.test/login";
  const tab = { id: "A", url: login };
  let frame = { id: "F1", url: login, loaderId: "L1" };
  const visited: string[] = [];
  let unreadable = false;
  const session = {
    send: async (method, args) => {
      switch (method) {
        case "Page.getFrameTree":
          return { frameTree: { frame } };
        case "Page.navigate":
          visited.push(args.url);
          frame = { ...frame, url: args.url, loaderId: "L2" };
          return { loaderId: frame.loaderId };
        case "Page.createIsolatedWorld":
          return { executionContextId: 1 };
        case "Runtime.callFunctionOn":
          if (unreadable) throw new Error("닫힌 탭");
          return {
            result: {
              value: args.arguments.length
                ? { form: { timeOrigin: 1 }, screen: { elements: [] } }
                : true,
            },
          };
        default:
          return {};
      }
    },
  };
  const windows = {
    openings: idleOpenings,
    exclusive: (_, run) => run(),
    snapshot: async () => ({ tabs: [tab] }),
    isLogin: () => false,
    session: async () => ({ session, drop: async () => {} }),
  };
  const service = new LoginService(windows);
  const resume = (originalUrl: string, caller?: string) =>
    service.run(
      "login.resume",
      key,
      sealedRequest(
        "login.resume",
        {
          ...base,
          purpose: "work",
          tabId: tab.id,
          url: login,
          originalUrl,
        },
        caller,
      ),
      new AbortController().signal,
    );

  for (const outside of [
    "https://other.example.net/work",
    "http://id.example.test/work",
    "https://127.0.0.1/work",
  ])
    await assert.rejects(resume(outside), ScreenFailure, outside);
  await assert.rejects(resume(work, "tool"), ScreenFailure);
  assert.deepEqual(visited, []);
  await resume(work);
  assert.deepEqual(visited, [work]);

  // 닫힌 탭처럼 같은 문서를 끝내 읽지 못하면 요청의 시간 상한까지 창을 잡지 않고 거절한다
  frame = { ...frame, url: login, loaderId: "L1" };
  unreadable = true;
  await assert.rejects(resume(work), { message: "page_changed" });
});

test("로그인 부모를 먼저 닫아도 남은 팝업과 구독만 정리하고 일반 창의 자식은 건드리지 않는다", async (t) => {
  const pages = new Map([
    ["popup", "login"],
    ["child", "popup"],
    ["other", "work"],
  ]);
  const targets = Object.assign(new EventEmitter(), {
    send: async () => ({
      targetInfos: [...pages].map(([targetId, openerId]) => ({
        type: "page",
        targetId,
        openerId,
      })),
    }),
  });
  const browser = { newBrowserCDPSession: async () => targets };
  const windows = testWindows(
    t,
    {
      create: async (url) => ({ id: "login", url }),
      pages: async () =>
        [...pages.keys()].map((id) => ({
          id,
          url: "https://id.example.test/",
        })),
      close: async (id) => assert.ok(pages.delete(id)),
    },
    { get: async () => browser },
  );
  const signal = new AbortController().signal;
  await windows.temporary("dedicated", signal);
  const service = new LoginService(windows);
  for (const id of ["login", "popup", "child", "other"]) {
    for (const mode of ["provider", "card"]) {
      const watch = id + ":" + mode;
      service.watching.set(watch, {
        tab: id,
        stop: () => service.watching.delete(watch),
      });
    }
  }
  const close = (tabId: string) =>
    service.run(
      "login.close",
      key,
      sealedRequest("login.close", { ...base, tabId }),
      signal,
    );
  await close("login");
  assert.deepEqual([...pages.keys()], ["other"]);
  assert.deepEqual(
    [...service.watching.keys()],
    ["other:provider", "other:card"],
  );
  await close("login");
  assert.equal(windows.isLogin("login"), false);
  await assert.rejects(close("work"), { message: "page_changed" });
  assert.deepEqual([...pages.keys()], ["other"]);
  assert.deepEqual(
    [...service.watching.keys()],
    ["other:provider", "other:card"],
  );
});

test("로그인 창이나 팝업에 프레임의 창이 떠 있으면 로그인 표시를 남기고, 사람이 답한 뒤의 닫기가 모두 닫는다", async (t) => {
  for (const asking of ["popup", "login"]) {
    const pages = new Map([
      ["login", undefined],
      ["popup", "login"],
      ["other", undefined],
    ]);
    const targets = Object.assign(new EventEmitter(), {
      send: async () => ({
        targetInfos: [...pages].map(([targetId, openerId]) => ({
          type: "page",
          targetId,
          openerId,
        })),
      }),
    });
    let open = true;
    const windows = testWindows(
      t,
      safeClose(
        {
          version: async () => {},
          create: async (url) => ({ id: "login", url }),
          pages: async () =>
            [...pages.keys()].map((id) => ({
              id,
              url: "https://id.example.test/",
            })),
          close: async (id) => assert.ok(pages.delete(id)),
        },
        {
          current: (id) =>
            open && id === asking
              ? { id: 1, kind: "confirm", message: "", urls: [], framed: true }
              : undefined,
          moving: () => false,
          waiting: () => undefined,
          sending: () => false,
          stopped: () => {},
          watch: () => () => {},
          dismiss: async () => false,
        },
      ),
      { get: async () => ({ newBrowserCDPSession: async () => targets }) },
    );
    const { signal } = new AbortController();
    await windows.temporary("dedicated", signal);
    const service = new LoginService(windows);
    const close = () =>
      service.run(
        "login.close",
        key,
        sealedRequest("login.close", { ...base, tabId: "login" }),
        signal,
      );
    for (let again = 0; again < 2; again++) {
      await assert.rejects(close(), { message: "page_changed" });
      assert.ok(windows.isLogin(asking), asking);
      assert.ok(pages.has("login") && pages.has(asking), asking);
    }
    open = false;
    await close();
    assert.deepEqual([...pages.keys()], ["other"], asking);
    assert.equal(windows.isLogin("login"), false);
  }
});

test("새로 연 전용 창은 값을 넣은 적도 팝업도 없을 때만 비서의 작업 창으로 돌리고, 간편인증을 그만두면 그 작업 창을 닫는다", async (t) => {
  const pages = new Map([
    ["fresh", ""],
    ["popup", "fresh"],
  ]);
  const targets = Object.assign(new EventEmitter(), {
    send: async () => ({
      targetInfos: [...pages].map(([targetId, openerId]) => ({
        type: "page",
        targetId,
        openerId,
      })),
    }),
  });
  const session = { send: async () => ({}) };
  const windows = testWindows(
    t,
    {
      create: async (url) => ({ id: "fresh", url }),
      pages: async () =>
        [...pages.keys()].map((id) => ({
          id,
          url: "https://id.example.test/",
        })),
      close: async (id) => assert.ok(pages.delete(id)),
    },
    {
      get: async () => ({ newBrowserCDPSession: async () => targets }),
      session: async () => ({ session, drop: async () => {} }),
    },
  );
  const { signal } = new AbortController();
  await windows.temporary("dedicated", signal);
  const service = new LoginService(windows);
  const run = (op, purpose = "login", caller = "login") => {
    const parts = sealedRequest(op, { ...base, tabId: "fresh", purpose });
    return service.run(op, key, { ...parts, caller }, signal);
  };
  const release = (...rest) => run("login.release", ...rest);
  await assert.rejects(release(), { message: "page_changed" }, "팝업이 남았다");
  pages.delete("popup");
  await assert.rejects(release("auth"), { message: "invalid_login_request" });
  await assert.rejects(release("login", "tool"), {
    message: "invalid_login_request",
  });
  windows.markFilled("fresh");
  await assert.rejects(release(), { message: "page_changed" }, "값을 넣었다");
  assert.ok(windows.isLogin("fresh"));

  windows.release("fresh");
  await windows.temporary("dedicated", signal);
  await release();
  assert.equal(windows.isLogin("fresh"), false);
  await assert.rejects(run("login.close"), { message: "page_changed" });
  assert.ok(pages.has("fresh"), "로그인 닫기는 작업 창을 닫지 않는다");
  await run("login.close", "auth");
  assert.ok(!pages.has("fresh"));
});

test("쿠키 삭제는 서명한 시스템 요청의 도메인 경계와 파티션을 지키고 실패해도 빈 탭을 닫는다", async () => {
  const calls = [];
  const session = {
    send: async (method, params) => {
      if (method === "Storage.getCookies")
        return {
          cookies: [
            {
              name: "one",
              domain: ".id.example.test",
              path: "/",
              partitionKey: {
                topLevelSite: "https://example.test",
                hasCrossSiteAncestor: false,
              },
            },
            { name: "other", domain: "badexample.test", path: "/" },
            {
              name: "opaque",
              domain: "example.test",
              path: "/",
              partitionKeyOpaque: true,
            },
          ],
        };
      calls.push([method, params]);
      throw new Error(secret);
    },
  };
  const service = new LoginService({
    openings: idleOpenings,
    exclusive: (_, work) => work(),
    temporary: async () => ({ id: "temp" }),
    session: async () => ({ session, drop: async () => {} }),
    closeTemporary: async (id) => calls.push(["close", id]),
  });
  const parts = {
    method: "POST",
    path: "/v1/cookies.clear",
    caller: "system",
    time: "1",
    nonce: "test",
    deadline: "1",
    body: "",
  };
  parts.body = JSON.stringify(
    sealLogin(key, parts, "request", { domains: ["example.test"] }),
  );
  await assert.rejects(
    service.run("cookies.clear", key, parts, new AbortController().signal),
    { message: "page_changed" },
  );
  assert.deepEqual(calls, [
    [
      "Network.deleteCookies",
      {
        name: "one",
        domain: ".id.example.test",
        path: "/",
        partitionKey: {
          topLevelSite: "https://example.test",
          hasCrossSiteAncestor: false,
        },
      },
    ],
    ["close", "temp"],
  ]);
});

test(
  "같은 탭의 302 응답으로만 거친 제공자는 최상위 문서 요청 사건으로 전한다",
  { skip: !executablePath, timeout: 15000 },
  async (t) => {
    const signal = AbortSignal.any([t.signal, AbortSignal.timeout(10000)]);
    const profile = mkdtempSync(join(tmpdir(), "login-provider-"));
    const chromiumProcess = spawn(
      executablePath!,
      [
        "--headless",
        "--no-sandbox",
        "--no-proxy-server",
        "--no-first-run",
        "--no-default-browser-check",
        "--use-mock-keychain",
        "--password-store=basic",
        "--remote-debugging-port=0",
        "--host-resolver-rules=MAP id.example.test 127.0.0.1, MAP account.example.net 127.0.0.1",
        "--user-data-dir=" + profile,
        "about:blank",
      ],
      { stdio: ["ignore", "ignore", "pipe"] },
    );
    const exited = once(chromiumProcess, "exit").then(
      () => true,
      () => true,
    );
    const waitForExit = () =>
      Promise.race([exited, delay(1000, false, { ref: false })]);
    t.after(async () => {
      try {
        chromiumProcess.kill();
        if (!(await waitForExit())) {
          chromiumProcess.kill("SIGKILL");
          assert.ok(await waitForExit(), "Chromium이 종료되지 않았다");
        }
      } finally {
        chromiumProcess.stderr.destroy();
        chromiumProcess.unref();
        rmSync(profile, { recursive: true, force: true });
      }
    });
    let endpoint = "";
    let output = "";
    for await (const [chunk] of on(chromiumProcess.stderr, "data", {
      signal,
    })) {
      output += chunk.toString();
      endpoint = /DevTools listening on (ws:\/\/\S+)/.exec(output)?.[1] ?? "";
      if (endpoint) break;
    }
    chromiumProcess.stderr.resume();
    const address = new URL(endpoint);
    const port = Number(address.port);
    const browser = await connectBrowser(port, signal);
    t.after(() => browser.close());
    const { targetInfos } = await browser.send("Target.getTargets");
    const tab = targetInfos.find((target) => target.type === "page");
    assert.ok(tab);
    const tabId = tab.targetId;
    const page = await ScreenCdp.connect(
      `ws://${address.host}/devtools/page/${tabId}`,
      signal,
    );
    t.after(() => page.close());
    const site = createServer((request, response) => {
      const port = site.address().port;
      if (request.url === "/start") {
        response.writeHead(302, {
          Location: `http://account.example.net:${port}/account`,
        });
      } else if (request.url === "/account") {
        response.writeHead(302, {
          Location: `http://id.example.test:${port}/done`,
        });
      }
      response.end("완료");
    });
    site.listen(0, "127.0.0.1");
    t.after(() => site.close());
    await once(site, "listening", { signal });
    const baseUrl = `http://id.example.test:${site.address().port}`;
    const start = baseUrl + "/start";
    const done = baseUrl + "/done";
    const windows = {
      openings: idleOpenings,
      exclusive: (_, work) => work(),
      isLogin: (id) => id === tabId,
      snapshot: async () => ({ tabs: [{ id: tabId, url: tab.url }] }),
    };
    const nonce = randomBytes(12).toString("base64url");
    const sender = new StreamCodec(key, nonce, "request", "login.watch");
    const receiver = new StreamCodec(key, nonce, "response", "login.watch");
    const messages: Record<string, unknown>[] = [];
    const events = new EventEmitter();
    const subscription = "redirect-test";
    const socket = Object.assign(new EventEmitter(), {
      bufferedAmount: 0,
      terminate: () => socket.emit("close"),
      send: (bytes, callback) => {
        const message = receiver.open(bytes);
        messages.push(message);
        if (message.type === "accepted") events.emit("accepted");
        if (message.type === "navigated" && message.url === done)
          events.emit("committed");
        callback();
      },
    });
    loginWatch(
      socket,
      {
        key,
        login: new LoginService(windows),
        stream: { windows, port },
      },
      nonce,
      5000,
    );
    t.after(() => socket.terminate());
    const accepted = once(events, "accepted", { signal });
    socket.emit(
      "message",
      sender.seal({
        type: "open",
        tabId,
        subscription,
        mode: "provider",
        deadlineMs: 5000,
      }),
      true,
    );
    await accepted.catch((cause) => {
      throw new Error("제공자 구독을 시작하지 못했다", { cause });
    });
    await Promise.all([
      page.send("Page.navigate", { url: start }).then((reply) => {
        assert.equal(reply.errorText, undefined);
      }),
      once(events, "committed", { signal }).catch((cause) => {
        throw new Error("제공자 경유 뒤 작업 주소로 돌아오지 않았다", {
          cause,
        });
      }),
    ]);
    assert.deepEqual(
      messages.find((message) => message.host === "account.example.net"),
      {
        tabId,
        subscription,
        type: "document_request",
        host: "account.example.net",
      },
    );
    assert.deepEqual(
      messages
        .filter((message) => message.type === "navigated")
        .map((message) => message.url),
      [done],
    );
  },
);

/** 합성 HTTPS 화면을 실제 Chromium 으로 열고 사람 제출 감지를 건다. `html` 은 주소의 경로마다 보일 화면이다. */
async function watchSubmits(t, html: (path: string, query: string) => string) {
  const signal = AbortSignal.any([t.signal, AbortSignal.timeout(15000)]);
  const probe = createServer().listen(0, "127.0.0.1");
  await once(probe, "listening", { signal });
  const { port } = probe.address();
  probe.close();
  await once(probe, "close", { signal });
  const browser = await chromium.launch({
    executablePath,
    args: [
      "--no-sandbox",
      "--disable-dev-shm-usage",
      "--no-proxy-server",
      "--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE 127.0.0.1",
      `--remote-debugging-port=${port}`,
    ],
  });
  t.after(() => browser.close());
  const page = await browser.newPage();
  await page.route("**/*", (route) =>
    route.fulfill({
      contentType: "text/html; charset=utf-8",
      body: html(
        new URL(route.request().url()).pathname,
        new URL(route.request().url()).search,
      ),
    }),
  );
  await page.goto("https://id.example.test/login");
  const session = await page.context().newCDPSession(page);
  const tabId = (await session.send("Target.getTargetInfo")).targetInfo
    .targetId;
  const windows = {
    openings: idleOpenings,
    exclusive: (_, work) => work(),
    isLogin: (id) => id === tabId,
    snapshot: async () => ({ tabs: [{ id: tabId, url: page.url() }] }),
  };
  const nonce = randomBytes(12).toString("base64url");
  const sender = new StreamCodec(key, nonce, "request", "login.watch");
  const receiver = new StreamCodec(key, nonce, "response", "login.watch");
  const submitted = [];
  const unread = [];
  /** 지켜보며 나간 모든 사건과 기록이다. */
  const sent: unknown[] = [];
  const events = new EventEmitter();
  const socket = Object.assign(new EventEmitter(), {
    bufferedAmount: 0,
    terminate: () => socket.emit("close"),
    send: (bytes, callback) => {
      const message = receiver.open(bytes);
      sent.push(message);
      if (message.type === "submitted") submitted.push(message);
      if (message.type === "unread") unread.push(message);
      events.emit(message.type);
      callback();
    },
  });
  loginWatch(
    socket,
    {
      key,
      login: new LoginService(windows),
      stream: { windows, port },
    },
    nonce,
    5000,
  );
  t.after(() => socket.terminate());
  const accepted = once(events, "accepted", { signal });
  socket.emit(
    "message",
    sender.seal({
      type: "open",
      tabId,
      subscription: "submit-test",
      mode: "human",
      site: "example.test",
      host: "id.example.test",
      deadlineMs: 15000,
    }),
    true,
  );
  await accepted;
  // 받은 사건이 이번 것인지 낸 값으로 가린다. 앞에서 낸 값을 다시 내면 앞 화면의 사건을 이번 것으로 받는다
  const used = new Set<string>();
  // 값은 실패 출력에 남기지 않고 맞는지만 본다
  const submit = async (value: string, button: string) => {
    assert.ok(!used.has(value), `${button} 앞에서 이미 낸 비밀번호다`);
    used.add(value);
    await page.locator("[type=password]").fill(value);
    await page.getByRole("button", { name: button }).click();
    const end = performance.now() + 3000;
    while (submitted.at(-1)?.values.password !== value) {
      assert.ok(
        performance.now() < end,
        `${button} 뒤 마지막 비밀번호가 다르다`,
      );
      await delay(25);
    }
    return submitted.at(-1);
  };
  return { page, submit, submitted, unread, sent, stop: socket.terminate };
}

test(
  "원격 화면의 읽기 전용 비밀번호 칸이 채워져 있으면 값은 보내지 않고, 읽지 못한 칸이 있었다는 것만 알린다",
  { skip: !executablePath, timeout: 20000 },
  async (t) => {
    const { page, submitted, unread } = await watchSubmits(
      t,
      () => `<form onsubmit="return false"><input name="username">
          <input type="password" name="keypad-secret" value="${secret}" readonly><button>로그인</button></form>`,
    );
    await page.getByRole("button", { name: "로그인" }).click();
    const end = performance.now() + 3000;
    while (!unread.length) {
      assert.ok(performance.now() < end, "읽지 못한 칸을 알리지 않았다");
      await delay(25);
    }
    assert.equal(submitted.length, 0);
    assert.ok(!("field" in unread[0]), "칸 해시를 알렸다");
    assert.ok(!JSON.stringify(unread).includes("keypad-secret"));
    assert.ok(!JSON.stringify(unread).includes(secret));
  },
);

test(
  "원격 화면의 보안 키패드 칸이 비어 있을 때 다른 단추를 누르면 읽지 못한 칸이 있었다고 알리지 않고, 옮겨 간 화면의 로그인은 그대로 전한다",
  { skip: !executablePath, timeout: 20000 },
  async (t) => {
    const { page, submit, unread } = await watchSubmits(t, (path) =>
      path === "/login"
        ? `<input type="password" name="keypad" readonly><button type="button">아이디로 로그인</button>`
        : `<form onsubmit="return false"><input name="username"><input type="password" name="pw"><button>로그인</button></form>`,
    );
    await page.getByRole("button", { name: "아이디로 로그인" }).click();
    await page.goto("https://id.example.test/id-login");
    await page.locator("[name=username]").fill("user");
    // 사건은 누른 차례로 온다. 뒤의 제출이 왔는데 알림이 없으면 앞에서 보내지 않은 것이다
    const event = await submit(secret, "로그인");
    assert.ok(event.values.username === "user", "아이디가 다르다");
    assert.equal(unread.length, 0);
  },
);

test(
  "원격 화면 로그인은 다른 단추를 누르거나 틀린 값을 낸 뒤 다시 낸 값도 전한다",
  { skip: !executablePath, timeout: 20000 },
  async (t) => {
    // 틀린 값을 낸 뒤 문서를 다시 여는 사이트다. 감지는 다음 문서에서도 이어져야 한다
    const { page, submit } = await watchSubmits(
      t,
      () => `<form action="/login"><input name="username"><input type="password">
          <button type="button">비밀번호 보기</button><button>로그인</button></form>`,
    );
    await page.locator("[name=username]").fill("user");
    await submit("synthetic-part", "비밀번호 보기");
    await Promise.all([
      page.waitForNavigation(),
      submit("synthetic-wrong", "로그인"),
    ]);
    await submit(secret, "로그인");
  },
);

test(
  "원격 화면 로그인은 비밀번호 칸만 있는 재입력 화면은 같은 칸으로, 2차 비밀번호 화면은 다른 칸으로 알린다",
  { skip: !executablePath, timeout: 20000 },
  async (t) => {
    const password =
      '<input type="password" name="pw" id="pw" autocomplete="current-password">';
    const fields = {
      "/login": `<input name="username">${password}`,
      "/retry": password,
      "/pin": '<input type="password" name="pin" inputmode="numeric">',
      "/label": '<label>2차 비밀번호 <input type="password"></label>',
      "/blank": '<input type="password">',
    };
    const { page, submit } = await watchSubmits(
      t,
      (path) =>
        `<form onsubmit="return false">${fields[path]}<button>확인</button></form>`,
    );
    const on = async (path: string, value: string) => {
      await page.goto("https://id.example.test" + path);
      if (path === "/login") await page.locator("[name=username]").fill("user");
      const event = await submit(value, "확인");
      assert.ok(
        (event.values.username === "user") === (path === "/login"),
        `${path} 의 아이디가 다르다`,
      );
      return event.field;
    };
    const login = await on("/login", "synthetic-wrong");
    assert.match(login ?? "", /^[0-9a-f]{64}$/);
    assert.equal(await on("/retry", secret), login);
    const pin = await on("/pin", "482913");
    assert.match(pin ?? "", /^[0-9a-f]{64}$/);
    assert.notEqual(pin, login);
    const label = await on("/label", "synthetic-second");
    assert.match(label ?? "", /^[0-9a-f]{64}$/);
    assert.notEqual(label, login);
    // 알아볼 정보가 하나도 없는 칸은 같은 칸이라고 알리지 않는다
    assert.equal(await on("/blank", "synthetic-blank"), undefined);
  },
);

test(
  "원격 화면 로그인은 비밀번호를 낸 화면을, 화면 요약의 주소와 칸 이름으로 만든 것과 같은 해시로 알린다",
  { skip: !executablePath, timeout: 20000 },
  async (t) => {
    const { page, submit } = await watchSubmits(t, (path, query) =>
      path === "/blank"
        ? `<form onsubmit="return false"><input type="password"><button>확인</button></form>`
        : `<form onsubmit="return false"><input name="username"><label for="pw">${query.includes("account") ? "계좌 비밀번호" : "비밀번호"}</label><input type="password" name="${"p".repeat(50)}" id="pw" autocomplete="current-password"><button>확인</button></form>`,
    );
    const screen = async (path: string) => {
      await page.goto("https://id.example.test" + path);
      const { url, elements } = (await page.evaluate(
        loginScreenExpression(),
      )) as { url: string; elements: Record<string, string>[] };
      const field = elements.find((each) => each.type === "password")!;
      const event = await submit(secret + path, "확인");
      // Control Plane 의 LoginScreenDigest.passwordScreen 과 같은 글이다
      assert.equal(
        event.screen,
        createHash("sha256")
          .update(
            [url, field.label, field.name, field.id, field.autocomplete].join(
              "\n",
            ),
          )
          .digest("hex"),
      );
      return event.screen;
    };
    const login = await screen("/login?next=1");
    assert.equal(await screen("/login?next=2"), login);
    assert.notEqual(await screen("/other"), login);
    // 주소와 칸 이름이 같아도 이름표가 다르면 다른 화면이다
    assert.notEqual(await screen("/login?step=account"), login);
    await page.goto("https://id.example.test/blank");
    assert.ok(!("screen" in (await submit("synthetic-blank", "확인"))));
  },
);

test("결제 창에 넣는 요청은 다른 호스트, 다른 사이트, http 주소와 출처가 다른 끼워진 화면을 거절한다", () => {
  const picked = (n: number) => ({
    n,
    signature: "a".repeat(64),
    identity: "b".repeat(36),
  });
  const request = (url: string, top = "https://id.example.test/") => ({
    ...base,
    purpose: "payment",
    tabId: "A",
    frameId: "B",
    documents: [
      { id: "A", parent: null, loader: "L", url: top, timeOrigin: 1 },
      { id: "B", parent: "A", loader: "M", url, timeOrigin: 1 },
    ],
    fields: [{ ...picked(0), kind: "phone" }],
    values: { phone },
    submit: picked(1),
  });
  const check = (...args: Parameters<typeof request>) =>
    validateLogin("login.auth", "login", request(...args));
  check("https://id.example.test/pay");
  for (const [name, url] of [
    ["다른 호스트", "https://pay.example.test/pay"],
    ["다른 사이트", "https://id.other.test/pay"],
    ["http", "http://id.example.test/pay"],
    ["다른 출처", "https://id.example.test:8443/pay"],
  ])
    assert.throws(() => check(url), { code: "blocked_site" }, name);
  assert.throws(() =>
    check("https://pay.example.test/", "https://pay.example.test/"),
  );
});

test(
  "합성 HTTPS 사이트에서 서명한 요청과 결과, 창과 입력 경계를 검사한다",
  { skip: !executablePath },
  async (t) => {
    const browser = await chromium.launch({
      executablePath,
      args: ["--no-sandbox", "--disable-dev-shm-usage"],
    });
    t.after(() => browser.close());
    await selectors.register(
      "foslogin",
      { content: selectorEngine() },
      { contentScript: true },
    );
    const context = await browser.newContext();
    const page = await context.newPage();
    const other = await context.newPage();
    const session = await context.newCDPSession(page);
    const tabId = (await session.send("Target.getTargetInfo")).targetInfo
      .targetId;
    const html = new Map<string, string>();
    await context.route("**/*", (route) =>
      route.fulfill({
        contentType: "text/html; charset=utf-8",
        body:
          html.get(new URL(route.request().url()).pathname) ?? "<p>빈 문서</p>",
      }),
    );
    await other.setContent('<input autofocus oninput="window.received=true">');
    const log: unknown[] = [];
    let dedicated = true;
    let connection = session;
    const windows = {
      openings: idleOpenings,
      exclusive: (_, work) => work(),
      snapshot: async () => ({ tabs: [{ id: tabId, url: page.url() }] }),
      isLogin: (id: string) => dedicated && id === tabId,
      order: { ancestors: () => [] },
      markFilled: () => {},
      kept: () => new KeptFrames(),
      session: async (id: string) =>
        id === tabId ? { page, session: connection } : null,
    };
    const login = new LoginService(windows);
    const server = createService({
      key,
      allowed: "127.0.0.1",
      cdp: {},
      login,
      rejects: { rejected: (e) => log.push(e) },
    });
    server.listen(0, "127.0.0.1");
    await once(server, "listening");
    t.after(() => server.close());
    const call = async (op: string, r, caller = "login") => {
      const parts = {
        method: "POST",
        path: "/v1/login." + op,
        caller,
        time: String(Date.now()),
        deadline: "7000",
        nonce: randomBytes(12).toString("base64url"),
        body: "",
      };
      parts.body = JSON.stringify(sealLogin(key, parts, "request", r));
      const headers = Object.fromEntries(
        Object.entries(HEADERS).map(([k, v]) => [
          v,
          k === "signature" ? signRequest(authKey(key), parts) : parts[k],
        ]),
      );
      const response = await fetch(
        "http://127.0.0.1:" + server.address().port + parts.path,
        { method: "POST", headers, body: parts.body },
      );
      const bytes = Buffer.from(await response.arrayBuffer());
      assert.equal(
        response.headers.get(HEADERS.signature),
        signResponse(authKey(key), parts.nonce, response.status, bytes),
      );
      for (const value of samples)
        assert.ok(
          ![parts.body, bytes.toString(), JSON.stringify(log)].some((s) =>
            s.includes(value),
          ),
          "입력값이 전송 또는 기록에 남았다",
        );
      const envelope = JSON.parse(bytes.toString());
      if (!envelope.ok) return envelope;
      const result = openLogin(
        key,
        parts,
        "response",
        Buffer.from(JSON.stringify(envelope.result)),
      );
      for (const value of samples)
        assert.ok(
          !withoutBrowserNumbers(result).includes(value),
          "결과에 입력값이 남았다",
        );
      return result;
    };
    const read = async (purpose = "login", extra = {}) =>
      call("read", { ...base, purpose, tabId, ...extra });
    const load = async (body: string, purpose = "login") => {
      html.set("/", body);
      // 간편인증의 본인 정보는 비서의 작업 창에 넣는다
      dedicated = purpose === "login";
      await page.goto("https://id.example.test/");
      const result = await read(purpose);
      assert.ok(result.documents, result.code);
      return result;
    };
    const plan = (result, kinds, values, mode = "judged") => {
      const frame = result.frames.at(-1);
      const fields = frame.screen.elements
        .filter((e) => e.basic)
        .map((e, i) => ({ ...e, kind: kinds[i] }));
      return {
        ...base,
        tabId,
        documents: result.documents,
        frameId: frame.frameId,
        mode,
        submitted: false,
        fields,
        values,
        submit: frame.screen.elements.find((e) => e.tag === "button") ?? null,
      };
    };
    const form =
      '<form onsubmit="event.preventDefault();window.sent=true"><input autocomplete="username"><input type="password"><button>로그인</button></form>';
    const credentials = (result) =>
      plan(result, ["username", "password"], {
        username: "account",
        password: secret,
      });
    await t.test(
      "로그인 표시 요청은 최상위 머리만 읽고 유효한 HTTPS 아이콘 주소를 세 개까지 센다",
      async () => {
        const root = "https://id.example.test";
        html.set(
          "/",
          `<!doctype html><head>
        <meta property="OG:SITE_NAME" content=" ">
        <meta name="og:site_name" content=" 공개 이름 ">
        <title>${"🟦".repeat(260)}</title><base href="/assets/">
        <link rel="icon" href="data:image/png;base64,AA==">
        <link rel="icon" href="https://a@id.example.test/private.ico">
        <link rel="icon" href="${"/" + "x".repeat(2050)}">
        <link rel="shortcut ICON" href="first.ico">
        <link rel="icon" href="/assets/first.ico">
        <link rel="icon" href="second.ico">
        <link rel="icon" href="third.ico">
        <link rel="icon" href="fourth.ico">
        </head><body><iframe src="/inner"></iframe></body>`,
        );
        html.set(
          "/inner",
          '<meta property="og:site_name" content="하위 이름">',
        );
        await page.goto(root);
        const request = { ...base, tabId };
        assert.deepEqual(await call("site-display", request), {
          siteName: "공개 이름",
          title: "🟦".repeat(256),
          iconUrls: ["first.ico", "second.ico", "third.ico"].map(
            (name) => root + "/assets/" + name,
          ),
        });
        assert.equal(
          (await call("site-display", request, "tool")).code,
          "invalid_login_request",
        );
        assert.equal(
          (await call("site-display", { ...request, purpose: "work" })).code,
          "page_changed",
        );
        assert.equal(
          (
            await call("site-display", {
              ...request,
              host: "other.example.test",
            })
          ).code,
          "blocked_site",
        );
        assert.ok(!JSON.stringify(log).includes("공개 이름"));
      },
    );
    await t.test(
      "현재 로그인 주소로 풀리는 아이콘 링크는 쿼리를 후보에 남기지 않는다",
      async () => {
        html.set(
          "/",
          '<link rel="icon" href="#"><link rel="icon" href="/logo.png">',
        );
        await page.goto("https://id.example.test/?state=probe-query");
        const result = await call("site-display", { ...base, tabId });
        assert.deepEqual(result.iconUrls, ["https://id.example.test/logo.png"]);
      },
    );
    await t.test(
      "표시 후보를 읽은 직후 같은 문서의 주소가 바뀌면 후보를 버린다",
      async (sub) => {
        html.set("/", "<title>주소 변경 전</title>");
        await page.goto("https://id.example.test/");
        const send = session.send.bind(session);
        sub.mock.method(session, "send", async (method, params) => {
          const result = await send(method, params);
          if (
            method === "Runtime.callFunctionOn" &&
            params.functionDeclaration.includes("readSiteDisplay")
          )
            await page.evaluate(() => history.pushState({}, "", "?changed=1"));
          return result;
        });
        assert.equal(
          (await call("site-display", { ...base, tabId })).code,
          "page_changed",
        );
      },
    );
    await t.test(
      "기존 로그인 값을 지우고 영문과 특수문자는 키 사건으로, 한글은 완성된 글로 넣는다",
      async () => {
        const result = await load(
          form
            .replace(
              '<input autocomplete="username">',
              '<input autocomplete="username" value="old-user">',
            )
            .replace(
              '<input type="password">',
              '<input type="password" value="old-password">',
            ),
        );
        const password = "A!한글🙂~";
        await page.evaluate(() => {
          const field =
            document.querySelector<HTMLInputElement>("[type=password]")!;
          const log: string[] = [];
          for (const type of ["keydown", "keypress", "keyup", "input"]) {
            field.addEventListener(type, (event) => {
              if (!event.isTrusted) return;
              log.push(
                type === "input"
                  ? `input:${(event as InputEvent).data}`
                  : `${type}:${(event as KeyboardEvent).key}`,
              );
            });
          }
          field.form!.addEventListener("submit", () => {
            document.body.dataset.testKeys = JSON.stringify(log);
          });
        });
        const filled = await call(
          "fill",
          plan(result, ["username", "password"], {
            username: "새계정A",
            password,
          }),
        );
        assert.equal(filled.submitted, true, filled.code);
        assert.equal(
          await page.locator("[autocomplete=username]").inputValue(),
          "새계정A",
        );
        assert.equal(
          await page.locator("[type=password]").inputValue(),
          password,
        );
        const typed = (key: string) =>
          ["keydown", "keypress", "input", "keyup"].map(
            (type) => `${type}:${key}`,
          );
        assert.deepEqual(
          JSON.parse(
            (await page.locator("body").getAttribute("data-test-keys"))!,
          ),
          [...typed("A"), ...typed("!"), "input:한글🙂", ...typed("~")],
        );
      },
    );
    await t.test(
      "카드로 비밀번호를 넣은 응답은 원격 화면의 제출 감지와 같은 칸 해시를 알리고, 칸 이름과 값은 알리지 않는다",
      async () => {
        const submit = async (password: string) => {
          const result = await load(
            form.replace('<input type="password">', password),
          );
          await page.evaluate(`window.watched = [];
            window.binding = (line) => window.watched.push(line);
            (${loginForm})({ op: "watch", binding: "binding" })`);
          const filled = await call("fill", credentials(result));
          assert.equal(filled.submitted, true, filled.code);
          const lines = await page.evaluate<string[]>("window.watched");
          const { field } = JSON.parse(lines.at(-1)!.split("\n").at(-1)!);
          assert.equal(filled.passwordField, passwordFieldHash(field));
          return filled;
        };
        const login = await submit(
          '<input type="password" name="member-secret" maxlength="20">',
        );
        assert.match(login.passwordField, /^[0-9a-f]{64}$/);
        assert.ok(!JSON.stringify(login).includes("member-secret"));
        assert.ok(!JSON.stringify(login).includes(secret));
        const pin = await submit(
          '<input type="password" name="member-secret" maxlength="6">',
        );
        assert.notEqual(pin.passwordField, login.passwordField);
        // 알아볼 정보가 하나도 없는 칸이면 해시를 알리지 않는다
        assert.equal(
          (await submit('<input type="password">')).passwordField,
          undefined,
        );
      },
    );
    await t.test(
      "첫 키 뒤 초점이 다른 칸으로 바뀌면 남은 비밀번호를 보내지 않고 채운 칸을 비운다",
      async () => {
        const result = await load(form);
        await page.evaluate(() => {
          document.querySelector("[type=password]")!.addEventListener(
            "input",
            () => {
              document
                .querySelector<HTMLInputElement>("[autocomplete=username]")!
                .focus();
            },
            { once: true },
          );
        });
        const filled = await call("fill", credentials(result));
        assert.equal(filled.code, "page_changed");
        assert.equal(await page.locator("[type=password]").inputValue(), "");
        assert.equal(
          await page.locator("[autocomplete=username]").inputValue(),
          "",
        );
        assert.equal(await page.evaluate(() => !!window.sent), false);
      },
    );
    await t.test(
      "공개 HTTP는 작업 탭의 판단에만 읽고 로그인 창의 읽기는 거절한다",
      async () => {
        html.set("/", form);
        await page.goto("http://id.example.test/");
        assert.equal((await read()).code, "blocked_site");
        dedicated = false;
        try {
          const top = await call("read", { tabId, purpose: "work" }, "tool");
          assert.equal(top.documents[0].url, page.url());
          assert.equal(
            (await call("read", { tabId, purpose: "work" }, "system")).code,
            "blocked_site",
          );
          const result = await call(
            "read",
            { ...base, tabId, purpose: "work" },
            "tool",
          );
          assert.ok(
            result.frames[0].screen.elements.some(
              (element) => element.type === "password",
            ),
          );
        } finally {
          dedicated = true;
        }
      },
    );
    await t.test(
      "조각 주소에 멈춘 작업 탭은 같은 주소로 복귀해도 새 문서를 읽는다",
      async () => {
        html.set("/", form);
        const url = "https://id.example.test/#section";
        await page.goto(url);
        const before = await page.evaluate(() => performance.timeOrigin);
        dedicated = false;
        try {
          const result = await call("resume", {
            ...base,
            tabId,
            purpose: "work",
            url,
            originalUrl: url,
          });
          assert.equal(result.documents?.[0].url, url);
          assert.notEqual(result.documents[0].timeOrigin, before);
        } finally {
          dedicated = true;
        }
      },
    );
    await t.test(
      "로그인 주소가 조각 주소면 로그인 탭을 다시 열 때 새 문서를 읽는다",
      async () => {
        html.set("/", form);
        const url = "https://id.example.test/#/login";
        await page.goto(url);
        const before = await page.evaluate(() => performance.timeOrigin);
        const result = await call("reopen", { ...base, tabId, url });
        assert.equal(result.documents?.[0].url, url);
        assert.notEqual(result.documents[0].timeOrigin, before);
      },
    );
    await t.test(
      "작업 화면이 기록을 바꿔치기하며 로그인 화면으로 옮겨도 로그인 뒤 작업 주소로 돌아간다",
      async () => {
        const work = "https://www.example.test/history";
        const loginUrl = "https://id.example.test/login";
        html.set(
          "/history",
          `<script>location.replace("${loginUrl}")</script>`,
        );
        html.set("/login", form);
        const opened = await context.newPage();
        const cdp = await context.newCDPSession(opened);
        const id = (await cdp.send("Target.getTargetInfo")).targetInfo.targetId;
        const service = new LoginService({
          ...windows,
          snapshot: async () => ({ tabs: [{ id, url: opened.url() }] }),
          isLogin: () => false,
          session: async () => ({
            page: opened,
            session: cdp,
            drop: async () => {},
          }),
        });
        const resume = (originalUrl: string) =>
          service.run(
            "login.resume",
            key,
            sealedRequest("login.resume", {
              ...base,
              tabId: id,
              purpose: "work",
              url: loginUrl,
              originalUrl,
            }),
            AbortSignal.timeout(7000),
          );
        try {
          await cdp.send("Page.navigate", { url: work });
          await opened.waitForURL(loginUrl);
          await opened.waitForLoadState();
          const { entries } = await cdp.send("Page.getNavigationHistory");
          assert.ok(
            entries.every((e) => e.url !== work && e.userTypedURL !== work),
            "작업 주소가 기록에 남아 있으면 이 조건을 재현하지 못한다",
          );
          html.set("/history", "<p>예매 내역</p>");
          for (const outside of [
            "https://shop.example.net/history",
            "http://www.example.test/history",
            "https://127.0.0.1/history",
          ])
            await assert.rejects(resume(outside), ScreenFailure, outside);
          assert.equal(opened.url(), loginUrl);
          await resume(work);
          assert.equal(opened.url(), work);
          assert.equal(await opened.locator("p").innerText(), "예매 내역");

          // 첫 문서에서 읽을 자리를 만든 뒤 화면을 옮겨, 첫 읽기가 언제나 사라진 문서를 가리키게 한다
          let moved = false;
          const send = cdp.send.bind(cdp);
          const moveWhileReading = (url: string) => {
            moved = false;
            cdp.send = async (method, params) => {
              if (method === "Runtime.callFunctionOn" && !moved) {
                moved = true;
                await Promise.all([
                  opened.waitForURL(url),
                  opened.evaluate((to) => {
                    setTimeout(() => location.replace(to));
                  }, url),
                ]);
              }
              return send(method, params);
            };
          };
          const next = "https://www.example.test/history/next";
          html.set("/history/next", "<p>옮겨 간 내역</p>");
          await opened.goto(loginUrl);
          moveWhileReading(next);
          await resume(work);
          assert.equal(opened.url(), next, "도착하자마자 또 옮겨 가는 화면");
          assert.equal(moved, true);

          await opened.goto(loginUrl);
          moveWhileReading("https://shop.example.net/");
          await assert.rejects(resume(work), { message: "blocked_site" });
          assert.equal(moved, true);
        } finally {
          await opened.close();
          html.delete("/history");
          html.delete("/history/next");
          html.delete("/login");
        }
      },
    );
    await t.test(
      "작업 화면과 로그인 화면의 호스트가 달라도 같은 등록 도메인이면 복귀를 성공으로 답한다",
      async () => {
        const work = "https://www.example.test/profile";
        const url = "https://id.example.test/login";
        html.set("/login", form);
        await page.goto(work);
        await page.goto(url);
        dedicated = false;
        try {
          const result = await call("resume", {
            ...base,
            tabId,
            purpose: "work",
            url,
            originalUrl: work,
          });
          assert.equal(result.documents?.[0].url, work, result.code);
          assert.equal(page.url(), work);
        } finally {
          dedicated = true;
          html.delete("/login");
        }
      },
    );
    await t.test(
      "같은 사이트 문서가 상한보다 많아도 읽은 문서와 요소를 돌려준다",
      async () => {
        html.set("/form", form);
        const result = await load('<iframe src="/form"></iframe>'.repeat(33));
        assert.equal(result.documents.length, 32);
        assert.equal(result.frames.length, result.documents.length);
        assert.ok(
          result.frames[1].screen.elements.some(
            (element) => element.type === "password",
          ),
        );
      },
    );
    await t.test(
      "비서의 읽기가 끼워진 화면에 붙인 번호는 그 화면의 요소만 가리키고, 그 화면이 새로 열린 뒤에는 아무것도 가리키지 않는다",
      async () => {
        html.set("/form", "<button>안쪽</button>");
        const loaded = await load(
          '<button>바깥</button><iframe src="/form"></iframe>'.repeat(2),
        );
        const refOf = (index: number) => {
          const { id, loader } = loaded.documents[index];
          return `f${frameNumber(id, loader)}e1`;
        };
        const refs = [refOf(1), refOf(2)];
        const pointed = (result: typeof loaded) =>
          result.frames.map((each) => each.screen.refs.map(({ ref }) => ref));
        const again = await read("login", { refs });
        assert.deepEqual(pointed(again), [[], [refs[0]], [refs[1]]]);
        await page.frames()[1].goto(page.frames()[1].url());
        const reopened = await read("login", { refs });
        assert.deepEqual(pointed(reopened), [[], [], [refs[1]]]);
      },
    );
    await t.test(
      "아이디 입력으로 요소 번호가 밀려도 같은 비밀번호 칸과 제출 단추만 쓴다",
      async () => {
        const result = await load(
          form.replace(
            'autocomplete="username"',
            `autocomplete="username" oninput="if (!window.shifted) {
              window.shifted = true;
              this.before(document.createElement('button'));
            }"`,
          ),
        );
        const request = credentials(result);
        assert.equal((await call("fill", request)).submitted, true);
        assert.equal(await page.evaluate(() => window.sent), true);
      },
    );
    await t.test(
      "유지 질문이 확인이나 입력을 요구하면 취소하고 안내만 띄우면 확인으로 닫는다",
      async () => {
        const keptDialogs: boolean[] = [];
        const ignoreDialog = () => keptDialogs.push(login.keeping.has(tabId));
        page.on("dialog", ignoreDialog);
        try {
          for (const type of ["confirm", "prompt", "alert"]) {
            const result = await load(
              `<button onclick="${type}('합성 유지 안내')">유지하기</button>`,
            );
            const frame = result.frames[0];
            const kept = await call("keep", {
              ...base,
              tabId,
              documents: result.documents,
              frameId: frame.frameId,
              target: frame.screen.elements[0],
              dialog: true,
            });
            assert.equal(kept.after, type === "alert");
            assert.equal(login.keeping.has(tabId), false);
          }
          assert.deepEqual(keptDialogs, [true, true, true]);
        } finally {
          page.off("dialog", ignoreDialog);
        }
      },
    );
    await t.test(
      "같은 등록 도메인의 최상위와 안쪽 문서에서 비동기 제출이 값을 읽은 뒤 비밀번호를 지운다",
      async () => {
        for (const inner of [false, true]) {
          const delayed = form.replace(
            "window.sent=true",
            "setTimeout(() => window.sent=!!document.querySelector('[type=password]').value, 50)",
          );
          html.set("/form", delayed);
          const result = await load(
            inner
              ? '<iframe src="https://account.example.test/form"></iframe>'
              : delayed,
          );
          const r = credentials(result);
          if (!inner) r.mode = "basic";
          await other.bringToFront();
          const filled = await call("fill", r);
          assert.equal(filled.submitted, true, filled.code);
          const frame = page.frames().at(-1)!;
          await frame.waitForFunction(() => window.sent);
          assert.equal(
            await frame.locator("[type=password]").inputValue(),
            secret,
          );
          assert.equal(
            (
              await call("clear", {
                ...base,
                tabId,
                documents: r.documents,
                frameId: r.frameId,
              })
            ).cleared,
            true,
          );
          assert.equal(await frame.locator("[type=password]").inputValue(), "");
          assert.equal(await other.evaluate(() => !!window.received), false);
          assert.ok(
            await page.evaluate(() =>
              document.documentElement.hasAttribute("data-fos-login"),
            ),
          );
        }
      },
    );
    await t.test(
      "인증번호와 보안 답, 그림 글자는 앞 단계를 제출한 뒤에만 넣는다",
      async () => {
        for (const [kind, value] of [
          ["code", samples[1]],
          ["answer", samples[5]],
          ["captcha", samples[6]],
        ]) {
          const result = await load(
            '<form onsubmit="event.preventDefault()"><input autocomplete="one-time-code"><button>제출</button></form>',
          );
          const r = plan(result, [kind], { [kind]: value });
          assert.equal((await call("fill", r)).code, "invalid_login_request");
          assert.ok((await call("fill", { ...r, submitted: true })).submitted);
          assert.ok(
            await page
              .locator("input")
              .evaluate((el, v) => el.value === v, value),
          );
          // 다음 문서가 같은 번호를 보여도 사이트가 띄운 코드로 읽지 않게 기억한다
          if (kind === "code") assert.ok(typedCodes.has(value));
          await read();
        }
      },
    );
    await t.test(
      "문서 교체와 HTTP 이동, 새 비밀번호, 중복 비밀번호, 초점 이탈, 두 번째 칸 교체에서 멈추고 비운다",
      async () => {
        for (const action of [
          "reload",
          "http",
          "domain",
          "new",
          "duplicate",
          "focus",
          "replace",
          "cover",
        ]) {
          const r = credentials(await load(form));
          if (action === "reload") await page.reload();
          else if (action === "http")
            await page.goto("http://id.example.test/");
          else if (action === "domain")
            await page.goto("https://id.other.test/");
          else
            await page.evaluate((action) => {
              const [user, pw] = document.querySelectorAll("input");
              if (action === "new") pw.autocomplete = "new-password";
              if (action === "duplicate") pw.after(pw.cloneNode());
              if (action === "focus") pw.onfocus = () => user.focus();
              if (action === "replace")
                user.oninput = () => pw.replaceWith(pw.cloneNode());
              if (action === "cover")
                document.body.insertAdjacentHTML(
                  "beforeend",
                  '<div style="position:fixed;inset:0"></div>',
                );
            }, action);
          const result = await call("fill", r);
          assert.ok(
            ["blocked_site", "page_changed"].includes(result.code),
            action,
          );
          assert.ok(
            await page.evaluate(() =>
              [...document.querySelectorAll("input")].every((el) => !el.value),
            ),
            action,
          );
        }
      },
    );
    const adFrame =
      '<iframe name="ad" src="https://ad.example.test/ad?n=1"></iframe>';
    const nestedForm = async (user = "") => {
      html.set("/form", form.replace("<input", `<input ${user}`));
      html.set("/parent", '<iframe name="form" src="/form"></iframe>');
      const result = await load(
        adFrame + '<iframe name="parent" src="/parent"></iframe>',
      );
      assert.equal(result.documents.length, 4);
      return credentials(result);
    };
    const assertNotFilled = async () => {
      for (const frame of page.frames())
        assert.ok(
          await frame.evaluate(
            () =>
              !window.sent &&
              [...document.querySelectorAll("input")].every((el) => !el.value),
          ),
        );
    };
    await t.test(
      "로그인 칸과 상관없는 광고 iframe 이 새 문서로 바뀌거나 넣는 사이 사라져도 넣고 제출한다",
      async () => {
        const request = await nestedForm(
          "oninput=\"top.document.querySelector('[name=ad]')?.remove()\"",
        );
        await page.frame("ad")!.goto("https://ad.example.test/ad?n=2");
        const filled = await call("fill", request);
        assert.equal(filled.submitted, true, filled.code);
        assert.equal(page.frame("ad"), null);
        assert.equal(
          await page.frame("form")!.evaluate(() => window.sent),
          true,
        );
      },
    );
    await t.test(
      "광고 iframe 이 바뀌는 순간이라 읽지 못하면 전부 다시 읽어 화면을 주고 값을 넣으며, 계속 읽지 못하면 거절한다",
      async () => {
        const send = session.send;
        try {
          for (const misses of [2, Infinity]) {
            const request = await nestedForm();
            const ad = request.documents[1].id;
            let left = misses;
            session.send = (method, params) =>
              method === "Page.createIsolatedWorld" &&
              params.frameId === ad &&
              left-- > 0
                ? Promise.reject(new Error("No frame for given id found"))
                : send.call(session, method, params);
            const again = await read();
            assert.equal(again.documents?.length, misses === 2 ? 4 : undefined);
            left = misses;
            const filled = await call("fill", request);
            session.send = send;
            if (misses === 2) {
              assert.equal(filled.submitted, true, filled.code);
            } else {
              assert.equal(filled.ok, false);
              await assertNotFilled();
            }
          }
        } finally {
          session.send = send;
        }
      },
    );
    await t.test(
      "로그인 칸이 든 iframe 이 같은 주소의 새 문서로 바뀌면 넣지 않는다",
      async () => {
        const request = await nestedForm();
        const frame = page.frame("form")!;
        await frame.goto(frame.url());
        assert.equal((await call("fill", request)).code, "page_changed");
        await assertNotFilled();
      },
    );
    await t.test(
      "로그인 칸이 든 iframe 은 그대로여도 부모나 최상위 문서의 주소가 바뀌면 넣지 않는다",
      async () => {
        for (const name of ["parent", ""]) {
          const request = await nestedForm();
          await (name ? page.frame(name)! : page.mainFrame()).evaluate(() =>
            history.replaceState(null, "", "?changed=1"),
          );
          assert.equal(
            (await call("fill", request)).code,
            "page_changed",
            name,
          );
          await assertNotFilled();
        }
      },
    );
    await t.test(
      "다른 iframe 에 비밀번호 칸이나 새 비밀번호 칸이 생기면 넣기 전이든 넣는 사이든 멈추고 비운다",
      async () => {
        for (const field of [
          "<input type=password>",
          "<input type=password autocomplete=new-password>",
        ]) {
          const before = await nestedForm();
          html.set("/other", field);
          await page.frame("ad")!.goto("https://ad.example.test/other");
          assert.equal((await call("fill", before)).code, "page_changed");
          await assertNotFilled();
          const during = await nestedForm(
            `oninput="top.frames.ad.document.body.innerHTML='${field}'"`.replace(
              /<|>/g,
              (c) => (c === "<" ? "&lt;" : "&gt;"),
            ),
          );
          // 넣는 사이의 변화는 같은 출처의 하위 문서로 만든다
          await page.frame("ad")!.goto("https://id.example.test/blank");
          assert.equal((await call("fill", during)).code, "page_changed");
          assert.equal(
            await page.frame("ad")!.locator("[type=password]").count(),
            1,
          );
          await assertNotFilled();
        }
      },
    );
    await t.test(
      "같은 호스트라도 다른 호스트 부모 아래에 있는 간편인증 칸은 읽지 않는다",
      async () => {
        html.set(
          "/middle",
          '<iframe src="https://id.example.test/form"></iframe>',
        );
        for (const host of ["other.test", "account.example.test"]) {
          const result = await load(
            '<iframe src="https://' + host + '/middle"></iframe>',
            "auth",
          );
          assert.equal(result.frames.length, 1);
          assert.equal(result.frames[0].screen.elements.length, 0);
        }
      },
    );
    const authForm = `<form onsubmit="event.preventDefault();window.sent=true">
      <button type="button" onclick="window.chosen=true">PASS</button>
      <input name="name" oninput="window.received=true">
      <button>인증 요청</button>
    </form>`;
    const authPlan = async (body = authForm, before = "", app = "") => {
      html.set("/auth", body);
      const result = await load(
        before + '<iframe src="/auth"></iframe>',
        "auth",
      );
      const { screen, frameId } = result.frames.at(-1);
      return {
        ...base,
        purpose: "auth",
        tabId,
        documents: result.documents,
        frameId,
        app: app
          ? screen.elements.find((e) => e.label === app)
          : screen.elements[0],
        submit: screen.elements.at(-1),
        fields: screen.elements
          .filter((e) => e.name === "name")
          .map((e) => ({ ...e, kind: "name" })),
        values: { name: samples[2] },
      };
    };
    const untouched = async () => {
      const frame = page.frames().at(-1)!;
      assert.ok(
        await frame.evaluate(
          () =>
            !window.sent &&
            !window.received &&
            Array.from(document.querySelectorAll("input")).every(
              (el) => !el.value,
            ),
        ),
      );
    };
    // 정부24 의 인증 앱 단추처럼 글이 없어 title 과 그림의 alt 로 이름을 만든다
    const iconForm = `<form onsubmit="event.preventDefault();window.sent=true">
      <ul id="apps"><li><a href="javascript:void 0" class="logoBg" title=""><img alt="카카오톡" width="40" height="40"></a></li></ul>
      <input name="name" oninput="window.received=true">
      <button>인증 요청</button>
    </form>`;
    const stops = async (work: () => Promise<unknown>) => {
      const lines: string[] = [];
      const mocked = t.mock.method(console, "error", (line: string) =>
        lines.push(line),
      );
      try {
        await work();
      } finally {
        mocked.mock.restore();
      }
      return lines.filter((line) => line.startsWith("간편인증 멈춤"));
    };
    await t.test(
      "앱을 누르면 title 이 선택됨으로 바뀌는 화면에서도 바로 바뀌든 칸을 채우는 사이에 바뀌든 요청까지 한다",
      async () => {
        for (const when of ["click", "input"]) {
          const request = await authPlan(iconForm);
          assert.equal(request.app.label, "카카오톡");
          const frame = page.frames().at(-1)!;
          await frame.evaluate((when) => {
            const app = document.querySelector("#apps a")!;
            app.addEventListener("click", () => {
              window.chosen = (window.chosen ?? 0) + 1;
            });
            (when === "click"
              ? app
              : document.querySelector("input")!
            ).addEventListener(when, () => app.setAttribute("title", "선택됨"));
          }, when);
          const lines = await stops(async () => {
            const response = await call("auth", request);
            assert.equal(response.submitted, true, when + response.code);
          });
          assert.deepEqual(lines, []);
          assert.deepEqual(
            await frame.evaluate(() => [
              window.chosen,
              window.sent,
              document.querySelector("#apps a")!.getAttribute("title"),
            ]),
            [1, true, "선택됨"],
          );
        }
      },
    );
    await t.test(
      "앱의 이름표가 바뀌고 휴대폰 앞자리를 따로 고르는 화면에서 앱 누르기부터 인증 요청까지 한 번에 한다",
      async () => {
        const base = await authPlan(
          iconForm.replace(
            "<button>",
            `<input name="birth"><select name="prefix" title="휴대폰번호 앞자리 선택"><option>010</option><option>011</option></select>
             <input name="phone" maxlength="8"><button>`,
          ),
        );
        const frame = page.frames().at(-1)!;
        await frame.evaluate(() => {
          const app = document.querySelector("#apps a")!;
          app.addEventListener("click", () =>
            app.setAttribute("title", "선택됨"),
          );
        });
        const { elements } = (await read("auth")).frames.at(-1).screen;
        const field = (name: string, kind: string) => ({
          ...elements.find((e) => e.name === name),
          kind,
        });
        const request = {
          ...base,
          fields: [
            field("name", "name"),
            field("birth", "birth"),
            field("phone", "phone"),
          ],
          values: { name: samples[2], birth: "19000101", phone: "01000001234" },
        };
        // 앞자리 칸을 빠뜨린 요청은 값을 넣지 않고 멈춘다
        assert.equal(
          (await call("auth", structuredClone(request))).code,
          "page_changed",
        );
        await untouched();
        await frame.evaluate(() =>
          document.querySelector("#apps a")!.setAttribute("title", ""),
        );
        const response = await call("auth", {
          ...request,
          fields: [...request.fields, field("prefix", "phone_prefix")],
        });
        assert.equal(response.submitted, true, response.code);
        assert.deepEqual(
          await frame.evaluate(() => [
            window.sent,
            document.querySelector("select")!.value,
            document.querySelector<HTMLInputElement>("[name=phone]")!.value,
            document.querySelector<HTMLInputElement>("[name=birth]")!.value,
          ]),
          [true, "010", "00001234", "19000101"],
        );
      },
    );
    await t.test(
      "간편인증 화면의 동의 칸을 요약에 담고, 비서가 고른 필수 동의만 켠 뒤 요청한다. 동의를 빠뜨려 사이트가 알림 창을 띄우면 그 글을 돌려준다",
      async () => {
        const body = iconForm
          .replace(
            'onsubmit="event.preventDefault();window.sent=true"',
            `onsubmit="event.preventDefault();if([...document.querySelectorAll('.need')].every((el)=>el.checked))window.sent=true;else alert('필수항목 동의 하여야 합니다.')"`,
          )
          .replace(
            "<button>",
            `<label><input type="checkbox" class="need" name="use">[필수] 개인정보 수집 이용</label>
             <input type="checkbox" class="need" id="third" name="third" style="position:absolute;opacity:0;width:0;height:0"><label for="third">[필수] 제3자 제공</label>
             <label><input type="checkbox" name="ads">[선택] 소식 받기</label><button>`,
          );
        const request = await authPlan(body);
        const checks = async () =>
          (await read("auth")).frames
            .at(-1)
            .screen.elements.filter((e) => e.type === "checkbox");
        const terms = await checks();
        assert.deepEqual(
          terms.map((e) => [e.name, e.checked]),
          [
            ["use", false],
            ["third", false],
            ["ads", false],
          ],
        );
        const frame = page.frames().at(-1)!;
        const state = () =>
          frame.evaluate(() => [
            !!window.sent,
            ...[...document.querySelectorAll("[type=checkbox]")].map(
              (el) => (el as HTMLInputElement).checked,
            ),
          ]);
        const refused = await call("auth", structuredClone(request));
        assert.equal(refused.submitted, true, refused.code);
        assert.equal(refused.alert, "필수항목 동의 하여야 합니다.");
        assert.deepEqual(await state(), [false, false, false, false]);

        const again = await authPlan(body);
        const picked = (await checks()).filter((e) => e.name !== "ads");
        const fresh = page.frames().at(-1)!;
        const response = await call("auth", { ...again, agree: picked });
        assert.equal(response.submitted, true, response.code);
        assert.equal(response.alert, undefined);
        assert.deepEqual(
          await fresh.evaluate(() => [
            !!window.sent,
            ...[...document.querySelectorAll("[type=checkbox]")].map(
              (el) => (el as HTMLInputElement).checked,
            ),
          ]),
          [true, true, true, false],
        );
      },
    );
    const termsForm = (script: string) =>
      iconForm.replace(
        "<button>",
        `<label><input type="checkbox" name="all">전체 동의</label>
         <label><input type="checkbox" name="use">[필수] 개인정보 수집 이용</label>
         <label><input type="checkbox" name="third">[필수] 제3자 제공</label>
         <label><input type="checkbox" name="ads">[선택] 소식 받기</label>
         <script>{const box=(name)=>document.querySelector("[name="+name+"]");${script}}</script><button>`,
      );
    // 켜짐을 이름으로 돌려준다. 마지막은 요청을 보냈는지다
    const agreed = () =>
      page
        .frames()
        .at(-1)!
        .evaluate(() => [
          ...[...document.querySelectorAll<HTMLInputElement>("[type=checkbox]")]
            .filter((el) => el.checked)
            .map((el) => el.name),
          !!window.sent,
        ]);
    const pickTerms = async (script: string, names: string[]) => {
      const request = await authPlan(termsForm(script));
      const agree = (await read("auth")).frames
        .at(-1)
        .screen.elements.filter((e) => names.includes(e.name));
      assert.equal(agree.length, names.length);
      return { ...request, agree };
    };
    const allBox = `const each=["use","third","ads"].map(box);
      box("all").onchange=()=>each.forEach((el)=>el.checked=box("all").checked);
      each.forEach((el)=>el.addEventListener("change",()=>box("all").checked=each.every((one)=>one.checked)));`;
    await t.test(
      "필수 동의를 켜면 선택 동의까지 켜는 화면에서, 비서가 고르지 않은 선택 동의를 다시 끄고 요청한다",
      async () => {
        const request = await pickTerms(
          `${allBox}box("use").addEventListener("change",()=>{if(box("use").checked)each.forEach((el)=>el.checked=true);box("all").checked=each.every((one)=>one.checked)});`,
          ["use", "third"],
        );
        const response = await call("auth", request);
        assert.equal(response.submitted, true, response.code);
        assert.deepEqual(await agreed(), ["use", "third", true]);
      },
    );
    await t.test(
      "값을 넣는 사이 늦게 켜진 선택 동의도 요청 단추를 누르기 전에 끈다",
      async () => {
        const request = await pickTerms(
          `document.querySelector("input:not([type=checkbox])").addEventListener("input",()=>box("ads").checked=true);`,
          ["use", "third"],
        );
        const response = await call("auth", request);
        assert.equal(response.submitted, true, response.code);
        assert.deepEqual(await agreed(), ["use", "third", true]);
      },
    );
    await t.test(
      "비서가 켤 동의가 없다고 했거나 앱을 누를 때 켜진 선택 동의도, 앱을 누르기 전과 견주어 다시 끄고 요청한다",
      async () => {
        const app = `document.querySelector("#apps a").addEventListener("click",()=>box("ads").checked=true);`;
        const typed = `document.querySelector("input:not([type=checkbox])").addEventListener("input",()=>box("ads").checked=true);`;
        for (const [script, names] of [
          [app, []],
          [typed, []],
          [app, ["use", "third"]],
        ] as const) {
          const { agree, ...request } = await pickTerms(script, [...names]);
          // 켤 동의가 없다는 답은 agree 없이 온다
          const response = await call(
            "auth",
            agree.length ? { ...request, agree } : request,
          );
          assert.equal(response.submitted, true, response.code);
          assert.deepEqual(await agreed(), [...names, true]);
        }
      },
    );
    await t.test(
      "앱 선택지가 라디오이거나 앱 단추 옆의 라디오가 함께 켜지는 화면에서는 고른 앱을 끄지 않고 요청하며, 처음부터 켜져 있던 칸도 그대로 둔다",
      async () => {
        const list =
          '<ul id="apps"><li><a href="javascript:void 0" class="logoBg" title=""><img alt="카카오톡" width="40" height="40"></a></li></ul>';
        for (const apps of [
          '<ul><li><label><input type="radio" name="app">카카오톡</label></li><li><label><input type="radio" name="app">다른 앱</label></li></ul>',
          `<ul><li><input type="radio" name="app" style="display:none"><button type="button" onclick="this.previousElementSibling.checked=true">카카오톡</button></li>
             <li><input type="radio" name="app" style="display:none"><button type="button" onclick="this.previousElementSibling.checked=true">다른 앱</button></li></ul>`,
        ]) {
          assert.ok(iconForm.includes(list));
          const request = await authPlan(
            iconForm
              .replace(list, apps)
              .replace(
                "<button>인증 요청",
                '<label><input type="checkbox" name="keep" checked>[선택] 처음부터 켜짐</label><button>인증 요청',
              ),
          );
          const response = await call("auth", request);
          assert.equal(response.submitted, true, response.code ?? apps);
          assert.deepEqual(
            await page
              .frames()
              .at(-1)!
              .evaluate(() => [
                ...[
                  ...document.querySelectorAll<HTMLInputElement>(
                    "[type=radio],[type=checkbox]",
                  ),
                ].map((el) => el.checked),
                !!window.sent,
              ]),
            [true, false, true, true],
          );
        }
      },
    );
    await t.test(
      "화면에 다른 앱이 이미 골라져 있어도 요청에 적힌 앱으로 바꿔 누르고 인증을 요청한다",
      async () => {
        const list =
          '<ul id="apps"><li><a href="javascript:void 0" class="logoBg" title=""><img alt="카카오톡" width="40" height="40"></a></li></ul>';
        const pick =
          "this.parentElement.querySelectorAll('button').forEach(b=>b.setAttribute('aria-pressed',String(b===this)))";
        assert.ok(iconForm.includes(list));
        const request = await authPlan(
          iconForm.replace(
            list,
            `<div><button type="button" aria-pressed="false" onclick="${pick}">카카오톡</button><button type="button" aria-pressed="true" onclick="${pick}">다른 앱</button></div>`,
          ),
        );
        assert.equal(request.app.label, "카카오톡");
        const response = await call("auth", request);
        assert.equal(response.submitted, true, response.code);
        assert.deepEqual(
          await page
            .frames()
            .at(-1)!
            .evaluate(() => [
              ...[...document.querySelectorAll("[aria-pressed]")].map((el) =>
                el.getAttribute("aria-pressed"),
              ),
              !!window.sent,
            ]),
          ["true", "false", true],
        );
      },
    );
    await t.test(
      "요청에 적힌 앱이 이미 골라져 있으면 다시 누르지 않는다. 한 번 더 누르면 풀리는 화면에서도 고른 채로 요청한다",
      async () => {
        const list =
          '<ul id="apps"><li><a href="javascript:void 0" class="logoBg" title=""><img alt="카카오톡" width="40" height="40"></a></li></ul>';
        const count = "window.chosen=(window.chosen??0)+1;";
        const box = "const b=this.previousElementSibling;b.checked=!b.checked";
        for (const [apps, state] of [
          [
            `<button type="button" aria-pressed="true" onclick="${count}this.setAttribute('aria-pressed',String(this.getAttribute('aria-pressed')!=='true'))">카카오톡</button>`,
            "[aria-pressed=true]",
          ],
          [
            `<ul><li><input type="radio" name="app" checked style="display:none"><button type="button" onclick="${count}${box}">카카오톡</button></li>
             <li><input type="radio" name="app" style="display:none"><button type="button" onclick="${count}${box}">다른 앱</button></li></ul>`,
            "[type=radio]:checked",
          ],
          [
            `<a href="javascript:void 0" title="선택됨" onclick="${count}this.title=''"><img alt="카카오톡" width="40" height="40"></a>`,
            "[title=선택됨]",
          ],
        ]) {
          assert.ok(iconForm.includes(list));
          const request = await authPlan(iconForm.replace(list, apps));
          const response = await call("auth", request);
          assert.equal(response.submitted, true, response.code ?? apps);
          assert.deepEqual(
            await page
              .frames()
              .at(-1)!
              .evaluate(
                (state) => [
                  document.querySelectorAll(state).length,
                  window.chosen ?? 0,
                  !!window.sent,
                ],
                state,
              ),
            [1, 0, true],
            apps,
          );
        }
      },
    );
    await t.test(
      "켜진 라디오가 적힌 앱의 것인지 확실하지 않으면 앱을 한 번 누르고 요청한다. 빠지면 앱을 고르지 않은 채 요청한다",
      async () => {
        const list =
          '<ul id="apps"><li><a href="javascript:void 0" class="logoBg" title=""><img alt="카카오톡" width="40" height="40"></a></li></ul>';
        const app = (name: string) =>
          `<button type="button" onclick="window.chosen=(window.chosen??0)+1;this.dataset.on='${name}'">${name}</button>`;
        const both = app("카카오톡") + app("다른 앱");
        for (const apps of [
          // 방식을 고르는 라디오 하나 아래에 앱 단추가 둘이다
          `<div><label><input type="radio" name="way" checked>간편인증</label><div>${both}</div></div>`,
          // 라디오가 다른 앱에만 있다
          `<div>${app("카카오톡")}<input type="radio" name="app" checked>${app("다른 앱")}</div>`,
          // 방식의 라디오가 둘이지만 켜진 것과 한 묶음에 앱 단추가 둘이다
          `<div><div><input type="radio" name="way" checked>간편인증 ${both}</div><div><input type="radio" name="way">공동인증서</div></div>`,
        ]) {
          assert.ok(iconForm.includes(list));
          const request = await authPlan(
            iconForm.replace(list, `<section>${apps}</section>`),
            "",
            "카카오톡",
          );
          assert.ok(request.app, apps);
          const response = await call("auth", request);
          assert.equal(response.submitted, true, response.code ?? apps);
          assert.deepEqual(
            await page
              .frames()
              .at(-1)!
              .evaluate(() => [
                window.chosen ?? 0,
                document.querySelector<HTMLElement>("[data-on]")?.dataset.on,
                !!window.sent,
              ]),
            [1, "카카오톡", true],
            apps,
          );
        }
      },
    );
    await t.test(
      "고르지 않은 동의를 끌 수 없거나, 끄면 고른 동의까지 꺼지거나, 전체 동의가 선택 동의를 켜면 본인 정보를 넣지 않고 그 칸의 이름을 돌려준다",
      async () => {
        for (const [script, names, stuck] of [
          [
            `box("use").addEventListener("change",()=>{box("ads").checked=true;box("ads").onclick=(e)=>e.preventDefault()});`,
            ["use", "third"],
            ["[선택] 소식 받기"],
          ],
          [
            `box("use").addEventListener("change",()=>box("ads").checked=box("use").checked);box("ads").addEventListener("change",()=>box("use").checked=box("ads").checked);`,
            ["use", "third"],
            ["[선택] 소식 받기", "[필수] 개인정보 수집 이용"],
          ],
          [allBox, ["all", "use", "third"], ["[선택] 소식 받기", "전체 동의"]],
        ] as const) {
          const request = await pickTerms(script, [...names]);
          let response;
          const lines = await stops(async () => {
            response = await call("auth", request);
          });
          assert.equal(response.submitted, false, response.code);
          assert.deepEqual(response.agree_changed, stuck);
          const typed = await page
            .frames()
            .at(-1)!
            .evaluate(() => [
              !!window.received,
              document.querySelector<HTMLInputElement>(
                "input:not([type=checkbox])",
              )!.value,
            ]);
          assert.deepEqual(typed, [false, ""]);
          assert.equal((await agreed()).at(-1), false);
          assert.deepEqual(lines, [
            "간편인증 멈춤 purpose=auth step=check target=agree kind=agree_changed",
          ]);
        }
      },
    );
    // 본인 정보의 첫 칸에 글을 넣거나 앱을 누르면 사이트가 스스로 라디오를 고르는 화면이다
    const radioForm = (rows: string, on: string, pick: string) =>
      iconForm.replace(
        "<button>",
        `${rows}<script>document.querySelector("${on}").addEventListener("${on.startsWith("#") ? "click" : "input"}",()=>{document.querySelector("${pick}").checked=true})</script><button>`,
      );
    const gender =
      '<fieldset><legend>성별</legend><label><input type="radio" name="sex" value="m">남</label><label><input type="radio" name="sex" value="f">여</label></fieldset>';
    const news =
      '<div>[선택] 혜택 소식 받기 <label><input type="radio" name="news" value="y">예</label><label><input type="radio" name="news" value="n">아니오</label></div>';
    const radioState = () =>
      page
        .frames()
        .at(-1)!
        .evaluate(() => [
          ...[
            ...document.querySelectorAll<HTMLInputElement>(
              "[type=radio]:checked",
            ),
          ].map((el) => el.name + el.value),
          !!window.sent,
        ]);
    const typedName = () =>
      page
        .frames()
        .at(-1)!
        .evaluate(
          () =>
            document.querySelector<HTMLInputElement>("input:not([type=radio])")!
              .value,
        );
    await t.test(
      "값을 넣을 때 사이트가 성별 라디오를 스스로 고르면 번호와 묻는 글을 주고, 비서가 그 번호를 적어 다시 부르면 새 문서에서도 되풀이해 멈추지 않고 요청한다",
      async () => {
        const body = radioForm(gender, "input", "[value=f]");
        const stopped = await call("auth", await authPlan(body));
        assert.equal(stopped.submitted, false, stopped.code);
        assert.deepEqual(stopped.agree_changed, ["여"]);
        assert.equal(stopped.changed_radios.length, 1);
        const [{ id, label }] = stopped.changed_radios;
        assert.match(id, /^r[0-9a-f]{12}$/);
        assert.match(label, /^성별.*→ 여$/);
        assert.equal(await typedName(), "");
        assert.equal((await radioState()).at(-1), false);

        const request = await authPlan(body);
        const response = await call("auth", { ...request, radios: [id] });
        assert.equal(response.submitted, true, response.code);
        assert.deepEqual(response.kept_radios, [id]);
        assert.deepEqual(await radioState(), ["sexf", true]);

        const unused = await authPlan(radioForm(gender, "input", "[value=m]"));
        const other = await call("auth", {
          ...unused,
          radios: [id, "r000000000000"],
        });
        assert.equal(other.submitted, false, "적은 것과 다른 값이 골라짐");
        const still = await authPlan(iconForm);
        const none = await call("auth", { ...still, radios: [id] });
        assert.equal(none.submitted, true, none.code);
        assert.equal(none.kept_radios, undefined, "골라지지 않은 라디오");
      },
    );
    await t.test(
      "사이트가 라디오로 받는 선택 동의를 스스로 고르면, 비서가 그 번호를 적지 않은 동안에는 몇 번을 불러도 요청하지 않는다",
      async () => {
        const both = gender + news;
        for (const on of ["#apps a", "input"]) {
          const other = await call(
            "auth",
            await authPlan(radioForm(both, on, "[value=f]")),
          );
          const accepted = other.changed_radios.map(
            (radio: { id: string }) => radio.id,
          );
          for (const radios of [undefined, accepted]) {
            const request = await authPlan(
              radioForm(both, on, "[name=news][value=y]"),
            );
            const response = await call(
              "auth",
              radios ? { ...request, radios } : request,
            );
            assert.equal(response.submitted, false, response.code);
            assert.equal(response.changed_radios.length, 1);
            assert.match(
              response.changed_radios[0].label,
              /혜택 소식 받기.*→ 예$/,
            );
            assert.notEqual(response.changed_radios[0].id, accepted[0]);
            assert.equal(await typedName(), "");
            assert.deepEqual(await radioState(), ["newsy", false]);
          }
        }
      },
    );
    await t.test(
      "이름과 묻는 글이 같은 라디오가 둘이면 어느 것인지 정하지 못하므로 번호를 주지 않고 멈춘다",
      async () => {
        const twin =
          '<p><label><input type="radio" name="a">예</label></p><p><label><input type="radio" name="a">예</label></p>';
        const response = await call(
          "auth",
          await authPlan(radioForm(twin, "#apps a", "[name=a]")),
        );
        assert.equal(response.submitted, false, response.code);
        assert.deepEqual(response.agree_changed, ["예"]);
        assert.equal(response.changed_radios, undefined);
      },
    );
    await t.test(
      "감싸는 요소가 없는 양식이라 라디오가 무엇을 묻는지 읽지 못하면, 선택 동의일 수 있어 번호를 주지 않고 멈춘다",
      async () => {
        const bare =
          '[선택] 혜택 소식 받기 <label><input type="radio" name="news" value="y">예</label><label><input type="radio" name="news" value="n">아니오</label>';
        for (const on of ["#apps a", "input"]) {
          const response = await call(
            "auth",
            await authPlan(radioForm(bare, on, "[name=news][value=y]")),
          );
          assert.equal(response.submitted, false, response.code);
          assert.deepEqual(response.agree_changed, ["예"]);
          assert.equal(response.changed_radios, undefined);
          assert.equal(await typedName(), "");
          assert.deepEqual(await radioState(), ["newsy", false]);
        }
      },
    );
    const pair = (between: string, yes = "동의함", no = "동의안함") =>
      `<label><input type="radio" name="news" value="y">${yes}</label>${between}<label><input type="radio" name="news" value="n">${no}</label>`;
    // 선택 동의를 사이트가 켰는데 라디오 가까이에는 무엇을 묻는지가 없는 모양이다
    const changed = async (rows: string) => {
      const response = await call(
        "auth",
        await authPlan(radioForm(rows, "#apps a", "[name=news][value=y]")),
      );
      assert.equal(response.submitted, false, response.code);
      assert.deepEqual(await radioState(), ["newsy", false]);
      return response.changed_radios;
    };
    await t.test(
      "표의 옆 칸에 묻는 글이 있고 라디오 사이에 구분 기호만 있으면, 기호를 묻는 글로 보지 않고 옆 칸의 글을 준다",
      async () => {
        for (const rows of [
          pair(" / "),
          pair(" | "),
          pair(" ", "동의", "미동의"),
          pair(" ", "미동의", "동의"),
        ]) {
          const radios = await changed(
            `<table><tr><th>[필수] 이용 약관</th><td>아래를 보세요</td></tr><tr><th>[선택] 마케팅 수신 동의</th><td>${rows}</td></tr></table>`,
          );
          assert.equal(radios?.length, 1, rows);
          assert.match(radios[0].label, /^\[선택\] 마케팅 수신 동의 /);
          assert.doesNotMatch(radios[0].label, /이용 약관/);
        }
      },
    );
    await t.test(
      "라디오 둘레에 구분 기호만 있고 더 올라가면 다른 라디오나 입력 칸까지 품거나, 글이 길어 잘리면 묻는 글을 읽지 못한 것으로 보고 번호를 주지 않는다",
      async () => {
        const row = (cells: string) => `<tr>${cells}</tr>`;
        const own = row(`<td>${pair(" / ")}</td>`);
        for (const rows of [
          `<table>${row('<th>성별</th><td><label><input type="radio" name="sex">남</label><label><input type="radio" name="sex">여</label></td>')}${own}</table>`,
          `<table>${row('<th>아이디 저장</th><td><input type="checkbox" name="save"></td>')}${own}</table>`,
          `<div>${"약관의 긴 설명입니다. ".repeat(12)}[선택] 소식 받기 ${pair(" / ")}</div>`,
          `<p>[선택] 혜택 소식 받기</p><p>${pair(" / ", "예", "아니오")}</p>`,
          `<p>[선택] 혜택 소식 받기</p><p>${pair(" ", "예", "아니오")} *</p>`,
          `<p>[선택] 혜택 소식 받기</p><p>${pair(" ", "예", "아니오").replaceAll("<input", '<input aria-label="선택지"')}</p>`,
          `<p>[선택] 혜택 소식 받기</p><p>${pair(" ", "예", "아니오")
            .replaceAll(/<\/?label>/g, "")
            .replaceAll("<input", '<input aria-label="선택지"')}</p>`,
        ])
          assert.equal(await changed(rows), undefined, rows.slice(0, 60));
      },
    );
    await t.test(
      "aria-label 이 '성별 남', '성별 여' 처럼 묻는 말까지 담아도 보이는 이름표만 빼고 읽어, 흔한 성별 라디오에 번호와 묻는 글을 준다",
      async () => {
        const named = gender
          .replace('value="m"', 'value="m" aria-label="성별 남"')
          .replace('value="f"', 'value="f" aria-label="성별 여"');
        const custom =
          '<div role="radiogroup">성별 <span role="radio" aria-checked="false" aria-label="성별 남">남</span> <span role="radio" aria-checked="false" aria-label="성별 여" id="woman">여</span></div>';
        for (const body of [
          radioForm(named, "#apps a", "[value=f]"),
          radioForm(custom, "#apps a", "#woman").replace(
            'document.querySelector("#woman").checked=true',
            'document.querySelector("#woman").setAttribute("aria-checked","true")',
          ),
        ]) {
          const response = await call("auth", await authPlan(body));
          assert.equal(response.submitted, false, response.code);
          assert.deepEqual(
            response.changed_radios?.map((radio: { label: string }) =>
              radio.label.replace("남여", "남 여"),
            ),
            ["성별 남 여 → 성별 여"],
          );
        }
      },
    );
    await t.test(
      "라디오 옆에 '선택해 주세요' 만 있으면 서버가 낱말로 가리지 않고 그 글을 그대로 주어, 무엇을 묻는지 없다는 것을 비서가 볼 수 있게 한다",
      async () => {
        const radios = await changed(
          `<p>[선택] 혜택 소식 받기</p><p>${pair(" ", "예", "아니오")} 선택해 주세요</p>`,
        );
        assert.deepEqual(
          radios.map((radio: { label: string }) => radio.label),
          ["예 아니오 선택해 주세요 → 예"],
        );
      },
    );
    await t.test(
      "앱을 눌러 이름표가 바뀐 뒤 목록이 같은 이름의 새 노드로 다시 그려지면 처음 서명으로 앱을 다시 찾는다",
      async () => {
        const request = await authPlan(iconForm);
        const frame = page.frames().at(-1)!;
        await frame.evaluate(() => {
          const list = document.querySelector("#apps")!;
          const before = list.innerHTML;
          const input = document.querySelector("input")!;
          list.querySelector("a")!.addEventListener("click", (event) => {
            (event.currentTarget as Element).setAttribute("title", "선택됨");
            input.hidden = true;
            setTimeout(() => {
              list.innerHTML = before;
              input.hidden = false;
            }, 200);
          });
        });
        assert.equal((await call("auth", request)).submitted, true);
        assert.equal(await frame.evaluate(() => window.sent), true);
      },
    );
    await t.test(
      "누른 앱이 사라지고 다른 앱만 남으면 본인 정보를 넣지 않고, 멈춘 단계를 값과 이름표, 주소 없이 기록한다",
      async () => {
        const request = await authPlan(iconForm);
        const frame = page.frames().at(-1)!;
        await frame.evaluate(() => {
          const app = document.querySelector("#apps a")!;
          app.addEventListener("click", () => {
            app.outerHTML = '<a href="javascript:void 0" title="다른 앱">.</a>';
          });
        });
        const lines = await stops(async () => {
          assert.equal((await call("auth", request)).code, "page_changed");
        });
        await untouched();
        assert.deepEqual(lines, [
          "간편인증 멈춤 purpose=auth step=find target=app kind=page_changed",
        ]);
      },
    );
    await t.test(
      "칸이 사라지거나 요청 단추가 사라지면 각각 칸 종류와 요청 단추에서 멈췄다고 기록한다",
      async () => {
        for (const [selector, target] of [
          ["input", "name"],
          ["button", "submit"],
        ]) {
          const request = await authPlan(iconForm);
          const frame = page.frames().at(-1)!;
          await frame.evaluate((selector) => {
            document
              .querySelector("#apps a")!
              .addEventListener("click", () =>
                document.querySelector(selector)!.remove(),
              );
          }, selector);
          const lines = await stops(async () => {
            assert.equal((await call("auth", request)).code, "page_changed");
          });
          assert.deepEqual(lines, [
            `간편인증 멈춤 purpose=auth step=find target=${target} kind=page_changed`,
          ]);
        }
      },
    );
    await t.test(
      "간편인증 요청 단추를 누르는 도중 창이 닫히면 갔는지 모른다고 답하고, 앱을 누르다 닫히면 그렇게 답하지 않는다",
      async () => {
        // 앱이 첫째, 요청 단추가 둘째 누르기다
        for (const lost of [1, 2]) {
          const request = await authPlan();
          let released = 0;
          connection = new Proxy(session, {
            get: (target, name) =>
              name === "send"
                ? async (method, params) => {
                    const result = await target.send(method, params);
                    if (params?.type === "mouseReleased" && ++released === lost)
                      throw new Error("Target closed");
                    return result;
                  }
                : typeof target[name] === "function"
                  ? target[name].bind(target)
                  : target[name],
          });
          try {
            const { code } = await call("auth", request);
            if (lost === 1) {
              assert.notEqual(code, "timeout");
              await untouched();
            } else {
              assert.equal(code, "timeout");
              assert.equal(
                await page
                  .frames()
                  .at(-1)!
                  .evaluate(() => window.sent),
                true,
              );
            }
          } finally {
            connection = session;
          }
        }
      },
    );
    await t.test(
      "간편인증을 준비한 뒤 HTTP로 이동하면 앱 선택과 입력을 모두 거절한다",
      async () => {
        const request = await authPlan();
        html.set("/", authForm);
        await page.goto("http://id.example.test/");
        assert.equal((await call("auth", request)).code, "blocked_site");
        assert.ok(await page.evaluate(() => !window.chosen));
        await untouched();
      },
    );
    await t.test(
      "간편인증 프레임이 같은 주소의 새 문서로 바뀌면 앞 문서의 계획으로 넣지 않는다",
      async () => {
        const request = await authPlan();
        const frame = page.frames().at(-1)!;
        await frame.goto(frame.url());
        assert.equal((await call("auth", request)).code, "page_changed");
        assert.ok(await frame.evaluate(() => !window.chosen));
        await untouched();
      },
    );
    await t.test(
      "간편인증은 광고 iframe 하나만 바뀌어도 앞 문서의 계획으로 넣지 않는다",
      async () => {
        const request = await authPlan(
          authForm,
          '<iframe name="ad" src="/ad"></iframe>',
        );
        assert.equal(request.documents.length, 3);
        await page.frame("ad")!.goto("https://id.example.test/ad?n=2");
        assert.equal((await call("auth", request)).code, "page_changed");
        await untouched();
      },
    );
    await t.test(
      "간편인증 요청의 부모 문서가 다른 호스트이거나 포트가 다르면 넣지 않는다",
      async () => {
        const request = await authPlan();
        const [top, child] = request.documents;
        for (const url of [
          "https://other.example.test/",
          "https://id.example.test:8443/",
        ]) {
          const parent = { ...child, id: "middle", url };
          const documents = [top, parent, { ...child, parent: parent.id }];
          assert.equal(
            (await call("auth", { ...request, documents })).code,
            "blocked_site",
          );
          await untouched();
        }
      },
    );
    await t.test(
      "간편인증은 최상위와 포트가 다른 프레임 아래를 읽지 않고 같은 비표준 포트는 허용한다",
      async () => {
        html.set("/auth", authForm);
        html.set(
          "/middle",
          '<iframe src="https://id.example.test/auth"></iframe>',
        );
        const result = await load(
          '<iframe src="https://id.example.test:8443/middle"></iframe>',
          "auth",
        );
        assert.equal(result.frames.length, 1);
        html.set("/", '<iframe src="/auth"></iframe>');
        await page.goto("https://id.example.test:8443/");
        const same = await read("auth");
        assert.equal(same.frames.length, 2);
        assert.equal(same.frames[1].screen.elements[0].label, "PASS");
      },
    );
    await t.test(
      "PASS를 고른 뒤 계획에 없던 통신사 선택 칸이 생기면 이름도 넣지 않는다",
      async () => {
        const request = await authPlan();
        const frame = page.frames().at(-1)!;
        await frame.evaluate(() => {
          document
            .querySelector("button")
            .addEventListener("click", () =>
              document
                .querySelector("form")
                .insertAdjacentHTML(
                  "beforeend",
                  '<select name="carrier"><option>통신사</option></select>',
                ),
            );
        });
        assert.equal((await call("auth", request)).code, "page_changed");
        assert.equal(await frame.locator("select").count(), 1);
        await untouched();
      },
    );
    await t.test(
      "간편인증 범위에 이름 칸이 둘이면 두 칸을 지정해도 하나만 지정해도 넣지 않는다",
      async () => {
        const request = await authPlan(
          authForm.replace("<input", '<input name="name" id="second"><input'),
        );
        assert.equal(request.fields.length, 2);
        assert.equal(
          (await call("auth", request)).code,
          "invalid_login_request",
        );
        assert.equal(
          (
            await call("auth", {
              ...request,
              fields: request.fields.slice(0, 1),
            })
          ).code,
          "page_changed",
        );
        await untouched();
      },
    );
    await t.test(
      "같은 호스트 프레임의 아이콘 옆 앱 이름과 다시 그린 칸을 찾아 휴대폰 앞자리, 통신사와 승인한 동의만 넣고 요청한다",
      async () => {
        html.set(
          "/auth",
          '<form onsubmit="event.preventDefault();window.sent=true">' +
            Array.from(
              { length: 13 },
              (_, i) =>
                '<div><button type="button" onclick="document.querySelector(' +
                "'fieldset'" +
                ").outerHTML=document.querySelector(" +
                "'fieldset'" +
                ').outerHTML">◯</button><p>앱' +
                i +
                "</p></div>",
            )
              .join("")
              .replaceAll(
                "◯",
                "<span style='display:block;width:50px;height:15px'></span>",
              ) +
            '<fieldset><input name="name"><input name="birth"><select name="prefix"><option>010</option></select><input name="phone"><select name="carrier"><option>통신사</option></select><label><input type=checkbox>개인정보 동의</label><button>인증 요청</button></fieldset></form>',
        );
        await load(
          '<iframe width="650" height="400" src="/auth"></iframe>',
          "auth",
        );
        const refs = Array.from({ length: 13 }, (_, i) => "e" + (i + 1));
        assert.ok(refs.length <= MAX_AUTH_APPS);
        const result = await read("auth", {
          refs,
          authRefs: refs,
          appRefs: refs,
        });
        const { screen, frameId } = result.frames.at(-1);
        const apps = screen.apps;
        assert.deepEqual(
          apps.map((e) => e.label),
          refs.map((_, i) => "앱" + i),
        );
        assert.equal(apps.length, refs.length);
        const fields = screen.elements
          .filter((e) => e.name)
          .map((e) => ({
            ...e,
            kind: e.name === "prefix" ? "phone_prefix" : e.name,
          }));
        const request = {
          ...base,
          purpose: "auth",
          tabId,
          documents: result.documents,
          frameId,
          app: apps.at(-1),
          fields,
          submit: screen.elements.at(-1),
          consent: screen.elements.find((e) => e.type === "checkbox"),
          values: {
            name: samples[2],
            birth: samples[3],
            phone: samples[4],
            carrier: "통신사",
          },
        };
        assert.equal(
          (await call("auth", request)).code,
          "invalid_login_request",
        );
        const response = await call("auth", { ...request, approved: true });
        assert.equal(response.submitted, true, response.code);
        // 다시 뜬 Control Plane 이 이 창을 찾아 닫는다. 사이트가 표시 하나를 지워도 찾는다
        const left = { marked: [], auth: [tabId] };
        assert.deepEqual(await call("marked", {}), left);
        await page.evaluate(() => performance.clearMarks());
        assert.deepEqual(await call("marked", {}), left);
        const frame = page.frames().at(-1)!;
        assert.ok(
          await frame.evaluate(
            (v) =>
              window.sent &&
              document.querySelector("[name=name]").value === v[2] &&
              document.querySelector("[name=birth]").value === v[3] &&
              document.querySelector("[name=prefix]").value +
                document.querySelector("[name=phone]").value ===
                v[4] &&
              document.querySelector("[type=checkbox]").checked,
            samples,
          ),
        );
        assert.ok(
          (
            await call("clear", {
              ...base,
              purpose: "auth",
              tabId,
              documents: result.documents,
              frameId: result.documents[0].id,
            })
          ).cleared,
        );
        assert.ok(
          await frame.evaluate(() =>
            [
              ...document.querySelectorAll("input:not([type=checkbox]),select"),
            ].every((e) => !e.value),
          ),
        );
      },
    );
    const genderButtons = (redraw: string) =>
      `<div id="choices"><button type="button" id="first">가온</button><button type="button" id="second" onclick="window.choice='second';${redraw}">누리</button></div>`;
    const redrawGenderButtons =
      "document.getElementById('choices').innerHTML='<button type=button id=first>가온</button><button type=button id=second disabled>누리 선택됨</button>'";
    for (const [shape, controls] of [
      [
        "목록",
        '<select id="gender"><option value="">고르기</option><option value="first">가온</option><option value="second">누리</option></select>',
      ],
      [
        "단추",
        `<button type="button" id="first" onclick="this.textContent+=' 선택됨';window.choice='first'">가온</button><button type="button" id="second" onclick="this.textContent+=' 선택됨';window.choice='second'">누리</button>`,
      ],
      [
        "이름이 그대로인 단추",
        genderButtons("this.setAttribute('aria-pressed','true')"),
      ],
      ["단추 즉시 다시 그리기", genderButtons(redrawGenderButtons)],
      [
        "단추 늦게 다시 그리기",
        genderButtons(`setTimeout(() => {${redrawGenderButtons}}, 200)`),
      ],
      [
        "단추 비활성화",
        genderButtons(
          "this.textContent+=' 선택됨';this.disabled=true;this.style.pointerEvents='none'",
        ),
      ],
      [
        "라디오",
        `<label><input id="first" type="radio" name="gender" onchange="window.choice='first'">가온</label><label><input id="second" type="radio" name="gender" onchange="window.choice='second'">누리</label>`,
      ],
    ]) {
      await t.test(
        `성별 ${shape}에서 연결한 선택지를 고르고 비서가 읽는 화면에는 고른 상태를 가린다`,
        async () => {
          const result = await load(
            `<form onsubmit="event.preventDefault();window.sent=window.choice||document.getElementById('gender').value"><button type="button" id="app">앱</button>${controls}<button id="submit">인증 요청</button></form>`,
            "auth",
          );
          const { screen, frameId } = result.frames[0];
          const element = (id: string) =>
            screen.elements.find((row) => row.id === id);
          const select = element("gender");
          const gender = select
            ? { ...select, kind: "gender" }
            : {
                ...element("first"),
                kind: "gender",
                alternate: element("second"),
              };
          const response = await call("auth", {
            ...base,
            purpose: "auth",
            tabId,
            documents: result.documents,
            frameId,
            app: element("app"),
            submit: element("submit"),
            fields: [gender],
            values: { gender: select ? "누리" : "FEMALE" },
          });
          assert.equal(response.submitted, true, response.code);
          assert.equal(await page.evaluate(() => window.sent), "second");
          if (shape.startsWith("단추 ") && shape !== "단추") {
            await page.locator("#second:disabled").waitFor();
            assert.equal(
              await page.locator("#second").textContent(),
              "누리 선택됨",
            );
          }
          assert.doesNotMatch(
            JSON.stringify(response),
            /FEMALE|누리|가온|kept_radios/,
          );
          const reading = await page.evaluate(
            pageExpression({ op: "read", fieldValues: true }),
          );
          assert.doesNotMatch(reading.text, /선택됨/);
          assert.doesNotMatch(JSON.stringify(log), /FEMALE|누리|가온/);
          const { elements } = reading;
          const choices = elements.filter(
            (row) =>
              row.kind === "select" ||
              row.radio ||
              ["가린 선택지", "가온", "누리"].includes(row.label),
          );
          assert.equal(choices.length, select ? 1 : 2);
          for (const choice of choices) {
            assert.equal(choice.value_withheld, true);
            assert.equal(choice.selected, undefined);
            assert.equal(choice.checked, undefined);
            assert.equal(choice.disabled, undefined);
            assert.equal(choice.pressable, undefined);
            assert.equal(choice.blocked_by, undefined);
          }
          if (["이름이 그대로인 단추", "라디오"].includes(shape)) {
            assert.deepEqual(
              choices.map((choice) => choice.label),
              ["가온", "누리"],
            );
          }
          if (select) assert.deepEqual(choices[0].options, ["가온", "누리"]);
          if (shape === "단추") {
            const digest = (await read("auth")).frames[0].screen;
            const buttons = digest.elements.filter((row) =>
              ["first", "second"].includes(row.id),
            );
            assert.equal(buttons.length, 2);
            for (const button of buttons) {
              assert.equal(button.withheld, true);
              assert.equal(button.value, undefined);
              assert.equal(button.checked, undefined);
              assert.equal(button.disabled, false);
            }
            assert.doesNotMatch(JSON.stringify(buttons), /가온|누리|선택됨/);
            assert.equal(
              digest.elements.find((row) => row.id === "app").withheld,
              undefined,
            );
          }
          if (shape === "단추 비활성화") {
            const [first, second] = choices.map(
              ({ ref: _ref, ...state }) => state,
            );
            assert.deepEqual(first, second);
          }
        },
      );
    }
    // 성별 단추 둘과 다른 칸이 있는 인증 창에서 값을 넣고, 비서가 읽는 화면을 돌려준다
    const pickGender = async (
      [first, second]: string[],
      value: string,
      marking: string,
      { attributes = "", others = "", gap = " " } = {},
    ) => {
      const result = await load(
        `<script>window.presses=0;const mark=(el)=>{window.presses++;${marking}}</script>
        <form onsubmit="event.preventDefault();window.sent=true"><button type="button" id="app">앱</button>
        <button type="button" id="first" onclick="mark(this)">${first}</button>${gap}<button type="button" id="second" onclick="mark(this)" ${attributes}>${second}</button>
        <button id="submit">인증 요청</button></form>${others}`,
        "auth",
      );
      const { screen, frameId } = result.frames[0];
      const element = (id: string) =>
        screen.elements.find((row) => row.id === id);
      const response = await call("auth", {
        ...base,
        purpose: "auth",
        tabId,
        documents: result.documents,
        frameId,
        app: element("app"),
        submit: element("submit"),
        fields: [
          {
            ...element("first"),
            kind: "gender",
            alternate: element("second"),
          },
        ],
        values: { gender: value },
      });
      assert.equal(response.submitted, true, response.code);
      const reading = await page.evaluate(
        pageExpression({ op: "read", fieldValues: true }),
      );
      return {
        seen: {
          title: reading.title,
          text: reading.text,
          elements: reading.elements,
        },
        presses: await page.evaluate(() => window.presses),
      };
    };
    for (const [shape, marking] of [
      ["기호를 앞에 붙이는", "el.textContent='✓ '+el.textContent"],
      ["낱말을 앞에 붙이는", "el.textContent='선택됨 '+el.textContent"],
      ["낱말을 뒤에 붙이는", "el.textContent+=' 선택됨'"],
      ["줄을 바꿔 뒤에 붙이는", "el.innerHTML+='<div>선택됨</div>'"],
      ["띄어쓰기 없이 뒤에 붙이는", "el.textContent+='선택됨'"],
      ["띄어쓰기 없이 앞에 붙이는", "el.textContent='선택'+el.textContent"],
      [
        "이름표만 바꾸는",
        "el.setAttribute('aria-label',el.textContent+' 선택됨')",
      ],
      ["설명만 붙이는", "el.title='선택됨'"],
      [
        "이름은 두고 누르지 못하게 하는",
        "el.setAttribute('aria-pressed','true');el.disabled=true",
      ],
      ["펼침 값만 바꾸는", "el.setAttribute('aria-expanded','true')"],
    ])
      for (const names of [
        ["가온", "누리"],
        ["남", "여"],
      ])
        await t.test(
          `고른 단추에 선택 표시로 ${shape} 사이트에서 "${names.join(", ")}" 가운데 어느 쪽을 골라도 비서가 읽는 화면이 똑같다`,
          async () => {
            // 두 단추 사이에 공백이 없으면 본문에서 두 이름이 붙어 나온다. 한 글자 이름에서 가리기 가장 어렵다
            const gap = names[0].length === 1 ? "" : " ";
            const male = await pickGender(names, "MALE", marking, { gap });
            const female = await pickGender(names, "FEMALE", marking, { gap });
            assert.deepEqual([male.presses, female.presses], [1, 1]);
            assert.deepEqual(male.seen, female.seen);
            assert.doesNotMatch(JSON.stringify(male.seen), /선택됨|✓/);
          },
        );
    await t.test(
      "성별 선택지가 한 글자여도 그 글자로 시작하는 지역 목록과 다른 단추는 그대로 읽는다",
      async () => {
        const { seen } = await pickGender(
          ["남", "여"],
          "FEMALE",
          "el.textContent='✓ '+el.textContent",
          {
            others:
              '<select aria-label="지역"><option>남구</option><option>여주</option></select><button type="button">여권 발급</button>',
          },
        );
        const labels = seen.elements.map((row) => row.label);
        assert.ok(labels.includes("여권 발급"));
        assert.deepEqual(
          seen.elements.find((row) => row.kind === "select").options,
          ["남구", "여주"],
        );
        assert.match(seen.text, /여권 발급/);
        assert.equal(
          labels.filter((label) => label === "가린 선택지").length,
          2,
        );
      },
    );
    await t.test(
      "이미 골라진 성별 단추는 다시 눌러 풀지 않고, 골라지지 않은 단추는 한 번 누른다",
      async () => {
        const toggle =
          "el.setAttribute('aria-pressed',String(el.getAttribute('aria-pressed')!=='true'))";
        const chosen = { attributes: 'aria-pressed="true"' };
        const pressed = () =>
          page.locator("#second").getAttribute("aria-pressed");
        const kept = await pickGender(["남", "여"], "FEMALE", toggle, chosen);
        assert.equal(kept.presses, 0);
        assert.equal(await pressed(), "true");
        const picked = await pickGender(["남", "여"], "FEMALE", toggle);
        assert.equal(picked.presses, 1);
        assert.equal(await pressed(), "true");
      },
    );
    await t.test(
      "작은 그림만 자르고, 유지 선택은 모델이 고른 체크 칸만 켜며 이름표의 낱말로 막지 않는다",
      async () => {
        const result = await load(
          '<canvas width="160" height="52"></canvas><label><input type=checkbox>로그인 유지(이벤트 기간 30일)</label><label><input type=checkbox>약관 동의</label>',
        );
        const { frameId, screen } = result.frames[0];
        const args = { ...base, tabId, documents: result.documents, frameId };
        const target = screen.elements.find((e) => e.tag === "canvas");
        const photo = await call("picture", { ...args, target });
        assert.ok(
          photo.picture?.startsWith("data:image/png;base64,"),
          photo.code,
        );
        const keep = screen.elements.find((e) => e.type === "checkbox");
        assert.equal(
          (await call("keep", { ...args, target: keep })).after,
          true,
        );
        assert.deepEqual(
          await page
            .locator("input")
            .evaluateAll((list) => list.map((el) => el.checked)),
          [true, false],
        );
        await page.locator("canvas").evaluate((el) => {
          el.width = innerWidth;
          el.height = innerHeight;
        });
        assert.equal(
          (await call("picture", { ...args, target })).code,
          "page_changed",
        );
      },
    );
    const paymentForm = `<form onsubmit="event.preventDefault();window.sent=(window.sent??0)+1">
      <input name="phone" type="tel" value="010"><input name="birth" inputmode="numeric" oninput="document.querySelector('#hint').hidden=false">
      <button type="button" id="hint" hidden>도움말</button><button id="pay">결제 요청</button>
    </form>`;
    const paymentPlan = async (body = paymentForm) => {
      html.set("/", body);
      await page.goto("https://id.example.test/");
      const refs = await page
        .evaluate(pageExpression())
        .then((result) => result.elements.map((e) => e.ref));
      const result = await read("work", { refs, authRefs: refs });
      const { screen, frameId } = result.frames[0];
      const by = (id) => screen.elements.find((e) => e.name === id);
      return {
        ...base,
        purpose: "payment",
        tabId,
        documents: result.documents,
        frameId,
        submit: screen.elements.find((e) => e.label === "결제 요청"),
        fields: [
          { ...by("phone"), kind: "phone" },
          { ...by("birth"), kind: "birth" },
        ],
        values: { phone, birth: samples[3] },
      };
    };
    const inputs = () =>
      page
        .locator("input")
        .evaluateAll((list: HTMLInputElement[]) => list.map((el) => el.value));
    await t.test(
      "결제 창의 화면을 한 번이라도 읽지 못하면 다시 읽지 않고 값을 넣거나 누르지 않는다",
      async () => {
        dedicated = false;
        const send = session.send;
        try {
          const request = await paymentPlan();
          const before = await inputs();
          let reads = 0;
          session.send = (method, params) =>
            method === "Page.createIsolatedWorld" && ++reads === 1
              ? Promise.reject(new Error("No frame for given id found"))
              : send.call(session, method, params);
          const response = await call("auth", request);
          assert.equal(reads, 1);
          assert.equal(response.ok, false);
          assert.deepEqual(await inputs(), before);
          assert.ok(await page.evaluate(() => !window.sent));
        } finally {
          session.send = send;
          dedicated = true;
        }
      },
    );
    await t.test(
      "승인한 결제 창의 휴대폰 번호와 생년월일을 넣고 요청 단추를 한 번 누르며 로그인 창 표시는 남기지 않는다",
      async () => {
        dedicated = false;
        try {
          const response = await call("auth", await paymentPlan());
          assert.equal(response.submitted, true, response.code);
          assert.deepEqual(await inputs(), [phone, samples[3]]);
          assert.deepEqual(
            await page.evaluate(() => [
              window.sent,
              document.documentElement.hasAttribute("data-fos-login"),
            ]),
            [1, false],
          );
          assert.deepEqual(
            await call("marked", {}),
            { marked: [], auth: [] },
            "결제 창은 닫을 창으로 주지 않는다",
          );
        } finally {
          dedicated = true;
        }
      },
    );
    const look = (photo: boolean) =>
      readScreen(
        page,
        session,
        page.url(),
        { ownedSites: [] },
        photo ? { engine: "foslogin" } : null,
        AbortSignal.timeout(5000),
      );
    const hidden = async (when: string) => {
      const seen = JSON.stringify(await look(false));
      for (const value of [phone, samples[3]])
        assert.ok(!seen.includes(value), when);
      await assert.rejects(look(true), { code: "secret_visible" }, when);
      return seen;
    };
    await t.test(
      "본인 정보를 넣은 결제 창은 칸을 바꾸거나 문서를 다시 써도 값을 읽거나 찍지 못하고, 결과 글은 읽으며 다른 문서로 가면 풀린다",
      async () => {
        dedicated = false;
        try {
          const request = await paymentPlan();
          assert.ok((await look(true)).imageBase64);
          assert.equal((await call("auth", request)).submitted, true);
          assert.deepEqual(await inputs(), [phone, samples[3]]);
          await hidden("넣은 직후");
          const redrawn = `<input value="${phone}"><input value="${samples[3]}"><textarea>${samples[3]}</textarea><p>승인을 기다립니다</p>`;
          await page.evaluate((body) => {
            document.body.innerHTML = body;
          }, redrawn);
          assert.match(await hidden("칸을 바꾼 뒤"), /승인을 기다립니다/);
          await page.evaluate((body) => {
            document.open();
            document.write(body);
            document.close();
          }, redrawn);
          assert.match(await hidden("문서를 다시 쓴 뒤"), /승인을 기다립니다/);
          html.set("/done", "<p>결제 완료</p>");
          await page.goto("https://id.example.test/done");
          assert.match(JSON.stringify(await look(false)), /결제 완료/);
          assert.ok((await look(true)).imageBase64);
        } finally {
          dedicated = true;
        }
      },
    );
    await t.test(
      "본인 정보를 넣은 결제 창은 사이트가 성능 기록을 지워도 가려지고, 다른 문서로 갔다가 뒤로 와도 넣은 값이 칸에 되살아나지 않는다",
      async () => {
        dedicated = false;
        try {
          assert.equal(
            (await call("auth", await paymentPlan())).submitted,
            true,
          );
          await page.evaluate(() => performance.clearMarks());
          await hidden("성능 기록을 지운 뒤");
          html.set("/done", "<p>결제 실패</p>");
          await page.goto("https://id.example.test/done");
          await page.goBack();
          const restored = await inputs();
          assert.equal(restored.length, 2);
          const seen = JSON.stringify([restored, await look(false)]);
          for (const value of [phone, samples[3]])
            assert.ok(!seen.includes(value));
        } finally {
          dedicated = true;
        }
      },
    );
    await t.test(
      "요청 단추를 누르는 순간 결제 창이 스스로 닫히면 누르기 전의 거절이 아니라 결과를 모른다고 답한다",
      async () => {
        const { snapshot, session: sessionOf } = windows;
        dedicated = false;
        try {
          for (const event of ["mousedown", "mouseup", "click"]) {
            html.set(
              "/pay",
              paymentForm +
                `<script>document.querySelector("#pay").addEventListener("${event}",()=>{opener.requests=(opener.requests??0)+1;window.close()})</script>`,
            );
            await page.goto("https://id.example.test/");
            const opening = context.waitForEvent("page");
            await page.evaluate(() => void window.open("/pay", "pay"));
            const popup = await opening;
            await popup.waitForLoadState();
            const popupSession = await context.newCDPSession(popup);
            const id = (await popupSession.send("Target.getTargetInfo"))
              .targetInfo.targetId;
            windows.snapshot = async () => ({
              tabs: [{ id, url: popup.url() }],
            });
            windows.session = async () => ({
              page: popup,
              session: popupSession,
              drop() {},
            });
            const refs = await popup
              .evaluate(pageExpression())
              .then((result) => result.elements.map((e) => e.ref));
            const result = await read("work", {
              tabId: id,
              refs,
              authRefs: refs,
            });
            const { screen, frameId } = result.frames[0];
            const by = (name) => screen.elements.find((e) => e.name === name);
            const response = await call("auth", {
              ...base,
              purpose: "payment",
              tabId: id,
              documents: result.documents,
              frameId,
              submit: screen.elements.find((e) => e.label === "결제 요청"),
              fields: [
                { ...by("phone"), kind: "phone" },
                { ...by("birth"), kind: "birth" },
              ],
              values: { phone, birth: samples[3] },
            });
            assert.equal(await page.evaluate(() => window.requests), 1, event);
            assert.ok(
              response.submitted === true || response.code === "timeout",
              `${event}: ${JSON.stringify(response)}`,
            );
          }
        } finally {
          Object.assign(windows, { snapshot, session: sessionOf });
          dedicated = true;
        }
      },
    );
    await t.test(
      "결제에 필요한 약관으로 적은 체크 칸만 켠 뒤 값을 넣고, 이미 켜진 칸은 그대로 두고 적지 않은 선택 동의는 켜지 않는다",
      async () => {
        dedicated = false;
        try {
          const request = await paymentPlan(
            paymentForm.replace(
              '<button id="pay">',
              '<input type="checkbox" name="need"><input type="checkbox" name="done" checked><input type="checkbox" name="ads"><button id="pay">',
            ),
          );
          const { screen } = (await read("work", {})).frames[0];
          const term = (name) =>
            screen.elements.find((e) => e.name === name) ?? {};
          const terms = () =>
            page
              .locator("[type=checkbox]")
              .evaluateAll((list: HTMLInputElement[]) =>
                list.map((el) => el.checked),
              );
          for (const agree of [
            [],
            [request.submit],
            [request.fields[0]],
            [term("need"), term("need")],
          ])
            assert.equal(
              (await call("auth", { ...request, agree })).code,
              "invalid_login_request",
            );
          assert.deepEqual(await terms(), [false, true, false]);
          const response = await call("auth", {
            ...request,
            agree: [term("need"), term("done")],
          });
          assert.equal(response.submitted, true, response.code);
          assert.deepEqual(await terms(), [true, true, false]);
          assert.deepEqual((await inputs()).slice(0, 2), [phone, samples[3]]);
          assert.equal(await page.evaluate(() => window.sent), 1);
        } finally {
          dedicated = true;
        }
      },
    );
    await t.test(
      "결제 창에 비밀번호나 인증번호처럼 적지 않은 칸이 있으면 아무 값도 넣지 않는다",
      async () => {
        dedicated = false;
        try {
          for (const extra of [
            '<input type="password">',
            '<input autocomplete="one-time-code">',
          ]) {
            const request = await paymentPlan(
              paymentForm.replace("</form>", extra + "</form>"),
            );
            assert.equal((await call("auth", request)).code, "page_changed");
            assert.ok(await page.evaluate(() => !window.sent));
            assert.ok(!(await inputs()).includes(phone));
          }
        } finally {
          dedicated = true;
        }
      },
    );
    await t.test(
      "결제 창 요청은 비밀번호 칸, 다른 종류의 값, 약관 동의, 전용 로그인 창, 바뀐 문서를 거절한다",
      async () => {
        dedicated = false;
        try {
          const request = await paymentPlan();
          for (const wrong of [
            { app: request.submit },
            { consent: request.submit, approved: true },
            { fields: [], values: {} },
            {
              fields: [{ ...request.fields[0], kind: "name" }],
              values: { name: samples[2] },
            },
          ])
            assert.equal(
              (await call("auth", { ...request, ...wrong })).code,
              "invalid_login_request",
            );
          assert.equal(
            (await call("fill", request)).code,
            "invalid_login_request",
          );
          dedicated = true;
          assert.equal((await call("auth", request)).code, "page_changed");
          dedicated = false;
          await page.reload();
          assert.equal((await call("auth", request)).code, "page_changed");
          const secretField = await paymentPlan(
            paymentForm.replace('type="tel"', 'type="password"'),
          );
          assert.equal((await call("auth", secretField)).code, "page_changed");
          assert.ok(await page.evaluate(() => !window.sent));
          assert.ok(!(await inputs()).includes(samples[3]));
        } finally {
          dedicated = true;
        }
      },
    );
    await t.test(
      "다른 탭과 일반 도구가 지정한 로그인 탭에는 입력하지 않는다",
      async () => {
        const request = credentials(await load(form));
        assert.equal(
          (await call("fill", { ...request, tabId: "unknown" })).code,
          "page_changed",
        );
        assert.equal(
          (await call("fill", request, "tool")).code,
          "invalid_login_request",
        );
        assert.equal(
          (await call("read", { ...base, purpose: "work", tabId }, "system"))
            .code,
          "page_changed",
        );
        assert.equal(await page.locator("[type=password]").inputValue(), "");
      },
    );
    await t.test(
      "읽기와 로그인 요약이 숨은 요소와 편집기 안 조각을 빼고 같은 번호를 가리킨다",
      async () => {
        await load(
          "<button hidden>숨김</button><input disabled><details><summary>열기</summary><button>접힘</button></details><button>대상</button>",
        );
        const pageRead = await page.evaluate(pageExpression());
        const digest = await page.evaluate(
          loginScreenExpression({ refs: ["e3"] }),
        );
        assert.equal(
          digest.elements.find((e) => e.n === digest.refs[0].n).label,
          "대상",
        );
        assert.ok(pageRead.elements.some((e) => e.ref === "e3"));
      },
    );
    await t.test(
      "주소 없는 링크가 끼어 있는 로그인 화면에서 읽기와 로그인 요약이 번호마다 같은 단추를 가리킨다",
      async () => {
        await load(
          `<a>주소 없는 링크</a><a name="top">책갈피</a><a name="go" style="cursor:pointer">누르는 링크</a>
           <a><i style="display:block;height:9px"></i></a><a aria-label="  ">빈 이름표</a><a aria-label="닫기"><i style="display:block;height:9px"></i></a>
           <a>감싼 글<button>안쪽 단추</button></a><a role="button">역할 단추</a><a title="도움말"><i style="display:block;height:9px"></i></a><a hidden>숨김</a>
           <button>앱 하나</button><a href="/two">앱 둘</a><a>사이 링크</a><button>요청</button>`,
        );
        const { elements } = await page.evaluate(pageExpression());
        assert.deepEqual(
          elements.map((e) => e.label),
          [
            "주소 없는 링크",
            "누르는 링크",
            "닫기",
            "안쪽 단추",
            "역할 단추",
            "도움말",
            "앱 하나",
            "앱 둘",
            "사이 링크",
            "요청",
          ],
        );
        const digest = await page.evaluate(
          loginScreenExpression({
            refs: elements.map((e) => e.ref),
          }),
        );
        assert.equal(digest.refs.length, elements.length);
        const labels = Object.fromEntries(
          digest.refs.map(({ ref, n }) => [
            ref,
            digest.elements.find((e) => e.n === n)?.label ?? null,
          ]),
        );
        // 로그인 요약은 주소 없는 링크를 요소로 담지 않는다. 그 번호는 다른 단추로 이어지지 않고 비어 있어야 한다
        const omitted = new Set([
          "주소 없는 링크",
          "누르는 링크",
          "닫기",
          "도움말",
          "사이 링크",
        ]);
        for (const { ref, label } of elements)
          assert.equal(labels[ref], omitted.has(label) ? null : label, label);
      },
    );
  },
);

test(
  "실제 Chromium 에서 로그인의 다시 열기와 이어 가기는 응답 없는 앞 이동과 스스로 연 이동을 끊고, 화면이 스스로 한 제출은 끊지 않는다",
  { skip: !executablePath, timeout: 60_000 },
  async (t) => {
    const probe = createServer().listen(0, "127.0.0.1");
    await once(probe, "listening");
    const { port } = probe.address();
    probe.close();
    await once(probe, "close");
    const browser = await chromium.launch({
      executablePath,
      args: [
        "--no-sandbox",
        "--disable-dev-shm-usage",
        "--no-proxy-server",
        `--remote-debugging-port=${port}`,
      ],
    });
    t.after(() => browser.close());
    const page = await browser.newPage();
    const at = (path: string) => "https://id.example.test" + path;
    const form =
      '<form method="post" action="/saved"></form><script>document.forms[0].submit()</script>';
    const dead = new Set<string>();
    const requests: string[] = [];
    let respond = () => {};
    await page.route("**/*", async (route) => {
      const { pathname } = new URL(route.request().url());
      requests.push(`${route.request().method()} ${pathname}`);
      if (dead.has(pathname))
        await new Promise<void>((resolve) => (respond = resolve));
      await route
        .fulfill({
          contentType: "text/html; charset=utf-8",
          body: pathname === "/submits" ? form : `<p>${pathname}</p>`,
        })
        .catch(() => {});
    });
    const probing = await page.context().newCDPSession(page);
    const tabId = (await probing.send("Target.getTargetInfo")).targetInfo
      .targetId;
    /** 탭이 렌더러의 명령에 답하는가. */
    const answers = async () => {
      const cdp = await ScreenCdp.connect(
        `ws://127.0.0.1:${port}/devtools/page/${tabId}`,
        t.signal,
      );
      const result = await Promise.race([
        cdp.send("Page.getFrameTree").then(() => true),
        new Promise((resolve) => setTimeout(resolve, 1500, false)),
      ]);
      cdp.close();
      return result;
    };
    let watching = 0;
    const openings = new Openings(
      async (id) => {
        const cdp = await ScreenCdp.connect(
          `ws://127.0.0.1:${port}/devtools/page/${id}`,
          t.signal,
        );
        const close = cdp.close.bind(cdp);
        watching++;
        cdp.close = () => {
          watching--;
          close();
        };
        return cdp;
      },
      {
        current: () => undefined,
        watch: () => () => {},
        sending: () => false,
        stopped: () => {},
      },
    );
    let dedicated = true;
    const service = new LoginService({
      openings,
      exclusive: (_, work) => work(),
      isLogin: () => dedicated,
      snapshot: async () => ({ tabs: [{ id: tabId, url: page.url() }] }),
      session: async () => {
        const session = await page.context().newCDPSession(page);
        return { page, session, drop: () => session.detach().catch(() => {}) };
      },
    });
    const run = (
      op: "login.reopen" | "login.resume",
      url: string,
      ms: number | AbortSignal = 7000,
    ) =>
      service.run(
        op,
        key,
        sealedRequest(op, {
          ...base,
          tabId,
          purpose: op === "login.resume" ? "work" : "login",
          url: op === "login.resume" ? page.url() : url,
          ...(op === "login.resume" ? { originalUrl: url } : {}),
        }),
        typeof ms === "number" ? AbortSignal.timeout(ms) : ms,
      );
    dead.add("/dead");
    for (const op of ["login.reopen", "login.resume"] as const) {
      dedicated = op === "login.reopen";
      await page.goto(at("/start"));
      // 사람이 연 주소가 응답하지 않는다
      const params = { url: at("/dead") };
      await openings.open(
        tabId,
        "Page.navigate",
        params,
        undefined,
        () => true,
      );
      assert.equal(await answers(), false, "고치기 전의 막힌 탭이어야 한다");
      await run(op, at("/work"));
      assert.equal(page.url(), at("/work"), op);
      // 로그인이 스스로 연 주소가 응답하지 않는다
      await assert.rejects(
        run(op, at("/dead"), 1000),
        { message: "timeout" },
        op,
      );
      assert.equal(await answers(), true, op);
      assert.equal(page.url(), at("/work"), op);
      // 이어 가기의 주소는 비서가 넘긴 원문일 수 있다. 요청에 적히는 모양과 달라도 스스로 연 이동으로 알아보고 끊는다
      if (op === "login.resume") {
        dead.add("/");
        for (const raw of [
          "https://id.example.test",
          "https://ID.Example.Test/dead",
          at("/dead?q=한글"),
        ]) {
          await assert.rejects(run(op, raw, 1000), { message: "timeout" }, raw);
          assert.equal(await answers(), true, raw);
          assert.equal(page.url(), at("/work"), raw);
        }
        dead.delete("/");
      }
      // 연 화면이 스스로 양식을 보냈고 그 응답을 기다린다
      dead.add("/saved");
      requests.length = 0;
      await run(op, at("/submits"), 1500).catch(() => {});
      assert.ok(requests.includes("POST /saved"), op);
      assert.equal(await answers(), false, op);
      respond();
      await page.waitForURL(at("/saved"));
      dead.delete("/saved");
      // 이동을 지켜볼 준비를 마친 때 마감이 와도 지켜보는 연결이 남지 않는다
      await page.goto(at("/start"));
      const ended = new AbortController();
      const watch = openings.watch;
      openings.watch = async (...args) => {
        const opening = await watch.apply(openings, args);
        ended.abort();
        return opening;
      };
      await assert.rejects(run(op, at("/work"), ended.signal), {
        message: "timeout",
      });
      openings.watch = watch;
      assert.equal(watching, 0, op);
      assert.equal(page.url(), at("/start"), op);
    }
    // 앞 화면이 제출의 결과인 조각 주소다. 응답이 없으면 앞 문서를 둔 채 끝나고, 살아나면 제출을 다시 보내지 않고 새 문서를 연다
    for (const op of ["login.reopen", "login.resume"] as const) {
      dedicated = op === "login.reopen";
      await page.goto(at("/submits"));
      await page.waitForURL(at("/saved"));
      const origin = () => page.evaluate(() => performance.timeOrigin);
      const before = await origin();
      requests.length = 0;
      dead.add("/saved");
      for (let i = 0; i < 2; i++) {
        await assert.rejects(
          run(op, at("/saved#/login"), 1000),
          { message: "timeout" },
          op,
        );
        assert.equal(await answers(), true, op);
        assert.equal(await origin(), before, `${op} 앞 문서가 그대로다`);
      }
      dead.delete("/saved");
      await run(op, at("/saved#/login"));
      assert.equal(page.url(), at("/saved#/login"), op);
      assert.notEqual(await origin(), before, op);
      assert.ok(requests.length > 0, op);
      assert.ok(
        requests.every((request) => request === "GET /saved"),
        op,
      );
    }
  },
);

// 넣은 값을 기억하면 뒤의 읽기가 가려지므로 이 파일의 맨 끝에 둔다
test(
  "서버가 넣었던 비밀번호를 사람이 원격 화면에서 그대로 내면 저장할 값은 원문으로 넘기고, 그 밖의 답에는 남기지 않는다",
  { skip: !executablePath, timeout: 20_000 },
  async (t) => {
    const { page, submit, sent, stop } = await watchSubmits(
      t,
      () =>
        `<title>${secret}</title><p>${secret}</p><form onsubmit="return false"><input name="username" value="${secret}-id"><input type="password" name="pw"><button>확인</button></form>`,
    );
    filledValues.note(secret);
    // submit 은 낸 값과 받은 값이 같을 때까지 기다린다
    const event = await submit(secret, "확인");
    assert.ok(event.values.username === secret + "-id", "아이디가 바뀌었다");
    stop();
    const others = sent.map((each) => ({ ...(each as object), values: null }));
    const seen = filledValues.mask(
      filledValues.whole(await page.evaluate(pageExpression({ op: "read" }))),
    );
    for (const answer of [others, seen])
      assert.ok(!JSON.stringify(answer).includes("synthetic"), "값이 남았다");
  },
);

test("간편인증과 결제의 본인 정보는 비서의 누르기가 남긴 감시를 끝낸 뒤에 넣는다", async () => {
  const url = "https://id.example.test/";
  const signature = "a".repeat(64);
  const identity = "b".repeat(36);
  for (const purpose of ["auth", "payment"]) {
    const calls: string[] = [];
    const login = new LoginService({
      exclusive: (_, run) => run(),
      snapshot: async () => ({ tabs: [{ id: "A", url }] }),
      isLogin: () => false,
      kept: (id) => ({ release: () => calls.push("release " + id) }),
      session: async (id) => void calls.push("session " + id),
    });
    const parts = sealedRequest("login.auth", {
      ...base,
      purpose,
      tabId: "A",
      frameId: "A",
      documents: [{ id: "A", parent: null, loader: "L", url, timeOrigin: 1 }],
      fields: [{ n: 0, signature, identity, kind: "phone" }],
      values: { phone },
      submit: { n: 1, signature, identity },
    });
    const { signal } = new AbortController();
    await assert.rejects(login.run("login.auth", key, parts, signal), {
      code: "page_changed",
    });
    assert.deepEqual(calls, ["release A", "session A"], purpose);
  }
});
