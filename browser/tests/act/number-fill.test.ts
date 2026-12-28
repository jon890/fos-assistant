// 저장한 계좌번호를 비서가 고른 칸에 넣고, 화면이 다시 보인 번호를 비서의 읽기와 사진에서 가리는지 본다
// (docs/features/memory/account-numbers/design.md 의 "칸에 넣기"). 서비스 프로세스와 Chromium 은 실제이고 사이트와 번호는 지어낸 것이다.

import assert from "node:assert/strict";
import { once } from "node:events";
import { createServer } from "node:https";
import type { AddressInfo } from "node:net";
import test, { type TestContext } from "node:test";
import { FilledValues } from "../../service/act/filled-values.ts";
import { validateFill } from "../../service/act/value-fill.ts";
import { certificate } from "../support/certificate.ts";
import { LiveBrowser, until } from "../support/live-browser.ts";
import { RULES } from "./dialog-desk.ts";
import { everywhere, left } from "./filled-screens.ts";

const NUMBER = "907361825452";
const SPLIT = "907-361-825452";
const HOST = "www.example.org";
const STYLE =
  "<style>input,button,select,textarea{display:block;width:300px;height:40px;margin:10px}</style>";
/** 숫자 사이에 붙임표를 넣는 칸이다. */
const HYPHENS =
  "const d=this.value.replace(/\\D/g,'');this.value=[d.slice(0,3),d.slice(3,6),d.slice(6)].filter(Boolean).join('-')";
const digits = (value: unknown) => JSON.stringify(value).replace(/\D/g, "");

function filled() {
  const values = new FilledValues();
  values.noteNumber(NUMBER);
  return values;
}

test("계좌번호는 칸 하나에 숫자 7자리부터 14자리만 받고, 제출 단추나 다른 값과 함께 오면 거절한다", () => {
  const field = {
    ref: "e1",
    kind: "input",
    label: "환불 계좌",
    secret: "account_number" as const,
  };
  const request = {
    tabId: "A",
    work: "7",
    site: "example.org",
    document: "1",
    fields: [field],
    values: { account_number: NUMBER },
  };
  validateFill("login", request);
  for (const number of ["1234567", "12345678901234"])
    validateFill("login", { ...request, values: { account_number: number } });
  const button = { ref: "e2", kind: "button", label: "신청" };
  for (const patch of [
    { values: { account_number: "123456" } },
    { values: { account_number: "123456789012345" } },
    { values: { account_number: SPLIT } },
    { values: {} },
    { values: { account_number: NUMBER, password: "x" } },
    { submit: button },
    { keep: button },
    { account: "tester" },
    { fields: [field, { ...field, ref: "e2" }] },
    { fields: [field, { ...button, secret: "password" }] },
  ])
    assert.throws(
      () => validateFill("login", { ...request, ...patch } as never),
      /invalid_login_request/,
      JSON.stringify(patch),
    );
  assert.throws(() => validateFill("tool", request), /invalid_login_request/);
});

test("화면이 붙임표나 빈칸, 점을 넣거나 다른 숫자에 이어 적은 계좌번호도 글과 주소, 문서 원문에서 가린다", () => {
  const values = filled();
  for (const shown of [
    NUMBER,
    SPLIT,
    "907 361 825452",
    "907\u00a0361\u00a0825452",
    "907.361.825452",
    "907 - 361 - 825452",
    "907–361–825452",
    "9 0 7 3 6 1 8 2 5 4 5 2",
  ]) {
    assert.equal(
      values.mask({ text: `환불 계좌 ${shown} 가 맞지 않아요` }).text,
      "환불 계좌 [가린 값] 가 맞지 않아요",
      shown,
    );
    assert.ok(values.shown(shown), shown);
    const html = Buffer.from(`<b>${shown}</b>`).toString("base64");
    assert.equal(
      Buffer.from(values.mask({ htmlBase64: html }).htmlBase64, "base64") + "",
      "<b>hidden-value</b>",
      shown,
    );
    const url = "https://a.test/done?no=" + encodeURIComponent(shown);
    assert.equal(
      values.mask({ url }).url,
      "https://a.test/done?no=hidden-value",
      shown,
    );
  }
  assert.equal(values.mask({ text: `088${NUMBER}` }).text, "088[가린 값]");
});

test("계좌번호가 아닌 번호와 금액, 날짜, 뒤 네 자리는 그대로 읽힌다", () => {
  const values = filled();
  const text =
    "주문 907361825453, 907-361-825, 금액 907,361원, 2026-12-28, 계좌 끝 5452, 010-1234-5678";
  assert.equal(values.mask({ text }).text, text);
  assert.equal(values.isNumber("907361825453"), false);
  assert.equal(values.isNumber(`메모 ${SPLIT}`), false);
  assert.equal(values.isNumber(` ${SPLIT} `), true);
});

test("숫자와 붙임표가 길게 이어진 글에서도 가리는 일이 멈추지 않는다", () => {
  const values = new FilledValues();
  values.noteNumber("1111111");
  for (const run of ["1-", "1 ", "-", "1", "9073-"]) {
    const started = performance.now();
    values.mask({ text: run.repeat(20_000) });
    assert.ok(performance.now() - started < 1_500, run);
  }
});

/** 신청서를 여는 실제 서비스다. 경로마다 보일 화면을 정한다. */
async function refunds(t: TestContext) {
  const pages = new Map<string, string>();
  const requests: string[] = [];
  const server = createServer(certificate(), (request, response) => {
    const { host } = request.headers;
    requests.push(`${request.method} ${host}${request.url}`);
    response.writeHead(200, { "content-type": "text/html; charset=utf-8" });
    response.end(
      "<!doctype html>" +
        STYLE +
        (pages.get(host!.split(":")[0] + request.url) ?? "<p>빈 화면</p>"),
    );
  }).listen(0, "127.0.0.1");
  await once(server, "listening");
  t.after(() => {
    server.closeAllConnections();
    server.close();
  });
  const { port } = server.address() as AddressInfo;
  const live = await LiveBrowser.start(
    [],
    [
      "--ignore-certificate-errors",
      "--no-proxy-server",
      `--host-resolver-rules=MAP *.example.org 127.0.0.1:${port}`,
    ],
  );
  t.after(() => live.stop());
  const call = (operation: string, more: object = {}) =>
    live.call(operation, { ...RULES, ...more }, { deadline: 10_000 });
  const read = () =>
    until(async () => {
      const { result } = await call("screen.read");
      return result?.page && result;
    });
  return {
    live,
    requests,
    read,
    open: async (html: string, path = "/refund", scheme = "https") => {
      pages.set(HOST + path, html);
      const moved = await call("screen.navigate", {
        url: `${scheme}://${HOST}${path}`,
      });
      assert.equal(moved.ok, true, JSON.stringify(moved));
    },
    page: (url: string, html: string) => pages.set(url, html),
    photo: () => call("screen.screenshot"),
    /** 비서가 이름으로 고른 칸에 지어낸 번호를 넣는다. */
    fill: async (label: string, work = "1") => {
      const { tabId, page } = await until(async () => {
        const seen = await read();
        return seen.page.elements.some((each) => each.label === label) && seen;
      });
      const { ref, kind } = page.elements.find((each) => each.label === label)!;
      return live.filled({
        tabId,
        work,
        site: "example.org",
        document: page.document,
        conversation: "101",
        fields: [{ ref, kind, label, secret: "account_number" }],
        values: { account_number: NUMBER },
      });
    },
    /** 칸에 지금 든 값이다. 비서에게는 가지 않는다. */
    value: async (selector: string) => {
      const { tabId } = await read();
      return live.evaluate(
        tabId,
        `document.querySelector(${JSON.stringify(selector)}).value`,
      );
    },
  };
}
type Row = {
  label: string;
  value?: string;
  value_present?: boolean;
  value_withheld?: boolean;
};

test(
  "신청서의 칸에 계좌번호를 넣고, 다시 보인 번호를 읽기와 사진에서 가린 채 오류 글과 채워졌는지는 알린다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 120_000 },
  async (t) => {
    const s = await refunds(t);
    await s.open(
      `<h1>환불 신청</h1><label>예금주<input name="holder"></label>
       <label>환불 계좌<input name="no" oninput="${HYPHENS};document.querySelector('p').textContent='입력한 계좌 '+this.value+' 는 은행을 고른 뒤 확인합니다'"></label><p></p>
       <button>신청</button>`,
    );
    // 처음에는 화면을 새로 연 뒤 넣고, 다른 칸이 비었다는 것을 알린다
    assert.deepEqual(await s.fill("환불 계좌"), {
      status: "filled",
      reopened: true,
    });
    assert.equal(await s.value("[name=no]"), SPLIT);
    const seen = await s.read();
    assert.ok(!digits(seen).includes(NUMBER), "번호가 답에 담겼다");
    assert.deepEqual(left(seen, SPLIT), []);
    assert.match(
      seen.page.text,
      /입력한 계좌 \[가린 값\] 는 은행을 고른 뒤 확인합니다/,
    );
    const rows = seen.page.elements as unknown as Row[];
    const field = rows.find(({ label }) => label === "환불 계좌")!;
    assert.equal(field.value, undefined);
    assert.equal(field.value_withheld, true);
    assert.equal(field.value_present, true);
    assert.equal((await s.photo()).code, "secret_visible");

    // 같은 일이 이어지면 다시 열지 않아 다른 칸이 남는다
    const { tabId } = seen;
    await s.live.evaluate(
      tabId,
      "document.querySelector('[name=holder]').value='홍길동'",
    );
    assert.deepEqual(await s.fill("환불 계좌"), { status: "filled" });
    assert.equal(await s.value("[name=holder]"), "홍길동");
    assert.equal(await s.value("[name=no]"), SPLIT);

    // 번호가 보이지 않는 화면은 찍는다
    await s.open("<p>신청을 마쳤어요. 계좌 끝자리 5452</p>", "/done");
    assert.equal((await s.photo()).ok, true);
    assert.match((await s.read()).page.text, /끝자리 5452/);

    // 화면의 어느 자리에 나눠 적어도 조각이 남지 않는다
    for (const before of ["", "가".repeat(74), "가".repeat(36)]) {
      await s.open(everywhere(SPLIT, before), "/all");
      const all = await s.read();
      assert.match(JSON.stringify(all), /가린 값/);
      assert.deepEqual(left(all, SPLIT), [], `앞에 ${before.length}자`);
    }
    assert.ok(!digits(s.live.output).includes(NUMBER), "번호가 로그에 남았다");
    assert.ok(
      s.requests.every((line) => line.startsWith("GET ")),
      "넣기만 했는데 보냈다",
    );
  },
);

test(
  "비밀 칸, 글 칸이 아닌 것, 번호를 나눠 받는 칸, 다른 호스트의 화면, 결제 화면에는 넣지 않고 까닭을 답한다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 180_000 },
  async (t) => {
    const s = await refunds(t);
    const inner = `<label>환불 계좌<input name="no"></label>`;
    s.page("www.example.org/inner", inner);
    s.page("pay.example.org/inner", inner);
    const frame = (host: string) =>
      `<p>신청</p><iframe src="https://${host}/inner" width="500" height="200"></iframe>`;
    const input = (more: string) =>
      `<label>환불 계좌<input name="no" ${more}></label>`;
    const cases: [name: string, html: string, status: string][] = [
      ["비밀번호 칸", input('type="password"'), "not_allowed_field"],
      [
        "인증번호 칸",
        input('autocomplete="one-time-code"'),
        "not_allowed_field",
      ],
      [
        "글자를 점으로 가리는 칸",
        input('style="-webkit-text-security:disc"'),
        "not_allowed_field",
      ],
      ["읽기 전용 칸", input("readonly"), "not_allowed_field"],
      [
        "여러 줄 칸",
        '<label>환불 계좌<textarea name="no"></textarea></label>',
        "not_allowed_field",
      ],
      [
        "번호를 세 칸으로 나눠 받는 화면",
        `${input('maxlength="4"')}<input aria-label="둘째" maxlength="4"><input aria-label="셋째" maxlength="6">`,
        "does_not_fit",
      ],
      [
        "넣은 숫자를 버리는 칸",
        input('oninput="this.value=this.value.slice(0,6)"'),
        "does_not_fit",
      ],
      [
        "다른 호스트의 끼워진 화면",
        frame("pay.example.org"),
        "not_allowed_page",
      ],
      [
        "결제 화면",
        `<h1>결제하기</h1><p>총 12,000원</p>${input("")}<button>결제하기</button>`,
        "not_allowed_page",
      ],
      ["같은 호스트의 끼워진 화면", frame(HOST), "filled"],
      ["숫자 칸", input('type="number"'), "filled"],
      ["전화 자판을 여는 칸", input('type="tel"'), "filled"],
    ];
    for (const [at, [name, html, status]] of cases.entries()) {
      await s.open(html, `/case${at}`);
      const answer = await s.fill("환불 계좌", String(at + 1));
      assert.equal(answer.status, status, name);
      if (status !== "filled" && !html.includes("iframe"))
        assert.equal(await s.value("[name=no]"), "", name);
    }
  },
);
