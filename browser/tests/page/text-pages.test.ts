// 잘린 화면 글을 이어 읽을 때 줄이 빠지거나 겹치지 않는지, 화면이 달라졌으면 그 사실을 알리는지 확인한다.
// TEST_CHROMIUM 이 없으면 Chromium 을 쓰는 검사를 건너뛴다.

import assert from "node:assert/strict";
import { test } from "node:test";
import { chromium } from "playwright-core";
import { limits, MAX_WHOLE_TEXT } from "../../service/page/read-values.ts";
import { readScreen } from "../../service/page/screenshot.ts";
import { type TextPage, TextPages } from "../../service/page/text-pages.ts";
import { RULES } from "../act/dialog-desk.ts";
import { LiveBrowser, SHOP } from "../support/live-browser.ts";
import { usageHistory } from "../act/usage-history.ts";

const executablePath = process.env.TEST_CHROMIUM;
const lines = (count: number, top = "남은 시간 10:00") =>
  [
    top,
    ...Array.from(
      { length: count },
      (_, index) => `${index + 1}번 승인 ${"가".repeat(90)}`,
    ),
  ].join("\n");
const page = (text: string, more: Partial<TextPage> = {}): TextPage => ({
  text,
  text_truncated: false,
  url: "https://usage.example.org/history",
  document: "1",
  ...more,
});

/** 처음부터 끝까지 이어 읽는다. between 은 읽기 사이에 새로 읽은 화면이다. */
function readAll(pages: TextPages, now: () => TextPage) {
  const parts: TextPage[] = [];
  let place: string | undefined;
  do {
    const read = now();
    pages.split("T1", read, place);
    assert.ok(read.text.length <= limits.MAX_TEXT);
    parts.push(read);
    place = read.text_next;
  } while (place);
  return parts;
}

test("읽기 사이에 남은 시간의 글자 수가 바뀌어도 줄이 빠지거나 겹치지 않는다", () => {
  let turn = 0;
  const parts = readAll(new TextPages(() => 0), () =>
    page(lines(500, `남은 시간 ${10 ** (9 - turn++)}초`)),
  );
  assert.equal(parts.length, 3);
  assert.equal(
    parts.map((part) => part.text).join(""),
    lines(500, `남은 시간 ${10 ** 9}초`),
  );
  assert.deepEqual(
    parts.map((part) => part.text_truncated),
    [true, true, false],
  );
  assert.ok(parts.every((part) => !part.text_restarted));
  assert.deepEqual(
    parts.map((part) => part.text_changed),
    [undefined, true, true],
    "바뀐 줄이 있으면 이어 주더라도 알린다",
  );
});

test("줄 바꿈이 없는 긴 글도 글자 쌍을 가르지 않고 이어 준다", () => {
  const text = "가" + "😀".repeat(25_000);
  const parts = readAll(new TextPages(() => 0), () => page(text));
  assert.equal(parts.map((part) => part.text).join(""), text);
  assert.ok(parts.every((part) => part.text.isWellFormed()));
});

test("나눈 자리의 바로 앞과 뒤 글을 함께 준다", () => {
  const text = "가" + "😀".repeat(15_000) + "010-1234-5678";
  const parts = readAll(new TextPages(() => 0), () => page(text));
  assert.equal(parts.length, 2);
  const [first, last] = parts;
  assert.equal(first.text_before, undefined);
  assert.ok(last.text.startsWith(first.text_after!));
  assert.ok(first.text.endsWith(last.text_before!.slice(1)));
  assert.equal(last.text_after, undefined);
  assert.ok(parts.every((part) => (part.text_before ?? "").isWellFormed()));
  const short = page("짧은 글");
  new TextPages(() => 0).split("T1", short);
  assert.ok(!("text_before" in short) && !("text_after" in short));
});

test("상한 안의 글은 읽기 번호만 붙여 그대로 주고 다음 위치를 주지 않으며, 전체 상한을 넘은 글은 끝까지 이어도 잘렸다고 알린다", () => {
  const pages = new TextPages(() => 0);
  const short = page("짧은 글");
  pages.split("T1", short);
  const { text_id: id, ...rest } = short;
  assert.match(id!, /^[0-9a-f]{8}$/);
  assert.deepEqual(rest, page("짧은 글"));
  const last = readAll(pages, () =>
    page(lines(500), { text_truncated: true }),
  ).at(-1)!;
  assert.equal(last.text_truncated, true);
  assert.equal(last.text_next, undefined);
});

test("화면이 달라졌거나 위치를 모르면 이어 붙이지 않고 처음부터 준 것을 알린다", () => {
  let now = 0;
  const cases: [string, TextPage, string?][] = [
    ["목록이 늘었다", page(lines(520))],
    ["조회 조건이 달라졌다", page(lines(500).replaceAll("가", "나"))],
    [
      "500건 가운데 10건이 취소됐다",
      page(lines(500).replace(/^(\d*[05]0번) 승인/gm, "$1 취소")),
    ],
    ["다른 문서다", page(lines(500), { document: "2" })],
    ["다른 주소다", page(lines(500), { url: "https://usage.example.org/x" })],
    ["결제 화면이 됐다", page(lines(500), { payment_screen: true })],
    ["인증 화면이 됐다", page(lines(500), { authentication_required: true })],
    ["짧은 화면이 됐다", page("로그인이 필요하다")],
    ["다른 창이다", page(lines(500)), "T2"],
  ];
  for (const [name, next, tab = "T1"] of cases) {
    const pages = new TextPages(() => now);
    const first = page(lines(500));
    pages.split("T1", first);
    const whole = next.text;
    pages.split(tab, next, first.text_next);
    assert.equal(next.text_restarted, true, name);
    assert.ok(whole.startsWith(next.text), name);
  }
  const pages = new TextPages(() => now);
  const first = page(lines(500));
  pages.split("T1", first);
  now = 11 * 60_000;
  const late = page(lines(500));
  pages.split("T1", late, first.text_next);
  assert.equal(late.text_restarted, true, "오래된 사본");
});

test("한 건만 바뀌면 이어 주고 바뀌었다고 알리며, 그대로면 알리지 않는다", () => {
  const pages = new TextPages(() => 0);
  const first = page(lines(500));
  pages.split("T1", first);
  const same = page(lines(500));
  pages.split("T1", same, first.text_next);
  assert.equal(same.text_changed, undefined);
  const one = page(lines(500).replace("499번 승인", "499번 취소"));
  pages.split("T1", one, first.text_next);
  assert.equal(one.text_changed, true);
  assert.equal(one.text_restarted, undefined);
  assert.equal(one.text, same.text);
});

test("이어 읽을 때마다 버리는 읽기가 끼어도 돌려준 읽기의 글을 끝까지 이어 준다", () => {
  const pages = new TextPages(() => 0);
  const parts: TextPage[] = [];
  let place: string | undefined;
  do {
    // 맡긴 구매의 앞 읽기다. 끼워진 화면의 글이 더 있어 돌려준 글과 다르다
    pages.split("T1", page(lines(1_500) + "\n" + lines(100)), place);
    const read = page(lines(1_500));
    pages.split("T1", read, place);
    assert.equal(read.text_restarted, undefined);
    parts.push(read);
    place = read.text_next;
  } while (place);
  assert.ok(parts.length > 4);
  assert.equal(parts.map((part) => part.text).join(""), lines(1_500));
});

test("읽기 사이에 다른 읽기가 끼어도 앞 위치에서 이어 준다", () => {
  const pages = new TextPages(() => 0);
  const first = page(lines(500));
  pages.split("T1", first);
  pages.split("T1", page(lines(500, "남은 시간 09:58")));
  const second = page(lines(500, "남은 시간 09:57"));
  pages.split("T1", second, first.text_next);
  assert.equal(second.text_restarted, undefined);
  assert.ok(lines(500).startsWith(first.text + second.text));
});

test(
  "실제 서비스에서 500건을 이어 읽으면 모든 줄이 차례대로 한 번씩 온다",
  { skip: !executablePath, timeout: 60_000 },
  async (t) => {
    const live = await LiveBrowser.start();
    t.after(() => live.stop());
    live.pages.set(
      "/history",
      usageHistory({ clock: true, ticker: 300, shown: 500, memo: true }),
    );
    await live.call("screen.navigate", {
      url: SHOP + "history",
      ownedSites: [],
      excludedTabIds: [],
    });
    const texts: string[] = [];
    let textFrom: string | undefined;
    do {
      const answer = await live.call("screen.read", {
        ...RULES,
        ...(textFrom ? { textFrom } : {}),
      });
      const read = answer.result!.page as unknown as TextPage;
      assert.equal(read.text_restarted, undefined);
      assert.ok(read.text.length <= limits.MAX_TEXT);
      texts.push(read.text);
      textFrom = read.text_next;
      assert.equal(read.text_truncated, textFrom !== undefined);
    } while (textFrom);
    assert.ok(texts.length > 1);
    const found = [...texts.join("").matchAll(/지어낸 가게 (\d+)/g)];
    assert.deepEqual(
      found.map((each) => Number(each[1])),
      Array.from({ length: 500 }, (_, index) => index + 1),
    );
    const refused = await live.call("screen.read", {
      ...RULES,
      textFrom: "19990",
    });
    assert.equal(refused.ok, false, "모양이 다른 위치는 받지 않는다");
  },
);

test(
  "끼워진 화면의 글도 이어 읽고, 결제와 로그인 화면의 가림은 이어 읽어도 같다",
  { skip: !executablePath, timeout: 60_000 },
  async (t) => {
    const browser = await chromium.launch({
      executablePath,
      args: ["--no-sandbox", "--disable-dev-shm-usage"],
    });
    t.after(() => browser.close());
    const context = await browser.newContext();
    const list = (name: string) =>
      Array.from(
        { length: 300 },
        (_, index) => `<p>${name} ${index + 1}번 ${"가".repeat(80)}</p>`,
      ).join("");
    const bodies: Record<string, string> = {
      "/framed": `<h1>내역</h1>${list("바깥")}<iframe src="/inner" width="600" height="400"></iframe>`,
      "/inner": list("안쪽"),
      "/pay": `<h1>주문서</h1>${list("상품")}<p>결제 금액 1,000원</p><input aria-label="카드번호" value="4000123412341234"><button>결제하기</button>`,
      "/login": `<h1>로그인</h1>${list("약관")}<form><input aria-label="아이디" value="secret-id"><input type="password" value="secret-pw"><button>로그인</button></form>`,
    };
    await context.route("**/*", (route) =>
      route.fulfill({
        contentType: "text/html; charset=utf-8",
        body: `<!doctype html><meta charset="utf-8">${bodies[new URL(route.request().url()).pathname] ?? ""}`,
      }),
    );
    const tab = await context.newPage();
    const session = await context.newCDPSession(tab);
    await session.send("Page.enable");
    const rules = { ownedSites: [] };
    const whole = async (path: string) => {
      const url = "https://usage.example.org" + path;
      await tab.goto(url);
      const pages = new TextPages(() => 0);
      const read = async (split: boolean, place?: string) => {
        const result = await readScreen(
          tab,
          session,
          url,
          rules,
          null,
          new AbortController().signal,
          false,
          undefined,
          split ? MAX_WHOLE_TEXT : undefined,
        );
        const value = (result as unknown as { page: TextPage }).page;
        if (split) pages.split("T1", value, place);
        return value as TextPage & { elements: unknown[] };
      };
      const plain = await read(false);
      const parts = [await read(true)];
      while (parts.at(-1)!.text_next)
        parts.push(await read(true, parts.at(-1)!.text_next));
      assert.ok(parts.length > 1, path);
      for (const part of parts) {
        assert.equal(part.text_restarted, undefined, path);
        // 글 밖의 판정과 요소, 가린 값은 이어 읽기 전과 같다
        const rest = ({
          text: _text,
          text_truncated: _cut,
          text_next: _next,
          text_id: _id,
          text_before: _before,
          text_after: _after,
          ...others
        }: TextPage) => others;
        assert.deepEqual(rest(part), rest(plain), path);
      }
      return { parts, text: parts.map((part) => part.text).join("") };
    };
    const framed = await whole("/framed");
    for (const name of ["바깥", "안쪽"])
      assert.deepEqual(
        [...framed.text.matchAll(new RegExp(`${name} (\\d+)번`, "g"))].map(
          (each) => Number(each[1]),
        ),
        Array.from({ length: 300 }, (_, index) => index + 1),
      );
    const pay = await whole("/pay");
    assert.ok(pay.parts.every((part) => part.payment_screen === true));
    assert.doesNotMatch(JSON.stringify(pay.parts), /4000123412341234/);
    const login = await whole("/login");
    assert.doesNotMatch(JSON.stringify(login.parts), /secret-pw/);
  },
);
