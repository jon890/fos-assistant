// 비서가 고른 칸에 저장한 값을 넣는 요청(service/act/value-fill.ts)을 실제 Chromium 과 합성 https 화면으로 확인한다.

import assert from "node:assert/strict";
import { randomBytes } from "node:crypto";
import { EventEmitter } from "node:events";
import test, { type TestContext } from "node:test";
import { chromium, selectors, type Browser, type Page } from "playwright-core";
import {
  FilledValues,
  filledValues,
  sameSite,
} from "../../service/act/filled-values.ts";
import { openLogin, sealLogin } from "../../service/login/login-codec.ts";
import { LoginService } from "../../service/login/login-service.ts";
import { loginWatch } from "../../service/login/login-watch.ts";
import { StreamCodec } from "../../service/stream/stream-codec.ts";
import {
  pageExpression,
  selectorEngine,
} from "../../service/page/page-read.ts";
import { readScreen } from "../../service/page/screenshot.ts";
import {
  LOOKS,
  OPERATIONS,
  type Operation,
} from "../../service/server/protocol.ts";
import { ScreenService } from "../../service/server/screen-service.ts";
import { typedCodes } from "../../service/page/typed-codes.ts";
import { otherAccount, validateFill } from "../../service/act/value-fill.ts";
import type { BrowserWindows } from "../../service/server/windows.ts";
import { PaymentWatches } from "../../service/payment/payment-watch.ts";
import fixture from "../fixtures/service/fill.json" with { type: "json" };
import { desk, RULES } from "./dialog-desk.ts";
import { everywhere, left, SHAPES } from "./filled-screens.ts";
import { KeptFrames } from "../../service/act/followed-frames.ts";
import { idleOpenings } from "../support/idle-openings.ts";
import { until } from "../support/live-browser.ts";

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
  const lost = { press: false };
  /** 화면의 계정을 확인한 바로 뒤와 글자를 치는 도중에 한 번 부른다. */
  const checked: { then?: () => unknown } = {};
  const typing: { then?: () => void } = {};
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
    session.send = ((
      method: string,
      params: { type?: string; functionDeclaration?: string },
    ) => {
      if (lost.press && params?.type === "mousePressed")
        return Promise.reject(new Error("synthetic"));
      if (method.startsWith("Input.") && !params.type?.startsWith("mouse")) {
        typing.then?.();
        typing.then = undefined;
      }
      if (params?.functionDeclaration?.includes("shownTexts") && checked.then)
        return send(method, params).finally(() => {
          const { then } = checked;
          checked.then = undefined;
          return then?.();
        });
      return send(method, params);
    }) as typeof session.send;
    return session;
  };
  const probe = await context.newCDPSession(page);
  const tabId = (await probe.send("Target.getTargetInfo")).targetInfo.targetId;
  let dedicated = false;
  const closed: string[] = [];
  const windows = {
    acts: 0,
    order: { order: [tabId, "old"] },
    cdp: { close: async (id: string) => void closed.push(id) },
    openings: { ...idleOpenings, clear: async () => false },
    payments: new PaymentWatches(),
    kept: () => new KeptFrames(),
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
  };
  const service = new LoginService(windows as unknown as BrowserWindows);
  const screens = new ScreenService(windows as unknown as BrowserWindows);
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
    checked,
    typing,
    /** Control Plane 이 일이 도는 동안 주기로 보내는 탭 정리다. 닫은 탭을 준다. */
    trim: async () => {
      await screens.run(
        "screen.trim",
        { maxAttached: 0, guardedTabIds: [], finishing: true },
        "system",
        AbortSignal.timeout(5000),
      );
      return closed;
    },
    /** 사람이나 비서의 조작이 들어온 것을 알린다. */
    acted: () => service.acted(),
    actors,
    requests,
    read,
    fill,
    photo: () =>
      readScreen(
        page,
        probe,
        page.url(),
        { ownedSites: [] },
        { engine: "fosfillphoto" },
        AbortSignal.timeout(10_000),
      ),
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

test("화면을 보기만 하는 동작이 아니면, 줄을 서 있다가 시작할 때 화면을 조작한 횟수를 올린다", async () => {
  // 새 동작은 여기 적지 않으면 조작으로 본다. 화면을 바꾸지 않는 것을 확인하고 적는다
  assert.deepEqual([...LOOKS].sort(), [
    "file.latest",
    "file.read",
    "login.marked",
    "login.picture",
    "login.read",
    "login.site-display",
    "login.tabs",
    "login.watch",
    "ready",
    "screen.frame",
    "screen.read",
    "screen.screenshot",
    "screen.stream",
    "screen.tabs",
    "screen.trim",
    "screen.windows",
  ]);
  const queued = (Object.keys(OPERATIONS) as Operation[]).filter(
    (op) =>
      /^(login|screen|document|cookies)\./.test(op) &&
      !["screen.stream", "login.watch", "screen.stop"].includes(op),
  );
  for (const op of queued) {
    const fill = Promise.withResolvers<void>();
    let pending: Promise<unknown> = fill.promise;
    const windows = {
      acts: 0,
      openings: idleOpenings,
      exclusive: (_: AbortSignal, work: () => Promise<unknown>) =>
        (pending = pending.then(work)),
      // 횟수를 올린 뒤의 일은 보지 않는다
      snapshot: () => Promise.reject(new Error("synthetic")),
    };
    const real = windows as unknown as BrowserWindows;
    const signal = AbortSignal.timeout(5000);
    let done: Promise<unknown>;
    if (/^(login|cookies)/.test(op)) {
      const caller = op === "cookies.clear" ? "system" : "login";
      const parts = {
        method: "POST",
        path: "/v1/" + op,
        caller,
        time: "1",
        nonce: "test",
        deadline: "1",
        body: "",
      };
      parts.body = JSON.stringify(sealLogin(key, parts, "request", {}));
      done = new LoginService(real).run(op, key, parts, signal);
    } else done = new ScreenService(real).run(op, {}, "tool", signal);
    // 값 넣기가 도는 동안 도착했고, 그 넣기가 아이디를 낸다
    const before = windows.acts;
    fill.resolve();
    await done.catch(() => {});
    assert.equal(windows.acts === before, LOOKS.has(op), op);
  }
});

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
    { accountIsPassword: "yes" },
    { unattended: "yes" },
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

test("화면이 대문자로 바꾸거나 빈칸을 줄이거나 글자 사이를 벌려 보인 비밀번호도 가린다", () => {
  const filled = new FilledValues();
  filled.note("my  pw-Two99");
  for (const shown of [
    "MY  PW-TWO99",
    "my pw-Two99",
    "my\u00a0 pw-Two99",
    "m y p w - T w o 9 9",
    "my pw-\u00adTwo\u200b99",
  ]) {
    assert.deepEqual(filled.mask({ text: `입력 ${shown} 끝` }), {
      text: "입력 [가린 값] 끝",
    });
    assert.ok(filled.shown(shown), shown);
  }
  assert.deepEqual(filled.mask({ text: "my pw-Two98" }), {
    text: "my pw-Two98",
  });
});

test("숫자로만 된 비밀번호는 더 긴 번호나 금액의 일부를 가리지 않고, 사진은 찍지 않는다", () => {
  const filled = new FilledValues();
  filled.note("1234");
  const given = { text: "합계 12345원, 1,234원, 91234, 1234.5점, 1234" };
  assert.equal(
    filled.mask(given).text,
    "합계 12345원, 1,234원, 91234, 1234.5점, [가린 값]",
  );
  assert.equal(
    filled.mask({ text: "번호1234입니다." }).text,
    "번호[가린 값]입니다.",
  );
  assert.equal(filled.mask({ text: "값은 1234." }).text, "값은 [가린 값].");
  // 주소에서 바꿔 적은 글자의 끝 숫자는 이어진 번호가 아니다
  assert.equal(
    filled.mask({ url: "https://a.test/%EA%B0%801234" }).url,
    "https://a.test/%EA%B0%80hidden-value",
  );
  const html = Buffer.from("<b>12345원</b> 1234").toString("base64");
  assert.equal(
    Buffer.from(
      filled.mask({ htmlBase64: html }).htmlBase64,
      "base64",
    ).toString(),
    "<b>12345원</b> hidden-value",
  );
  // 바꿔 적은 글자의 끝 숫자는 이어진 번호가 아니고, 바꿔 적은 숫자는 이어진 번호다
  for (const lead of ["\\u0022", "\\x22", "%2522", "&#34;", "%22", "&#x22;"]) {
    const { text } = filled.mask({ text: `${lead}1234${lead}` });
    assert.equal(text, `${lead}[가린 값]${lead}`);
  }
  for (const text of ["\\u00351234", "%351234", "%25351234"])
    assert.equal(filled.mask({ text }).text, text);
  // 앞뒤에 빈칸이 있는 숫자도 같은 기준으로 본다
  for (const value of ["1234 ", " 1234"]) {
    const spaced = new FilledValues();
    spaced.note(value);
    const amounts = "합계 12345원, 1,234원, 91234원, 1 2 3 4";
    assert.equal(spaced.mask({ text: amounts }).text, amounts);
    assert.equal(spaced.mask({ text: "(1234)" }).text, "([가린 값])");
  }
  // 사진에 담길 글은 떨어진 자리의 숫자가 이어 붙어 오므로 넓게 본다
  assert.ok(filled.shown("12345"));
});

test("같은 비밀번호를 두 표기로 담은 주소가 한 화면에 있어도 지금 화면의 주소는 그대로 되돌리고, 링크는 고르지 않는다", () => {
  const filled = new FilledValues();
  filled.note("p@ss word!12");
  const url = "https://a.test/p?x=p%40ss%20word!12";
  const href = "https://a.test/p?x=p@ss+word!12";
  const masked = filled.mask({ page: { url, elements: [{ href }] } });
  assert.equal(masked.page.url, masked.page.elements[0].href);
  assert.deepEqual(filled.restore({ documentUrl: masked.page.url }), {
    documentUrl: url,
  });
  assert.throws(() => filled.restore({ url: masked.page.url }), {
    code: "page_changed",
  });
});

test("가린 이름이 겹쳤으면 화면의 일부만 다시 읽어서는 하나로 정하지 않고, 받은 파일은 나중 것을 고르지 않는다", () => {
  const filled = new FilledValues();
  filled.note("first-pw-1");
  filled.note("second-pw-2");
  const [one, two] = ["first-pw-1", "second-pw-2"].map((label) => ({ label }));
  const back = () => filled.restore({ label: "[가린 값]" });
  filled.mask({ elements: [one, two] });
  filled.mask({ elements: [two], find: "둘째" });
  assert.throws(back, { code: "page_changed" });
  filled.mask({ elements: [two], elements_truncated: true });
  assert.throws(back, { code: "page_changed" });
  filled.mask({ elements: [two], elements_truncated: false });
  assert.deepEqual(back(), two);

  const named = (name: string) => filled.mask({ file: { name } });
  named("영수증-first-pw-1.pdf");
  const asked = () => filled.restore({ name: "영수증-[가린 값].pdf" }, "file");
  assert.deepEqual(asked(), { name: "영수증-first-pw-1.pdf" });
  named("영수증-second-pw-2.pdf");
  assert.throws(asked, { code: "page_changed" });
});

test("문서 원문이 비밀번호의 기호를 이름으로 바꿔 적어도 가린다", () => {
  const filled = new FilledValues();
  filled.note("a@b!c 1");
  const read = (html: string) =>
    Buffer.from(
      filled.mask({ htmlBase64: Buffer.from(html).toString("base64") })
        .htmlBase64,
      "base64",
    ).toString();
  assert.equal(
    read("<p>a&commat;b&excl;c&nbsp;1 A@B!C 1</p>"),
    "<p>hidden-value hidden-value</p>",
  );
});

test("같은 글자가 길게 이어진 화면도 어떤 모양의 비밀번호를 기억했든 멈추지 않고 가린다", () => {
  // 길이에 따라 늘어나는 시간은 find-value.test.ts 가 본다
  const long = 1_000;
  const values = [
    ...["my pw one", "a b c d e", " lead pw", "pw end ", "a + + b", "a %20 b"],
    ...[
      "****",
      "aaaaaaab",
      "a*a*a*",
      "1111",
      "11112",
      "a\u200b\u200bbcd",
      "&#32 &",
      "a;;bcd",
      "1&nbsp;x",
      "a\\\\\\b",
    ],
  ];
  const runs = [
    " ",
    "*",
    "a",
    "1",
    "+",
    "%20",
    "\u00a0",
    "\u200b",
    "&nbsp;",
    "&#32;",
    "\\",
  ];
  for (const value of values) {
    const filled = new FilledValues();
    filled.note(value);
    for (const run of runs)
      for (const text of [
        run.repeat(long),
        value.trim()[0] + run.repeat(long),
        value.slice(0, -1) + run.repeat(long),
        value.replace(/\s/, run.repeat(long)).slice(0, -1),
      ]) {
        const at = performance.now();
        // 글, 주소, 사진, 자른 글은 같은 코드로 찾는다. 모두 거치는 것은 첫 꼴에서만 본다
        const whole = text === run.repeat(long);
        filled.mask({
          ...(whole && {
            url: "https://a.test/?q=" + text,
            click_key: "k:" + JSON.stringify([text]),
            text,
          }),
          htmlBase64: Buffer.from(text).toString("base64"),
        });
        if (whole) {
          filled.whole({ cuts: [[text, text.slice(0, 50)]] });
          filled.shown(text);
        }
        const took = performance.now() - at;
        assert.ok(took < 1000, `${value} | ${run} | ${took}ms`);
      }
  }
});

test("빈칸이 여럿이거나 + 가 붙은 비밀번호도 화면, 주소, 문서 원문에서 가린다", () => {
  for (const value of [
    "my pw one",
    " lead pw",
    "a +b cd",
    "a + + b",
    "x %20y z",
  ]) {
    const filled = new FilledValues();
    filled.note(value);
    const form = new URLSearchParams({ q: value }).toString();
    for (const shown of [
      value,
      value.replaceAll(" ", " ".repeat(1200)),
      value.replaceAll(" ", " \u200b\u00a0 "),
      value.toUpperCase(),
    ]) {
      const { text } = filled.mask({ text: `<${shown}>` });
      assert.match(text, /^<\s*\[가린 값\]\s*>$/, JSON.stringify(shown));
      const html = Buffer.from(`<${shown}>`).toString("base64");
      const masked = Buffer.from(
        filled.mask({ htmlBase64: html }).htmlBase64,
        "base64",
      ).toString();
      assert.match(masked, /^<\s*hidden-value\s*>$/, JSON.stringify(shown));
    }
    for (const query of [
      form,
      "q=" + encodeURIComponent(value),
      "q=" + encodeURI(value),
    ])
      assert.equal(
        filled
          .mask({ url: "https://a.test/?" + query })
          .url.replace(/%20|\+/g, ""),
        "https://a.test/?q=hidden-value",
        query,
      );
  }
});

test("기호와 빈칸이 섞인 비밀번호를 글자마다 어떤 방식으로 적어도 문서 원문에서 가린다", () => {
  const ref = (code: number) => [
    `&#${code};`,
    `&#0${code};`,
    `&#x${code.toString(16)};`,
    `&#X00${code.toString(16).toUpperCase()};`,
  ];
  const names: Record<string, string> = {
    ...{ "+": "&plus;", "&": "&amp;", "%": "&percnt;", "~": "&tilde;" },
    ...{ "\u00a0": "&nbsp;", "\u00ad": "&shy;", "\u200b": "&ZeroWidthSpace;" },
    ...{ é: "&eacute;", "€": "&euro;", "<": "&lt;", '"': "&quot;" },
  };
  // 스크립트의 글이다. 글자와 숫자는 역슬래시를 붙이면 뜻이 달라져 번호로만 적는다
  const script = (each: string) => {
    const code = each.codePointAt(0)!.toString(16);
    const unit = "\\u" + code.padStart(4, "0");
    return [
      ...[unit, `\\u{${code}}`, unit.replace("\\", "\\\\")],
      ...(/[+&%~<"\\]/.test(each) ? ["\\" + each] : []),
      ...(code.length < 3 ? ["\\x" + code.padStart(2, "0")] : []),
    ];
  };
  const ways = (each: string) => {
    const percent = [...Buffer.from(each)]
      .map((byte) => "%" + byte.toString(16).padStart(2, "0"))
      .join("");
    return [
      each,
      ...script(each),
      ...ref(each.codePointAt(0)!),
      ...(names[each] ? [names[each]] : []),
      ...[percent, percent.toUpperCase(), percent.replaceAll("%", "%25")],
      ...[
        percent.replaceAll("%", "&#37;"),
        percent.replaceAll("%", "&percnt;"),
      ],
      ...[percent, percent.toUpperCase(), percent.replaceAll("%", "%25")].map(
        (written) =>
          Array.from(written, (one) => `&#${one.charCodeAt(0)};`).join(""),
      ),
    ];
  };
  // 돌릴 때마다 같은 조합이 나오는 작은 난수다
  let seed = 7;
  const pick = <T>(from: T[]) =>
    from[(seed = (seed * 48271) % 2147483647) % from.length];
  const letters = [...'aZ7+&%~é€<"\\;한 \u00a0\u00ad\u200b'];
  const read = (filled: FilledValues, html: string) =>
    Buffer.from(
      filled.mask({ htmlBase64: Buffer.from(html).toString("base64") })
        .htmlBase64,
      "base64",
    ).toString();
  // 값에 든 %20 은 글자 셋을 같은 방식으로 적은 원문을 본다
  const literal = new FilledValues();
  literal.note("x%20 +y");
  for (const written of [
    "x%20 +y",
    encodeURIComponent("x%20 +y"),
    "x&#37;&#50;&#48;&#32;&#43;y",
    "x&percnt;20&nbsp;&plus;y",
  ])
    assert.equal(read(literal, `<p>${written}</p>`), "<p>hidden-value</p>");
  const values = [
    ...["a + b", "a +&b", "a\u200bb c", "p\u00adq r"],
    // 값의 일부가 이름이나 번호, 역슬래시 표기처럼 보인다
    ...["me &table1", "me &shy1", "k&#3z", "k%2z", "k\\u00z", "k\\\\z;;z"],
  ];
  for (let count = 0; count < 60; count++)
    values.push(
      "k" + Array.from({ length: 6 }, () => pick(letters)).join("") + "z",
    );
  for (const value of values) {
    const filled = new FilledValues();
    filled.note(value);
    for (let turn = 0; turn < 25; turn++) {
      const written = Array.from(value, (each) => pick(ways(each))).join("");
      assert.equal(
        read(filled, `<p>${written}</p>`),
        "<p>hidden-value</p>",
        JSON.stringify([value, written]),
      );
    }
  }
});

test("화면이 비밀번호 앞뒤의 빈칸을 빼고 보여도 가린다", () => {
  const filled = new FilledValues();
  filled.note(" lead pw ");
  const { text, url } = filled.mask({
    text: "(lead pw)",
    url: "https://a.test/?q=lead+pw",
  });
  assert.equal(text, "([가린 값])");
  assert.equal(url, "https://a.test/?q=hidden-value");
});
test("비밀번호가 없는 글과 원문은 비슷한 글자가 있어도 한 글자도 바꾸지 않는다", () => {
  const filled = new FilledValues();
  for (const value of ["a+b c1", "pass word", "1234", "k&#3z", "é\\1à"])
    filled.note(value);
  const plain =
    '<a href="/p?id=51234&amp;q=a%2Bb%20c2">pass&nbsp;the word</a> 12,340원 \\"k&#3;z\\" é1à 한글 a+b\\n';
  const { text, htmlBase64 } = filled.mask({
    text: plain,
    htmlBase64: Buffer.from(plain).toString("base64"),
  });
  assert.equal(text, plain);
  assert.equal(Buffer.from(htmlBase64, "base64").toString(), plain);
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
    loginWatch(socket, { key, login, stream }, nonce, 20_000);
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
    await selectors.register(
      "fosfillphoto",
      { content: selectorEngine() },
      { contentScript: true },
    );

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
      "사용자가 없는 실행은 비밀번호만 묻는 화면에 저장한 아이디가 보여도 넣지 않고, 같은 일에서 바로 앞에 그 아이디를 냈을 때만 넣는다",
      async (t) => {
        const s = await site(t, browser);
        const unattended = { unattended: true };
        s.html.set("/", secondStep(`<b>${account}</b>`));
        await s.page.goto(at("/"));
        assert.equal(
          (await s.fill({ password: "비밀번호", submit: "다음" }, unattended))
            .status,
          "other_account",
        );
        assert.equal(await s.page.inputValue("[name=pw]"), "");
        s.html.set(
          "/",
          '<form method="post" action="/next"><label>아이디<input name="id"></label><button>다음</button></form>',
        );
        s.html.set("/next", secondStep(account));
        await s.page.goto(at("/"));
        await s.fill({ username: "아이디", submit: "다음" }, unattended);
        await s.page.waitForURL(at("/next"));
        assert.equal(
          (await s.fill({ password: "비밀번호", submit: "다음" }, unattended))
            .status,
          "submitted",
        );
      },
    );

    await t.test(
      "아이디를 넣지 않은 비밀번호만 묻는 화면은 화면의 계정이 저장한 아이디와 글자까지 같고 다른 계정이 함께 보이지 않을 때만 넣는다",
      async (t) => {
        for (const [shown, status] of [
          [`<b>${account}</b>`, "submitted"],
          // 다른 계정을 고른 화면에 저장한 계정이 바꿀 수 있는 계정으로 남아 있다
          [`<b>other@example.test</b><p>${account}</p>`, "other_account"],
          [`<p>${account}</p><b>ot***@example.test</b>`, "other_account"],
          [`<p>${account}</p><input value="other" readonly>`, "other_account"],
          [
            `<b>${account}</b><a href="mailto:help@example.test">help@example.test</a>`,
            "submitted",
          ],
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
      "바로 앞 화면에 저장한 아이디를 냈더라도 다른 계정이 함께 보이면 비밀번호를 넣지 않는다",
      async (t) => {
        for (const [shown, status] of [
          ["", "submitted"],
          ["te****@example.test", "submitted"],
          [
            '<a href="mailto:help@example.test">help@example.test</a>',
            "submitted",
          ],
          [`<b>${account}</b><p>other@example.test</p>`, "other_account"],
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
      "비밀번호를 치는 도중 누가 화면을 조작하면 넣기만 하는 때에도 칸을 비우고 내지 않으며, 다시 넣을 때는 저장한 계정이 보일 때만 넣는다",
      async (t) => {
        for (const [shown, again, submit] of [
          ["", "other_account", "다음"],
          [account, "submitted", "다음"],
          // 단추를 누르지 않고 넣기만 한다
          ["", "other_account", undefined],
          [account, "filled", undefined],
        ] as const) {
          const s = await site(t, browser);
          s.html.set("/", firstStep);
          s.html.set("/next", secondStep(shown));
          await s.page.goto(at("/"));
          await s.fill({ username: "아이디", submit: "다음" });
          await s.page.waitForURL(at("/next"));
          s.typing.then = s.acted;
          const fill = () => s.fill({ password: "비밀번호", submit });
          assert.equal((await fill()).status, "page_changed", shown);
          assert.equal(await s.page.inputValue("[name=pw]"), "", shown);
          assert.equal((await fill()).status, again, shown);
          if (again === "submitted") await s.page.waitForURL(at("/done"));
          else assert.deepEqual(s.posted(), []);
        }
      },
    );

    await t.test(
      "넣기로 한 뒤 누가 화면을 바꾸면 칸에 치지도 내지도 않는다",
      async (t) => {
        for (const submit of ["다음", undefined]) {
          const s = await site(t, browser);
          const seen = "oninput=\"document.title='침'\" name";
          s.html.set(
            "/",
            secondStep(`<b>${account}</b>`).replace("name", seen),
          );
          await s.page.goto(at("/"));
          s.checked.then = () => {
            s.acted();
            return s.page.evaluate(
              () => (document.querySelector("b")!.textContent = "other"),
            );
          };
          const names = { password: "비밀번호", submit };
          assert.equal((await s.fill(names)).status, "page_changed");
          assert.equal(await s.page.title(), "");
          assert.equal(await s.page.inputValue("[name=pw]"), "");
          assert.deepEqual(s.posted(), []);
        }
      },
    );

    await t.test(
      "비밀번호를 넣는 사이 화면의 계정이 바뀌면 내지 않고 비우며, 계정이 그대로면 다른 글이나 칸이 바뀌어도 넣는다",
      async (t) => {
        const name = 'name="pw" type="password"';
        for (const [typed, status] of [
          ["document.querySelector('b').textContent='other@example.test'"],
          ["document.querySelector('b').textContent=''"],
          ["document.querySelector('u input').value='a'+this.value"],
          ["document.querySelector('u input').value=this.value.toUpperCase()"],
          // 비밀번호를 옆 칸에 글자로 보여 준다
          ["document.querySelector('u input').value=this.value", "submitted"],
          ["document.querySelector('i').textContent='입력 중'", "submitted"],
        ])
          for (const submit of ["다음", undefined]) {
            const s = await site(t, browser);
            s.html.set(
              "/",
              secondStep(
                `<b>${account}</b><i>안내</i><u><input aria-label=보기></u>`,
              ).replace(name, `${name} oninput="${typed}"`),
            );
            await s.page.goto(at("/"));
            const names = { password: "비밀번호", submit };
            const where = `${typed} ${submit}`;
            const filled = submit ? "submitted" : "filled";
            assert.equal(
              (await s.fill(names)).status,
              status ? filled : "page_changed",
              where,
            );
            if (status) continue;
            assert.equal(await s.page.inputValue("[name=pw]"), "", where);
            assert.deepEqual(s.posted(), [], where);
          }
      },
    );

    await t.test(
      "계정처럼 생긴 비밀번호를 옆 칸에 보여 주는 화면에서도 저장한 계정이면 낸다",
      async (t) => {
        for (const value of ["my@pass.word", "qwer**12"]) {
          const s = await site(t, browser);
          s.html.set(
            "/",
            secondStep(`<b>${account}</b><u><input></u>`).replace(
              'name="pw"',
              `name="pw" oninput="document.querySelector('u input').value=this.value"`,
            ),
          );
          await s.page.goto(at("/"));
          const names = { password: "비밀번호", submit: "다음" };
          const { status } = await s.fill(names, {
            values: { password: value },
          });
          assert.equal(status, "submitted", value);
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
      "아이디를 낸 뒤 사이트가 어떻게 옮기든 비밀번호를 넣고, 그 사이 누가 화면을 조작했으면 넣지 않는다",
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
          /** 비밀번호를 넣기 전에 하는 일이다. */
          then?: (
            page: Page,
            s: Awaited<ReturnType<typeof site>>,
          ) => Promise<unknown>;
          /** 끼워진 화면이 옮기는 횟수다. */
          inside?: number;
          /** 비밀번호를 묻는 화면의 주소다. */
          shown?: string;
          refused?: true | "page_changed";
        };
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
          "늦게 옮기는 중간 화면": {
            next: later("location.href='/pw'"),
            shown: "/pw",
          },
          "# 만 바뀜": {
            next: secondStep("") + later("location.hash='x'"),
            shown: "/next#x",
          },
          "서버가 주기로 탭을 정리함": {
            then: async (_, s) => assert.deepEqual(await s.trim(), ["old"]),
          },
          "계정을 확인한 바로 뒤에 누가 조작함": {
            then: async (_, s) => void (s.checked.then = s.acted),
            refused: "page_changed",
          },
          "누가 조작하고 같은 화면": {
            then: async (_, s) => s.acted(),
            refused: true,
          },
          "사이트가 되돌린 화면에서 누가 다른 계정을 고름": {
            next: `<script>if(!sessionStorage.n){sessionStorage.n=1;history.back()}</script>${secondStep("")}`,
            shown: "/",
            then: async (page, s) => {
              s.acted();
              await again(page);
            },
            refused: true,
          },
          "저장한 다른 아이디를 넣기만 함": {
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
          "비밀번호를 넣기만 하고 다시 넣음": {
            then: async (_, s) => {
              const { status } = await s.fill({ password: "비밀번호" });
              assert.equal(status, "filled");
            },
            refused: true,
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
          "비밀번호를 낸 뒤 같은 화면이 다시 물음": {
            next: secondStep("").replace(
              "<form",
              '<form onsubmit="event.preventDefault()"',
            ),
            then: async (_, s) => failed(s, "submitted"),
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
          "사람이 보안문자를 풀고 계정이 화면에 보임": {
            next: secondStep(account),
            then: async (_, s) => s.acted(),
          },
        };
        const check = async (name: string) => {
          const { first, next, then, inside, shown } = cases[name];
          const s = await site(t, browser);
          const asks = secondStep("") + (inside ? framed(inside) : "");
          s.html.set("/", first ?? firstStep);
          s.html.set("/next", next ?? asks);
          s.html.set("/pw", asks);
          await s.page.goto(at("/"));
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
        const all = Object.keys(cases);
        const work = async () => {
          for (let name = all.shift(); name; name = all.shift()) {
            const { refused } = cases[name];
            const { status } = await check(name);
            assert.equal(
              status,
              refused === true ? "other_account" : (refused ?? "submitted"),
              name,
            );
          }
        };
        await Promise.all([work(), work(), work(), work()]);
      },
    );

    await t.test(
      "아이디를 넣기만 하고 제출하지 않았거나, 제출한 뒤 누가 화면을 조작했거나, 다른 일이 넣은 아이디면 비밀번호를 넣지 않는다",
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
            s.acted();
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
      "사이트가 넣은 비밀번호를 다시 보이면 읽기의 답과 주소에서 가리고 화면 사진도 막지만, 저장한 아이디는 그대로 보인다",
      async (t) => {
        const s = await site(t, browser);
        s.html.set("/", form);
        s.html.set(
          "/done",
          `<title>${password}</title><p>계정 ${account} 의 비밀번호 ${password} 가 틀렸어요</p><button>로그인 ${password}</button>
          <input placeholder="${password}"><select aria-label="${password}"><option>${password}</option></select>`,
        );
        await s.page.goto(at("/"));
        await s.fill(whole);
        await s.page.waitForURL(at("/done"));
        const answer = JSON.stringify(await s.screen());
        assert.ok(answer.includes("가 틀렸어요"));
        assert.ok(answer.includes("[가린 값]"));
        assert.ok(!answer.includes(password), "비밀번호가 답에 담겼다");
        assert.ok(answer.includes(account), "아이디까지 가렸다");
        await assert.rejects(s.photo(), { code: "secret_visible" });

        const home = at(`/${account}/posts`);
        s.html.set(`/${account}/posts`, `<p>로그인한 계정 ${account}</p>`);
        await s.page.goto(home);
        const read = filledValues.mask(await s.read());
        assert.equal(read.url, home);
        assert.ok(read.text.includes(`로그인한 계정 ${account}`));
        await s.photo();

        await s.page.goto(at(`/done?pw=${password}`));
        const address = filledValues.mask({ url: s.page.url() }).url;
        assert.equal(address, at("/done?pw=hidden-value"));
      },
    );

    await t.test(
      "아이디가 비밀번호와 같은 값이면 아이디만 넣은 화면부터 비밀번호로 보고 가린다",
      async (t) => {
        const s = await site(t, browser);
        const same = "synthetic-same-7Q";
        s.html.set("/", firstStep);
        s.html.set("/next", secondStep(same));
        await s.page.goto(at("/"));
        const { status } = await s.fill(
          { username: "아이디", submit: "다음" },
          {
            account: same,
            values: { username: same },
            accountIsPassword: true,
          },
        );
        assert.equal(status, "submitted");
        await s.page.waitForURL(at("/next"));
        assert.ok(!JSON.stringify(await s.screen()).includes(same));
        await assert.rejects(s.photo(), { code: "secret_visible" });
      },
    );

    await t.test(
      "짧은 아이디는 그대로 넣고, 가릴 수 없는 짧은 비밀번호는 아이디와 같은 값이어도 넣지 않는다",
      async (t) => {
        for (const [username, secret, extra, status] of [
          ["id", password, {}, "submitted"],
          ["id", "abc", {}, "not_allowed_page"],
          ["abc", "abc", { accountIsPassword: true }, "not_allowed_page"],
        ] as [string, string, object, string][]) {
          const s = await site(t, browser);
          s.html.set("/", form);
          await s.page.goto(at("/"));
          const answer = await s.fill(whole, {
            account: username,
            values: { username, password: secret },
            ...extra,
          });
          assert.equal(answer.status, status);
          if (status === "submitted") await s.page.waitForURL(at("/done"));
          else {
            assert.deepEqual(s.posted(), []);
            assert.equal(await s.page.inputValue("[name=id]"), "");
          }
        }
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
