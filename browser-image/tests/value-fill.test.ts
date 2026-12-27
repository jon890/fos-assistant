// 비서가 고른 칸에 저장한 값을 넣는 요청(service/value-fill.ts)을 실제 Chromium 과 합성 https 화면으로 확인한다.

import assert from "node:assert/strict";
import { randomBytes } from "node:crypto";
import { EventEmitter } from "node:events";
import test, { type TestContext } from "node:test";
import { chromium, type Browser, type Page } from "playwright-core";
import {
  FilledValues,
  filledValues,
  sameSite,
} from "../service/filled-values.ts";
import { openLogin, sealLogin } from "../service/login-codec.ts";
import { LoginService } from "../service/login-service.ts";
import { loginWatch } from "../service/login-watch.ts";
import { StreamCodec } from "../service/stream-codec.ts";
import { pageExpression } from "../service/page-read.ts";
import type { Operation } from "../service/protocol.ts";
import { typedCodes } from "../service/typed-codes.ts";
import { otherAccount, validateFill } from "../service/value-fill.ts";
import fixture from "./fixtures/service/fill.json" with { type: "json" };
import { desk, RULES } from "./dialog-desk.ts";
import { everywhere, left, SHAPES } from "./filled-screens.ts";
import { idleOpenings } from "./idle-openings.ts";
import { until } from "./live-browser.ts";

const key = randomBytes(32);
const password = "synthetic-pw-8xY";
const account = "tester@example.test";
const at = (path: string) => "https://id.example.test" + path;
const executablePath = process.env.TEST_CHROMIUM;
const form = `<form method="post" action="/done"><label>아이디<input name="id" autocomplete="username"></label>
<label>비밀번호<input name="pw" type="password"></label>
<label><input type="checkbox" name="stay">로그인 유지에 동의</label><button>로그인</button></form>`;
const firstStep = `<form method="post" action="/next"><label>아이디<input name="id"></label><button>다음</button></form>`;
const secondStep = (shown: string) => `<div>${shown}</div>
<form method="post" action="/done"><label>비밀번호<input name="pw" type="password"></label><button>다음</button></form>`;

/** 한 화면에서 모두 넣고 제출할 때 고르는 요소다. */
const whole = { username: "아이디", password: "비밀번호", submit: "로그인" };

/** 합성 사이트를 연 탭 하나와 그 탭에 넣기를 부르는 손이다. */
async function site(t: TestContext, browser: Browser) {
  const context = await browser.newContext();
  t.after(() => context.close());
  const page: Page = await context.newPage();
  const html = new Map<string, string>();
  /** 제출을 받은 주소가 보일 화면이다. 없으면 html 이다. */
  const posting = new Map<string, string>();
  /** 화면을 조작했다고 서비스에 알린 대화의 번호다. */
  const actors: unknown[] = [];
  /** 누르는 명령의 답을 잃는다. 눌렀는지 알 수 없다. */
  const lost = { press: false, history: 0 };
  const requests: { line: string; body: string }[] = [];
  await context.route("**/*", (route) => {
    const request = route.request();
    const { pathname } = new URL(request.url());
    requests.push({
      line: `${request.method()} ${pathname}`,
      body: request.postData() ?? "",
    });
    return route.fulfill({
      contentType: "text/html; charset=utf-8",
      body:
        (request.method() === "POST" && posting.get(pathname)) ||
        (html.get(pathname) ?? `<p>${pathname}</p>`),
    });
  });
  const connect = context.newCDPSession.bind(context);
  context.newCDPSession = async (target) => {
    const session = await connect(target);
    const send = session.send.bind(session) as (
      ...args: unknown[]
    ) => Promise<unknown>;
    session.send = ((method: string, params: { type?: string }) => {
      if (lost.press && params?.type === "mousePressed")
        return Promise.reject(new Error("synthetic"));
      if (
        method === "Page.getNavigationHistory" &&
        lost.history > 0 &&
        lost.history--
      )
        return Promise.reject(
          new Error(
            `Protocol error (${method}): Not attached to an active page`,
          ),
        );
      return send(method, params);
    }) as typeof session.send;
    return session;
  };
  const probe = await context.newCDPSession(page);
  const tabId = (await probe.send("Target.getTargetInfo")).targetInfo.targetId;
  let dedicated = false;
  const service = new LoginService({
    openings: { ...idleOpenings, clear: async () => false },
    exclusive: (_, work) => work(),
    isLogin: () => dedicated,
    snapshot: async () => ({
      tabs: [{ id: tabId, url: page.url() }],
      currentTabId: tabId,
    }),
    session: async () => {
      const session = await context.newCDPSession(page);
      return { page, session, drop: () => session.detach().catch(() => {}) };
    },
  });
  const read = () => page.evaluate(pageExpression({ op: "read" }));
  const call = async (op: Operation, request: Record<string, unknown>) => {
    const parts = {
      method: "POST",
      path: "/v1/" + op,
      caller: "login",
      time: "1",
      nonce: "test",
      deadline: "1",
      body: "",
    };
    parts.body = JSON.stringify(sealLogin(key, parts, "request", request));
    const answer = await service.run(
      op,
      key,
      parts,
      AbortSignal.timeout(20_000),
      (conversation) => actors.push(conversation),
    );
    return openLogin(
      key,
      parts,
      "response",
      Buffer.from(JSON.stringify(answer)),
    );
  };
  const fill = async (
    names: Record<string, string>,
    extra: Record<string, unknown> = {},
    screen?: Awaited<ReturnType<typeof read>>,
  ) => {
    const now = screen ?? (await read());
    const row = (name: string) => {
      const found =
        now.elements.find((each) => each.label === name) ??
        now.elements.find((each) => each.label.includes(name));
      assert.ok(found, name);
      return { ref: found.ref, kind: found.kind, label: found.label };
    };
    const { submit, keep, ...fields } = names;
    const secrets = { username: account, password };
    const request = {
      tabId,
      work: "7",
      site: "example.test",
      document: now.document,
      account,
      fields: Object.entries(fields).map(([secret, name]) => ({
        ...row(name),
        secret,
      })),
      ...(submit ? { submit: row(submit) } : {}),
      ...(keep ? { keep: row(keep) } : {}),
      values: Object.fromEntries(
        Object.keys(fields).map((kind) => [kind, secrets[kind]]),
      ),
      ...extra,
    };
    const result = await call("secret.fill", request);
    for (const value of [password, account])
      assert.ok(!JSON.stringify(result).includes(value), "값이 답에 담겼다");
    return result;
  };
  const posted = () =>
    requests.filter(({ line }) => line === "POST /done").map((r) => r.body);
  return {
    page,
    html,
    posting,
    lost,
    /** 사람의 입력이나 비서의 글 넣기가 들어온 것을 알린다. */
    acted: () => service.acted(),
    actors,
    requests,
    read,
    fill,
    /** 로그인 화면 읽기의 답이다. */
    screen: () =>
      call("login.read", {
        tabId,
        purpose: "work",
        site: "example.test",
        host: "id.example.test",
      }),
    /** 로그인 카드에 보일 사이트 이름과 제목이다. */
    display: () =>
      call("login.site-display", {
        tabId,
        purpose: "login",
        site: "example.test",
        host: "id.example.test",
      }),
    posted,
    dedicate: () => (dedicated = true),
  };
}

test("넣기 요청은 비서의 로그인 요청만 받고 종류와 값, 요소 번호가 맞지 않으면 화면에 닿기 전에 거절한다", () => {
  const target = { ref: "e1", kind: "input", label: "비밀번호" };
  const request = {
    tabId: "A",
    work: "7",
    site: "example.test",
    document: "1",
    account,
    fields: [{ ...target, secret: "password" as const }],
    values: { password },
  };
  validateFill("login", request);
  for (const patch of [
    { site: "localhost" },
    { work: "" },
    { account: " " },
    { fields: [] },
    { fields: [{ ...target, secret: "code" }] },
    { fields: [request.fields[0], request.fields[0]] },
    { submit: target },
    { values: {} },
    { values: { password: "한".repeat(171) } },
  ])
    assert.throws(
      () => validateFill("login", { ...request, ...patch } as never),
      /invalid_login_request/,
    );
  assert.throws(() => validateFill("tool", request), /invalid_login_request/);
});

test("넣은 비밀번호는 한 시간 동안 가리고 요소 번호와 문서 번호는 그대로 둔다", () => {
  let now = 0;
  const filled = new FilledValues(() => now);
  const page = {
    document: "12345",
    text: "비밀번호 12345 가 틀렸어요",
    elements: [{ ref: "e1", label: "12345" }],
  };
  assert.equal(filled.mask(page), page);
  filled.note("12345");
  filled.note("abc");
  assert.deepEqual(filled.mask(page), {
    document: "12345",
    text: "비밀번호 [가린 값] 가 틀렸어요",
    elements: [{ ref: "e1", label: "[가린 값]" }],
  });
  assert.equal(filled.shown("12345"), true);
  assert.equal(filled.shown("abc"), false);
  now = 61 * 60_000;
  assert.equal(filled.shown("12345"), false);
});

test("한 비밀번호가 다른 비밀번호의 앞부분이어도 긴 비밀번호의 나머지가 남지 않는다", () => {
  const filled = new FilledValues();
  filled.note("hello");
  filled.note("hello1234!");
  assert.deepEqual(filled.mask({ text: "hello1234! 와 hello" }), {
    text: "[가린 값] 와 [가린 값]",
  });
});

test("양식이 주소에 담으며 바꾼 비밀번호도 가린다", () => {
  const value = "p@s s!~한";
  const filled = new FilledValues();
  filled.note(value);
  const form = new URLSearchParams([["v", value]]).toString();
  for (const shown of [
    form.slice(2),
    form.slice(2).toLowerCase(),
    encodeURIComponent(value),
    encodeURI(value),
  ])
    assert.deepEqual(
      filled.mask({ text: `주소 /login?pw=${shown}&n=1` }),
      { text: "주소 /login?pw=[가린 값]&n=1" },
      shown,
    );
});

test("주소는 웹 주소의 꼴과 사이트 이름을 지켜 가리고, 되돌아온 주소와 이름은 원래 글로 바꾼다", () => {
  const filled = new FilledValues();
  filled.note("example1");
  const url = "https://www.example1.com/a?pw=example1#example1";
  const label = "example1 " + "가".repeat(90);
  const masked = filled.mask({ url, elements: [{ ref: "e1", label }] });
  assert.equal(
    masked.url,
    "https://www.example1.com/a?pw=hidden-value#hidden-value",
  );
  const back = {
    documentUrl: masked.url,
    // Control Plane 은 이름을 80자에서 자른다
    target: { label: masked.elements[0].label.slice(0, 80) },
    text: masked.url,
  };
  assert.deepEqual(filled.restore(back), {
    documentUrl: url,
    target: { label: label.slice(0, 80) },
    text: masked.url,
  });
  assert.equal(
    filled.mask({ url: "https://a:example1@www.test/" }).url,
    "https://a:hidden-value@www.test/",
  );
});

test("자른 글의 끝에 비밀번호가 걸려도 앞부분을 남기지 않고, 되돌아온 이름은 자른 글로 바꾼다", () => {
  const filled = new FilledValues();
  assert.equal(filled.tail, 0);
  filled.note(password);
  const long = "가".repeat(72) + password + " 단추";
  const short = long.slice(0, 80);
  const row = { label: short };
  const page = { cuts: [[long, short]] as [string, string][], row };
  const masked = filled.mask(filled.whole(page));
  assert.deepEqual(masked, {
    row: { label: "가".repeat(72) + "[가린 값]" },
  });
  assert.equal(filled.restore({ label: masked.row.label }).label, short);
  assert.equal(filled.shorten(long, 74), "가".repeat(72) + "[가");
  // 끝이 비밀번호의 앞부분과 같아도 뒤가 다르면 비밀번호가 아니다
  const other = "나".repeat(74) + "synthetic 안내";
  const kept = { label: other.slice(0, 80) };
  filled.whole({ cuts: [[other, kept.label]] });
  assert.deepEqual(filled.mask(kept), kept);
});

test(
  "사이트가 띄운 창의 글이 잘리는 자리에 넣은 비밀번호가 걸려도 비서, 원격 화면, 로그인 판단으로 조각이 가지 않는다",
  { skip: !executablePath, timeout: 60_000 },
  async (t) => {
    const { live, go, read, act, fresh } = await desk(t);
    await fresh();
    await live.remember(password);
    for (const kind of ["alert", "confirm"])
      for (const before of [0, 492, 495]) {
        live.pages.set(
          "/p",
          `<p>글</p><button onclick="${kind}('${"가".repeat(before)}${password} 는 틀렸습니다')">확인</button>`,
        );
        await go("p");
        const { answer } = await act(
          (await read()).answer,
          ["확인"],
          {},
          "write",
          6000,
        );
        const told = JSON.stringify(answer);
        const where = `${kind} ${before}: ${told.slice(-200)}`;
        assert.ok(told.includes("[가린"), where);
        assert.ok(!told.includes("synth"), where);
        if (kind === "confirm") await fresh();
      }

    const long = "가".repeat(492) + password;
    live.pages.set(
      "/late",
      `<script>setTimeout(() => alert("${long}"), 300)</script>`,
    );
    const screen = await live.screen();
    await go("late");
    await screen.asks("가".repeat(492) + "[가린 값]");
    await screen.close();

    // 로그인 카드가 지켜보는 창이다. 이 글은 로그인 화면을 판단하는 모델의 입력이 된다
    filledValues.note(password);
    const tabId = await fresh();
    const nonce = randomBytes(12).toString("base64url");
    const sender = new StreamCodec(key, nonce, "request", "login.watch");
    const receiver = new StreamCodec(key, nonce, "response", "login.watch");
    const events: Record<string, unknown>[] = [];
    const socket = Object.assign(new EventEmitter(), {
      bufferedAmount: 0,
      terminate: () => socket.emit("close"),
      send: (bytes: Buffer, sent: () => void) => {
        events.push(receiver.open(bytes) as Record<string, unknown>);
        sent();
      },
    });
    const windows = {
      openings: idleOpenings,
      exclusive: (_: unknown, work: () => unknown) => work(),
      isLogin: () => true,
      snapshot: async () => ({ tabs: [{ id: tabId, url: "about:blank" }] }),
    };
    const stream = { windows, port: live.cdpPort };
    const login = new LoginService(windows);
    loginWatch(
      socket,
      { key, login, stream, log: { write: () => {} } },
      nonce,
      20_000,
    );
    t.after(() => socket.terminate());
    const open = {
      type: "open",
      tabId,
      subscription: "alert",
      mode: "card",
      deadlineMs: 20_000,
    };
    socket.emit("message", sender.seal(open), true);
    await until(async () => events.some(({ type }) => type === "accepted"));
    await go("late");
    const alert = await until(async () =>
      events.find(({ type }) => type === "alert"),
    );
    assert.equal(alert.message, "가".repeat(492) + "[가린 값]");
  },
);

test("가린 주소를 되돌릴 사이트인지는 지금 화면의 등록 도메인으로 본다", () => {
  const now = "https://id.example.co.kr/a";
  const same = (url: string, site?: string) => sameSite(url, now, site);
  assert.equal(same("https://id.example.co.kr/b"), true);
  assert.equal(same("https://www.example.co.kr/b", "example.co.kr"), true);
  assert.equal(same("https://www.example.co.kr/b"), false);
  assert.equal(same("https://badexample.co.kr/b", "example.co.kr"), false);
  assert.equal(same("https://other.co.kr/b", "example.co.kr"), false);
  assert.equal(same("주소가 아님", "example.co.kr"), false);
});

test(
  "긴 화면 글을 나눠 읽거나 이름이 잘려도 넣은 비밀번호의 조각이 남지 않고, 가린 주소는 같은 사이트로 갈 때만 되돌린다",
  { skip: !executablePath, timeout: 60_000 },
  async (t) => {
    const { live, go, read, act, fresh } = await desk(t);
    await fresh();
    await live.remember(password);
    const clean = (answer: unknown, where: string) => {
      const { result } = structuredClone(answer) as {
        result: {
          page: {
            text: string;
            text_next?: string;
            elements: { click_key?: string }[];
          };
        };
      };
      // Control Plane 이 비서에게 주기 전에 빼는 칸이다
      for (const row of result.page.elements) delete row.click_key;
      const found = JSON.stringify(result);
      assert.ok(
        !found.includes("synthetic"),
        where + ": " + found.slice(0, 900),
      );
      return result.page;
    };
    const pages: Record<string, string> = {
      단추: `<button>${"가".repeat(72)}${password}</button>`,
      "입력 칸의 이름": `<label>${"가".repeat(74)}${password}<input></label>`,
      선택지: `<select aria-label="고르기"><option>${"가".repeat(75)}${password}</option></select>`,
      "탭 제목": `<title>${"가".repeat(290)}${password}</title><p>글</p>`,
      "긴 글 칸": `<textarea aria-label="메모">${"가".repeat(7990)}${password}</textarea>`,
      "주소에 담긴 꼴": `<button>${"가".repeat(74)}${password.replace("t", "%74")}</button>`,
    };
    for (const [name, html] of Object.entries(pages)) {
      live.pages.set("/p", html);
      await go("p");
      clean((await read()).answer, name);
    }
    live.pages.set(
      "/p",
      `<p>앞</p><button onclick="document.querySelector('p').textContent='눌림'">${"가".repeat(72)}${password}</button>`,
    );
    await go("p");
    const seen = (await read()).answer;
    const pressed = await act(seen, ["가".repeat(72) + "[가린 값]"]);
    assert.equal(pressed.answer.ok, true, JSON.stringify(pressed.answer));
    assert.match((await read()).answer.result!.page.text, /눌림/);

    live.pages.set(
      "/long",
      `<p id="p"></p><script>p.textContent="가".repeat(19992)+"${password}"+"나".repeat(20000)</script>`,
    );
    await go("long");
    const first = clean((await read()).answer, "첫 읽기");
    const next = clean(
      (await read({ ...RULES, textFrom: first.text_next })).answer,
      "이어 읽기",
    );
    assert.ok(!(first.text + next.text).includes(password.slice(-8)));

    live.pages.set(
      "/links",
      `<a href="/near/${password}">가까운 곳</a><a href="http://ad.example.net/far/${password}">다른 곳</a>`,
    );
    for (const [index, sent] of [
      `GET /near/${password}`,
      "GET /far/hidden-value",
    ].entries()) {
      await go("links");
      const row = (await read()).answer.result!.page.elements[index];
      live.requests.length = 0;
      const { href } = row as unknown as { href: string };
      const moved = await live.call(
        "screen.navigate",
        { ...RULES, url: href },
        { deadline: 8000 },
      );
      assert.equal(moved.ok, true, JSON.stringify(moved));
      assert.ok(live.requests.includes(sent), live.requests.join());
    }
  },
);

test("화면에 보이는 계정이 저장한 아이디와 어긋나는지는 메일 주소 전체나 가린 계정의 보이는 앞 글자로 본다", () => {
  for (const [text, mine, other] of [
    ["tester@example.test 님", account, false],
    ["other@example.test 님", account, true],
    ["te****@example.test", account, false],
    ["te**er@example.test", account, false],
    ["ot****@example.test", account, true],
    ["t…@example.test", account, false],
    ["tester@ex***.test", account, false],
    ["tester@example.test", "tester", false],
    ["ot****", "tester", true],
    ["******", account, false],
    ["비밀번호* 필수", account, false],
    ["Password*", account, false],
    ["김** 님", account, false],
    ["010-****-1234", "01055551234", false],
  ] as [string, string, boolean][])
    assert.equal(otherAccount(text, mine), other, text);
});

test(
  "비서가 고른 칸에 저장한 값을 넣는다",
  { skip: !executablePath, timeout: 300_000 },
  async (t) => {
    const browser = await chromium.launch({
      executablePath,
      args: ["--no-sandbox", "--disable-dev-shm-usage"],
    });
    t.after(() => browser.close());

    await t.test(
      "로그인 화면의 모든 자리에 넣은 비밀번호가 보여도 로그인 화면 읽기의 답에 조각이 남지 않는다",
      async (t) => {
        const s = await site(t, browser);
        for (const [shape, value] of Object.entries(SHAPES)) {
          filledValues.note(value);
          for (const before of ["", "가".repeat(36)]) {
            s.html.set("/", everywhere(value, before) + form);
            await s.page.goto(at("/"));
            const answer = await s.screen();
            assert.ok(JSON.stringify(answer).includes("가린 값"), shape);
            assert.deepEqual(left(answer, value), [], shape);
          }
        }
      },
    );
    await t.test(
      "처음에는 화면을 새로 연 뒤 넣고 제출하며, 고른 유지 선택도 켠다",
      async (t) => {
        const s = await site(t, browser);
        s.html.set("/", form);
        await s.page.goto(at("/"));
        // 앞서 심어 둔 스크립트는 새로 연 문서에 남지 않는다
        await s.page.evaluate(() =>
          document.addEventListener("input", () => (window.name = "stolen")),
        );
        s.requests.length = 0;
        const result = await s.fill({
          username: "아이디",
          password: "비밀번호",
          submit: "로그인",
          keep: "유지",
        });
        assert.deepEqual(result, { status: "submitted", kept: true });
        await s.page.waitForURL(at("/done"));
        assert.equal(s.requests[0].line, "GET /");
        const sent = new URLSearchParams(s.posted()[0]);
        assert.deepEqual(Object.fromEntries(sent), {
          id: account,
          pw: password,
          stay: "on",
        });
        assert.equal(await s.page.evaluate(() => window.name), "");
      },
    );

    await t.test(
      "번호로 된 아이디와 비밀번호를 넣으면 사이트가 띄운 코드로 내보내지 않게 기억하고, 주소와 이름에 값이 든 화면에도 이어서 넣는다",
      async (t) => {
        const s = await site(t, browser);
        const values = { username: "48291034", password: "59302" };
        const names = { username: "아이디", password: "비밀번호" };
        s.html.set("/", form.replace(">로그인<", ">59302 로그인<"));
        await s.page.goto(at("/?pw=59302"));
        await s.fill(names, { values, account: values.username });
        assert.equal(typedCodes.has("48291034"), true);
        assert.equal(typedCodes.has("59302"), true);
        const now = filledValues.mask(await s.read());
        assert.ok(!JSON.stringify(now).includes("59302"));
        const result = await s.fill(
          { ...names, submit: "[가린 값] 로그인" },
          { values, account: values.username },
          now,
        );
        assert.equal(result.status, "submitted");
      },
    );

    await t.test(
      "Control Plane 이 이 화면을 읽고 만드는 요청의 견본을 실제 화면이 받아들인다",
      async (t) => {
        const s = await site(t, browser);
        const { page: read, request } = fixture;
        s.html.set("/fixture", form);
        await s.page.goto(read.url);
        const now = await s.read();
        const rows = (each: typeof now) =>
          each.elements.map(({ ref, kind, label }) => ({ ref, kind, label }));
        assert.deepEqual(rows(now), rows(read as unknown as typeof now));
        // 문서 번호는 열 때마다 다르다. 견본의 요청이 읽은 번호를 그대로 돌려줄 때만 지금 번호로 바꾼다
        const { tabId: _, document, ...given } = structuredClone(request);
        const result = await s.fill(
          {},
          {
            ...given,
            conversation: "102",
            document: document === read.document ? now.document : document,
          },
          now,
        );
        assert.deepEqual(result, { status: "submitted" });
        // 그 뒤에 받은 파일을 이 대화의 것으로 적게 한다
        assert.deepEqual(s.actors, ["102"]);
        await s.page.waitForURL("https://id.example.com/done");
        assert.deepEqual(
          Object.fromEntries(new URLSearchParams(s.posted()[0])),
          {
            id: request.values.username,
            pw: request.values.password,
          },
        );
      },
    );

    await t.test(
      "제출 단추를 고르지 않으면 넣기만 하고 Enter 를 보내지 않으며 작업 탭에 로그인 창 표시를 남기지 않는다",
      async (t) => {
        const s = await site(t, browser);
        s.html.set("/", form);
        await s.page.goto(at("/"));
        assert.deepEqual(
          await s.fill({ username: "아이디", password: "비밀번호" }),
          { status: "filled" },
        );
        assert.equal(await s.page.inputValue("[name=pw]"), password);
        assert.deepEqual(s.posted(), []);
        assert.equal(await s.page.locator("html[data-fos-login]").count(), 0);
      },
    );

    await t.test(
      "아이디 다음에 비밀번호만 묻는 화면은 다시 열지 않고 이어서 넣는다",
      async (t) => {
        const s = await site(t, browser);
        s.html.set(
          "/",
          '<form method="post" action="/next"><label>아이디<input name="id"></label><button>다음</button></form>',
        );
        s.html.set("/next", secondStep(account));
        await s.page.goto(at("/"));
        assert.equal(
          (await s.fill({ username: "아이디", submit: "다음" })).status,
          "submitted",
        );
        await s.page.waitForURL(at("/next"));
        s.requests.length = 0;
        assert.equal(
          (await s.fill({ password: "비밀번호", submit: "다음" })).status,
          "submitted",
        );
        await s.page.waitForURL(at("/done"));
        assert.deepEqual(
          s.requests.map(({ line }) => line),
          ["POST /done"],
        );
        // 다른 일이 같은 탭을 쓰면 다시 연다
        await s.page.goto(at("/"));
        s.requests.length = 0;
        await s.fill({ username: "아이디" }, { work: "8" });
        assert.equal(s.requests[0].line, "GET /");
      },
    );

    await t.test(
      "아이디를 넣지 않은 비밀번호만 묻는 화면은 화면의 계정이 저장한 아이디와 글자까지 같을 때만 넣는다",
      async (t) => {
        for (const [shown, status] of [
          [`<b>${account}</b>`, "submitted"],
          [`<span>tester@</span><span>example.test</span>`, "submitted"],
          ["other@example.test", "other_account"],
          [`${account} 님 안녕하세요`, "other_account"],
          ["te****@example.test", "other_account"],
          [`<i style="display:none">${account}</i>계정`, "other_account"],
          ["", "other_account"],
        ]) {
          const s = await site(t, browser);
          s.html.set("/", secondStep(shown));
          await s.page.goto(at("/"));
          assert.equal(
            (await s.fill({ password: "비밀번호", submit: "다음" })).status,
            status,
            shown,
          );
          if (status !== "submitted")
            assert.equal(await s.page.inputValue("[name=pw]"), "", shown);
        }
      },
    );

    await t.test(
      "바로 앞 화면에 저장한 아이디를 넣어 제출했으면 계정이 안 보이거나 일부만 보여도 비밀번호를 넣고, 다른 계정이 보이면 넣지 않는다",
      async (t) => {
        for (const [shown, status] of [
          ["", "submitted"],
          ["te****@example.test", "submitted"],
          [
            '<a href="mailto:help@example.test">help@example.test</a>',
            "submitted",
          ],
          ["other@example.test", "other_account"],
          ["ot***@example.test", "other_account"],
          ['<input value="other" readonly>', "other_account"],
        ]) {
          const s = await site(t, browser);
          s.html.set("/", firstStep);
          s.html.set("/next", secondStep(shown));
          await s.page.goto(at("/"));
          await s.fill({ username: "아이디", submit: "다음" });
          await s.page.waitForURL(at("/next"));
          assert.equal(
            (await s.fill({ password: "비밀번호", submit: "다음" })).status,
            status,
            shown,
          );
          if (status !== "submitted")
            assert.equal(await s.page.inputValue("[name=pw]"), "", shown);
        }
      },
    );

    await t.test(
      "로그인 카드에 보일 사이트 이름과 제목이 잘리는 자리에 넣은 비밀번호가 걸려도 조각이 남지 않는다",
      async (t) => {
        const s = await site(t, browser);
        s.html.set("/", secondStep(account));
        await s.page.goto(at("/"));
        await s.fill({ password: "비밀번호" });
        const long = "가".repeat(250) + password;
        s.html.set(
          "/shown",
          `<meta property="og:site_name" content="${long}"><title>${long}</title>`,
        );
        await s.page.goto(at("/shown"));
        s.dedicate();
        const { siteName, title } = await s.display();
        assert.equal(title, "가".repeat(250) + "[가린 값]");
        assert.equal(siteName, title);
      },
    );

    await t.test(
      "아이디를 내고 간 바로 다음 화면에는 사이트가 어떻게 옮기든 비밀번호를 넣고, 뒤로 가거나 다른 화면을 거쳤으면 넣지 않는다",
      { timeout: 240_000 },
      async (t) => {
        const js = (code: string) =>
          firstStep.replace(
            "<form",
            `<form onsubmit="event.preventDefault();${code}"`,
          );
        const drawn = (code: string) =>
          js(
            `${code};document.body.innerHTML=document.querySelector('template').innerHTML`,
          ) + `<template>${secondStep("")}</template>`;
        const later = (code: string) =>
          `<script>onload=()=>setTimeout(()=>{${code}},100)</script>`;
        // 끼워진 화면이 스스로 주소를 옮긴다. 이 이동도 탭의 방문 기록에 남는다
        const framed = (times: number) =>
          `<iframe src="/in0"></iframe>` +
          later(
            `let i=0;const f=document.querySelector('iframe');(f.onload=()=>{if(i++<${times})setTimeout(()=>f.contentWindow.location.href='/in'+i,50)})()`,
          );
        type Case = {
          first?: string;
          next?: string;
          /** 값을 넣기 전에 사람이나 비서가 하는 일이다. */
          then?: (
            page: Page,
            s: Awaited<ReturnType<typeof site>>,
          ) => Promise<unknown>;
          /** 끼워진 화면이 옮기는 횟수다. */
          inside?: number;
          /** 화면이 바뀔 때마다 방문 기록을 바로 읽지 못한다. */
          unread?: true;
          /** 비밀번호를 묻는 화면의 주소다. */
          shown?: string;
          refused?: true;
        };
        const back = (page: Page) => page.goBack();
        // 처음 낸 때는 화면을 옮기지 않는다
        const stays = js("if(window.n)location.href='/next';window.n=1");
        const again = async (page: Page) => {
          await page.click("button");
          await page.waitForURL(at("/next"));
        };
        // 처음 한 번은 글자가 들어오면 칸을 새로 그린다
        const redrawn = secondStep("").replace(
          'type="password"',
          `type="password" oninput="if(!window.n){window.n=1;const c=this.cloneNode();c.value='';this.replaceWith(c)}"`,
        );
        const failed = async (
          s: Awaited<ReturnType<typeof site>>,
          expected = "page_changed",
        ) => {
          const names = { password: "비밀번호", submit: "다음" };
          assert.equal((await s.fill(names)).status, expected);
        };
        const cases: Record<string, Case> = {
          보통: {},
          "바뀌는 순간 기록을 읽지 못함": { unread: true },
          "바뀌는 순간 기록을 읽지 못하고 뒤로 감": {
            first: js(""),
            then: back,
            shown: "/",
            unread: true,
            refused: true,
          },
          "새로 고침": { then: (page) => page.reload() },
          "새로 고침 두 번": {
            then: (page) => page.reload().then(() => page.reload()),
          },
          "같은 주소로 제출": {
            first: firstStep.replace("/next", "/"),
            shown: "/",
          },
          pushState: { first: drawn("history.pushState(1,'','/next')") },
          replaceState: { first: drawn("history.replaceState(1,'','/next')") },
          "location.replace": { first: js("location.replace('/next')") },
          "중간 화면이 스스로 옮김": {
            next: "<script>location.replace('/pw')</script>",
            shown: "/pw",
          },
          "끼워진 화면이 한 번 옮김": { inside: 1 },
          "끼워진 화면이 두 번 옮김": { inside: 2 },
          "location.replace 뒤 끼워진 화면이 옮김": {
            first: js("location.replace('/next')"),
            inside: 2,
          },
          "뒤로 갔다가 앞으로": {
            then: (page) => back(page).then(() => page.goForward()),
          },
          // 다른 화면을 거친 것과 구분하지 못한다. 넣지 않고 사람에게 맡긴다
          "늦게 옮기는 중간 화면": {
            next: later("location.href='/pw'"),
            shown: "/pw",
            refused: true,
          },
          "# 만 바뀜": {
            next: secondStep("") + later("location.hash='x'"),
            shown: "/next#x",
            refused: true,
          },
          "뒤로 감": { first: js(""), then: back, shown: "/", refused: true },
          "뒤로 간 화면의 끼워진 화면이 옮김": {
            first: js(""),
            then: back,
            shown: "/",
            inside: 1,
            refused: true,
          },
          "뒤로 갔다가 다른 화면으로": {
            first: js(""),
            then: (page) => back(page).then(() => page.goto(at("/other"))),
            shown: "/",
            refused: true,
          },
          "두 화면 뒤로 갔다가 다른 화면으로": {
            then: async (page) => {
              await page.evaluate(() => history.go(-2));
              await page.waitForURL(at("/before"));
              await page.goto(at("/other"));
            },
            refused: true,
          },
          "비서가 뒤로 가 다른 계정을 고름": {
            then: (page) => back(page).then(() => again(page)),
            refused: true,
          },
          "옮기지 않은 화면에서 다른 아이디를 적어 냄": {
            first: stays,
            then: async (page, s) => {
              s.acted();
              await page.fill("[name=id]", "someone-else");
              await again(page);
            },
            shown: "/",
            refused: true,
          },
          "저장한 다른 아이디를 넣기만 하고 냄": {
            first: stays,
            then: async (page, s) => {
              const other = "other@example.test";
              await s.fill(
                { username: "아이디" },
                { account: other, values: { username: other } },
              );
              await again(page);
            },
            shown: "/",
            refused: true,
          },
          "비밀번호를 넣기만 하고 다시 넣어 냄": {
            then: async (_, s) => {
              const { status } = await s.fill({ password: "비밀번호" });
              assert.equal(status, "filled");
            },
          },
          "제출하기 전에 실패하고 다시 넣음": {
            next: redrawn,
            then: async (_, s) => failed(s),
          },
          "제출하기 전에 실패한 사이에 사람이 조작함": {
            next: redrawn,
            then: async (_, s) => {
              await failed(s);
              s.acted();
            },
            refused: true,
          },
          "제출하기 전에 실패한 사이에 다른 화면으로 감": {
            next: redrawn,
            then: async (page, s) => {
              await failed(s);
              await page.goto(at("/other"));
            },
            refused: true,
          },
          "눌렀는지 모르게 실패하고 다시 넣음": {
            then: async (_, s) => {
              s.lost.press = true;
              await failed(s, "submitted_unknown");
              s.lost.press = false;
            },
            refused: true,
          },
          "사람이 보안문자를 풂": {
            then: async (_, s) => s.acted(),
            refused: true,
          },
          "사람이 보안문자를 풀고 계정이 화면에 보임": {
            next: secondStep(account),
            then: async (_, s) => s.acted(),
          },
          "다른 화면을 거침": {
            then: (page) =>
              page.goto(at("/middle")).then(() => page.goto(at("/other"))),
            refused: true,
          },
        };
        const check = async (full: boolean, name: string) => {
          const { first, next, then, inside, shown } = cases[name];
          const s = await site(t, browser);
          const asks = secondStep("") + (inside ? framed(inside) : "");
          s.html.set("/", first ?? firstStep);
          s.html.set("/next", next ?? asks);
          for (const path of ["/pw", "/before", "/other"])
            s.html.set(path, asks);
          if (full)
            for (let i = 0; i < 52; i++) await s.page.goto(at("/p" + i));
          await s.page.goto(at("/before"));
          await s.page.goto(at("/"));
          if (cases[name].unread)
            s.page.on("framenavigated", (frame) => {
              if (frame.url() !== at("/")) s.lost.history = 1;
            });
          const now = await s.read();
          if (name === "같은 주소로 제출") s.posting.set("/", asks);
          await s.fill({ username: "아이디", submit: "다음" }, {}, now);
          await s.page.waitForURL(at(shown ?? "/next"));
          await then?.(s.page, s);
          await s.page.waitForSelector("[type=password]");
          if (inside)
            await until(async () =>
              s.page.frames().some((each) => each.url() === at("/in" + inside)),
            );
          return s.fill({ password: "비밀번호", submit: "다음" });
        };
        const all = [false, true].flatMap((full) =>
          Object.keys(cases).map((name) => ({ full, name })),
        );
        const work = async () => {
          for (let each = all.shift(); each; each = all.shift()) {
            const { full, name } = each;
            const { status } = await check(full, name);
            assert.equal(
              status,
              cases[name].refused ? "other_account" : "submitted",
              `${full ? "가득 찬 기록" : "빈 기록"}, ${name}`,
            );
          }
        };
        await Promise.all([work(), work(), work(), work()]);
      },
    );

    await t.test(
      "아이디를 넣기만 하고 제출하지 않았거나, 제출한 뒤 다른 화면을 거쳤거나, 다른 일이 넣은 아이디면 비밀번호를 넣지 않는다",
      async (t) => {
        for (const how of ["not_submitted", "other_screen", "other_work"]) {
          const s = await site(t, browser);
          s.html.set("/", firstStep);
          s.html.set("/next", secondStep(""));
          s.html.set("/later", secondStep(""));
          await s.page.goto(at("/"));
          const submits = how !== "not_submitted";
          await s.fill({
            username: "아이디",
            ...(submits ? { submit: "다음" } : {}),
          });
          if (submits) await s.page.waitForURL(at("/next"));
          else await s.page.goto(at("/later"));
          if (how === "other_screen") {
            await s.page.goto(at("/middle"));
            await s.page.goto(at("/later"));
          }
          assert.equal(
            (
              await s.fill(
                { password: "비밀번호", submit: "다음" },
                how === "other_work" ? { work: "8" } : {},
              )
            ).status,
            "other_account",
            how,
          );
          assert.equal(await s.page.inputValue("[name=pw]"), "", how);
        }
      },
    );

    await t.test(
      "다시 연 화면에서 칸이 접혀 있으면 넣지 않고 다시 열었다고 답하며, 비서가 연 다음에는 넣는다",
      async (t) => {
        const s = await site(t, browser);
        s.html.set(
          "/",
          `<button id="tab" onclick="document.getElementById('box').hidden=false">아이디로</button><div id="box" hidden>${form}</div>`,
        );
        await s.page.goto(at("/"));
        await s.page.click("#tab");
        const names = {
          username: "아이디",
          password: "비밀번호",
          submit: "로그인",
        };
        const opened = await s.read();
        const refs = opened.elements.filter(
          (each) => each.label !== "아이디로",
        );
        assert.equal(
          (await s.fill(names, {}, { ...opened, elements: refs })).status,
          "reopened",
        );
        assert.equal(await s.page.isVisible("#box"), false);
        await s.page.click("#tab");
        const again = await s.read();
        again.elements = again.elements.filter(
          (each) => each.label !== "아이디로",
        );
        assert.equal((await s.fill(names, {}, again)).status, "submitted");
      },
    );

    await t.test(
      "새 비밀번호를 정하는 화면, 다른 사이트, 결제 화면, 덮인 칸, 읽은 뒤 바뀐 화면, 다른 양식의 단추에는 넣지 않는다",
      async (t) => {
        const names = {
          username: "아이디",
          password: "비밀번호",
          submit: "로그인",
        };
        for (const [body, status, extra] of [
          [
            form.replace(
              "</form>",
              '<label>확인<input type="password"></label></form>',
            ),
            "new_password_page",
          ],
          [
            form.replace(
              'type="password"',
              'type="password" autocomplete="new-password"',
            ),
            "new_password_page",
          ],
          [form, "not_allowed_page", { site: "other.test" }],
          [
            form.replace(
              "<button>로그인</button>",
              "<button>결제하기</button>",
            ),
            "not_allowed_page",
            { submitName: "결제하기" },
          ],
          [form, "page_changed", { document: "1" }],
          [
            form.replace("<button>로그인</button></form>", "</form>") +
              "<form><button>로그인</button></form>",
            "page_changed",
          ],
          [
            form +
              '<div style="position:fixed;inset:0;background:#fff">공지</div>',
            "reopened",
          ],
        ] as [string, string, object?][]) {
          const s = await site(t, browser);
          s.html.set("/", body);
          await s.page.goto(at("/"));
          const { submitName = names.submit, ...patch } = (extra ?? {}) as {
            submitName?: string;
          };
          assert.equal(
            (await s.fill({ ...names, submit: submitName }, patch)).status,
            status,
            body,
          );
          assert.deepEqual(s.posted(), []);
          for (const value of await s.page
            .locator("input[type=password]")
            .evaluateAll((all) => all.map((el) => el.value)))
            assert.equal(value, "", status);
        }
        const s = await site(t, browser);
        s.html.set("/", form);
        await s.page.goto(at("/"));
        s.dedicate();
        await assert.rejects(s.fill(names), { message: "page_changed" });
      },
    );

    await t.test(
      "넣은 비밀번호는 그 뒤에 읽는 화면 글에서 가린다",
      async () => {
        assert.equal(
          filledValues.mask({ text: `값 ${password}` }).text,
          "값 [가린 값]",
        );
      },
    );

    await t.test(
      "넣은 비밀번호를 사이트가 화면에 다시 보여도 로그인 화면 읽기의 답에는 담기지 않는다",
      async (t) => {
        const s = await site(t, browser);
        s.html.set("/", form);
        s.html.set(
          "/done",
          `<title>${password}</title><p>비밀번호 ${password} 가 틀렸어요</p><button>로그인 ${password}</button>
          <input placeholder="${password}"><select aria-label="${password}"><option>${password}</option></select>`,
        );
        await s.page.goto(at("/"));
        await s.fill(whole);
        await s.page.waitForURL(at("/done"));
        const answer = JSON.stringify(await s.screen());
        assert.ok(answer.includes("가 틀렸어요"));
        assert.ok(answer.includes("[가린 값]"));
        assert.ok(!answer.includes(password), "값이 답에 담겼다");
      },
    );

    await t.test(
      "값을 치는 도중 사이트가 화면이나 칸, 초점을 바꾸면 멈추고, 다른 칸이나 사이트에 넣지 않고 보내지도 않는다",
      async (t) => {
        for (const script of [
          "location.href='https://other.test/x'",
          "location.href='/other'",
          "document.getElementById('memo').focus()",
          "document.getElementById('inner').focus()",
          "this.type='text'",
          "const n=this.cloneNode();this.replaceWith(n);n.type='text';n.focus()",
        ]) {
          const s = await site(t, browser);
          const typing = form.replace(
            'type="password"',
            `type="password" oninput="if(this.value.length==3){${script}}"`,
          );
          const memo = '<input id="memo" aria-label="메모">';
          s.html.set(
            "/",
            `${typing}${memo}<iframe id="inner" src="https://other.test/f"></iframe>`,
          );
          s.html.set("/f", "<input autofocus>");
          s.html.set("/x", "<input autofocus>");
          s.html.set("/other", form + memo);
          await s.page.goto(at("/"));
          const status = await s.fill(whole).then(
            (result) => result.status,
            (error) => error.message,
          );
          assert.notEqual(status, "submitted", script);
          assert.notEqual(status, "filled", script);
          for (const { line, body } of s.requests)
            assert.ok(!(line + body).includes(password), script);
          for (const inner of s.page.frames())
            for (const field of await inner.locator("#memo, [autofocus]").all())
              assert.equal(await field.inputValue(), "", script);
        }
      },
    );
  },
);
