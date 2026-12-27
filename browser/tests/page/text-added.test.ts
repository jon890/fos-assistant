// 더보기로 늘어난 목록에서 새로 생긴 줄만 빠짐없이 주는지, 견줄 수 없는 화면이면 전체와 까닭을 주는지 확인한다.
// TEST_CHROMIUM 이 없으면 Chromium 을 쓰는 검사를 건너뛴다.

import assert from "node:assert/strict";
import { test } from "node:test";
import { filledValues } from "../../service/act/filled-values.ts";
import { limits } from "../../service/page/read-values.ts";
import { type TextPage, TextPages } from "../../service/page/text-pages.ts";
import { desk, RULES } from "../act/dialog-desk.ts";
import { usageHistory } from "../act/usage-history.ts";

const executablePath = process.env.TEST_CHROMIUM;
const URL_NOW = "https://usage.example.org/history";
const page = (text: string, more: Partial<TextPage> = {}): TextPage => ({
  text,
  text_truncated: false,
  url: URL_NOW,
  document: "1",
  ...more,
});
const rows = (count: number, from = 1) =>
  Array.from(
    { length: count },
    (_, index) => `가게 ${from + index} ${(from + index) * 100}원`,
  );
/** 위에는 남은 시간, 아래에는 더보기와 안내 글이 있는 내역이다. */
const history = (list: string[], clock = "10:00") =>
  [
    "이용 내역",
    `로그인 연장 ${clock}`,
    ...list,
    "이어지는 내역 더보기",
    "안내 글",
  ].join("\n");
const wide = (count: number, from = 1) =>
  rows(count, from).map((row) => row + "가".repeat(90));

function read(
  pages: TextPages,
  text: string,
  since?: string,
  more: Partial<TextPage> = {},
  tab = "T1",
) {
  const now = page(text, more);
  if (since) pages.since(tab, now, since);
  else pages.split(tab, now);
  return now;
}
/** 앞 화면을 읽은 뒤 그 번호로 다음 화면을 읽는다. */
function after(before: string, now: string, more: Partial<TextPage> = {}) {
  const pages = new TextPages(() => 0);
  return read(pages, now, read(pages, before).text_id, more);
}
const added = (now: TextPage) =>
  now.text_added!.flatMap((part) => part.text.split("\n"));
const shops = (text: string) =>
  [...text.matchAll(/가게 (\d+)/g)].map((each) => Number(each[1]));
const upTo = (count: number) =>
  Array.from({ length: count }, (_, index) => index + 1);
function whole(now: TextPage, text: string, reason: string, name?: string) {
  assert.deepEqual(now.text_whole, { reason }, name);
  assert.equal(now.text_added, undefined, name);
  assert.ok(now.text && text.startsWith(now.text), name);
}

test("더보기를 24번 눌러 500건을 읽으면 빠지거나 겹친 줄이 없고 받은 글이 짧다", () => {
  const pages = new TextPages(() => 0);
  const first = read(pages, history(wide(20)));
  let id = first.text_id;
  const found = shops(first.text);
  for (let turn = 1; turn <= 24; turn++) {
    const text = history(wide(20 + turn * 20), `09:${59 - turn}`);
    const now = read(pages, text, id);
    assert.equal(now.text, "");
    assert.equal(now.text_truncated, false);
    assert.equal(now.text_gone?.length, 1, "남은 시간의 앞 글만 사라진다");
    const size = JSON.stringify([now.text_added, now.text_gone]).length;
    assert.ok(size < 3000, `${turn}번째 ${size}자`);
    found.push(...shops(added(now).join("\n")));
    assert.notEqual(now.text_id, id);
    id = now.text_id;
  }
  assert.deepEqual(found, upTo(500));
});

test("늘어난 줄은 앞뒤의 이미 준 두 줄과 함께 주고, 바뀐 줄이 없으면 빈 배열을 준다", () => {
  const now = after(history(rows(40)), history(rows(60)));
  assert.deepEqual(now.text_added, [
    {
      before: "가게 39 3900원\n가게 40 4000원",
      text: rows(20, 41).join("\n"),
      after: "이어지는 내역 더보기\n안내 글",
    },
  ]);
  assert.equal(now.text_gone, undefined);
  const same = after(history(rows(40)), history(rows(40)));
  assert.deepEqual(same.text_added, []);
  assert.equal(same.text_whole, undefined);
  // 문단마다 빈 줄이 끼는 화면에서도 앞뒤 줄은 글이 있는 줄이다
  const spaced = after(rows(3).join("\n\n"), rows(4).join("\n\n"));
  assert.deepEqual(spaced.text_added, [
    { before: rows(2, 2).join("\n"), text: rows(1, 4)[0], after: "" },
  ]);
});

test("값이 바뀐 줄은 새 줄과 사라진 줄을 함께 준다", () => {
  const now = after(
    history(rows(40)),
    history(rows(40)).replace("가게 7 700원", "가게 7 취소"),
  );
  assert.deepEqual(added(now), ["가게 7 취소"]);
  assert.deepEqual(now.text_gone, ["가게 7 700원"]);
});

test("몇 줄만 지워지면 지워진 줄을 알리고 새 줄은 비어 있다", () => {
  const list = rows(40);
  const now = after(history(list), history(list.toSpliced(10, 3)));
  assert.deepEqual(now.text_added, []);
  assert.deepEqual(now.text_gone, list.slice(10, 13));
});

test("필터로 바뀐 목록과 보이는 줄만 남기는 목록은 화면 전체를 준다", () => {
  const list = rows(200);
  for (const [name, next] of Object.entries({
    필터: list.filter((_, index) => index % 3 === 0),
    "보이는 줄만 남김": rows(200, 21),
    "정렬을 뒤집음": list.toReversed(),
  }))
    whole(after(history(list), history(next)), history(next), "changed", name);
  // 줄 수가 적어도 앞 글의 1% 와 200자를 모두 넘게 사라지면 다른 목록이다
  const long = ["가".repeat(150), "나".repeat(150), ...rows(20)];
  whole(after(history(long), history(rows(20))), history(rows(20)), "changed");
});

test("오래된 번호, 밀려난 번호, 모르는 번호는 화면 전체를 주고, 쓰는 번호는 연장된다", () => {
  let now = 0;
  const pages = new TextPages(() => now);
  const text = history(rows(20));
  whole(read(pages, text, "0a1b2c3d"), text, "expired", "모르는 번호");
  const old = read(pages, text).text_id;
  const used = read(pages, text).text_id;
  for (let turn = 0; turn < 3; turn++) {
    now += 9 * 60_000;
    assert.deepEqual(read(pages, text, used).text_added, [], `${turn}번째`);
  }
  whole(read(pages, text, old), text, "expired", "오래된 번호");
  const pushed = read(pages, text).text_id;
  for (let turn = 0; turn < 8; turn++) read(pages, text);
  whole(read(pages, text, pushed), text, "expired", "밀려난 번호");
});

test("새로 고침, 다른 창, 결제와 인증 화면이면 화면 전체를 준다", () => {
  const text = history(rows(20));
  const next = history(rows(40));
  const cases: [string, Partial<TextPage>, Partial<TextPage>, string?][] = [
    ["새로 고침", {}, { document: "2" }],
    ["다른 창", {}, {}, "T2"],
    ["결제 화면이 됐다", {}, { payment_screen: true }],
    ["인증 화면이 됐다", {}, { authentication_required: true }],
    ["결제 화면이 아니게 됐다", { payment_screen: true }, {}],
    ["결제 화면 그대로다", { payment_screen: true }, { payment_screen: true }],
    [
      "인증 화면 그대로다",
      { authentication_required: true },
      { authentication_required: true },
    ],
  ];
  for (const [name, before, now, tab] of cases) {
    const pages = new TextPages(() => 0);
    const id = read(pages, text, undefined, before).text_id;
    whole(read(pages, next, id, now, tab), next, "screen", name);
  }
});

test("주소만 바뀌고 문서가 같으면 새 줄만 준다", () => {
  const now = after(history(rows(20)), history(rows(40)), {
    url: URL_NOW + "?page=2",
  });
  assert.deepEqual(added(now), rows(20, 21));
});

test("2만 자를 넘는 화면은 읽지 않은 줄이 다음 읽기에 빠짐없이 나온다", () => {
  const pages = new TextPages(() => 0);
  let now = read(pages, history(wide(500)));
  assert.equal(now.text_truncated, true);
  const found = shops(now.text);
  // 다 읽지 않고 더보기를 눌렀다
  let turns = 0;
  do {
    now = read(pages, history(wide(700)), now.text_id);
    const size = now.text_added!.reduce(
      (sum, part) =>
        sum + part.before.length + part.text.length + part.after.length,
      0,
    );
    assert.ok(size <= limits.MAX_TEXT);
    found.push(...shops(added(now).join("\n")));
    turns++;
  } while (now.text_truncated);
  assert.ok(turns > 1);
  assert.deepEqual(found, upTo(700));
  assert.deepEqual(added(now).slice(-2), ["이어지는 내역 더보기", "안내 글"]);
});

test("곳곳에 끼어든 줄이 많아도 앞뒤 줄까지 더해 2만 자 안에서 나눠 준다", () => {
  const pages = new TextPages(() => 0);
  const old = Array.from(
    { length: 300 },
    (_, n) => `줄 ${n} ${"가".repeat(50)}`,
  );
  const next = old.flatMap((line, n) => [line, `끼운 ${n}`]);
  let now = read(pages, old.join("\n"));
  const found: string[] = [];
  do {
    now = read(pages, next.join("\n"), now.text_id);
    if (now.text_whole) assert.fail("늘기만 한 화면이다");
    assert.ok(JSON.stringify(now.text_added).length < limits.MAX_TEXT * 1.5);
    found.push(...added(now));
  } while (now.text_truncated);
  // 첫 글이 2만 자를 넘지 않아 끼운 줄만 온다
  assert.deepEqual(
    found,
    old.map((_, n) => `끼운 ${n}`),
  );
});

test("같은 줄이 되풀이되는 목록에 끼어든 상품을 앞뒤 줄로 알아볼 수 있다", () => {
  const item = (name: string) => [name, "무료배송", "내일 도착"];
  const names = ["사과", "배", "귤", "감"];
  const old = names.flatMap(item);
  const now = after(
    old.join("\n"),
    old.toSpliced(6, 0, ...item("포도")).join("\n"),
  );
  assert.equal(now.text_added!.length, 1);
  const [{ before, text, after: next }] = now.text_added!;
  const near = [before, text, next].join("\n");
  assert.ok(near.includes(item("포도").join("\n")), near);
  assert.equal(text.split("\n").length, 3);
});

test("무작위로 끼우고 지워도 앞의 줄에서 사라진 줄을 빼고 새 줄을 더하면 화면과 같다", () => {
  let seed = 7;
  const random = (max: number) => {
    seed = (seed * 1_103_515_245 + 12_345) % 2 ** 31;
    return Math.floor((seed / 2 ** 31) * max);
  };
  for (let round = 0; round < 500; round++) {
    // 짝수 번에는 모든 줄이 다르고, 홀수 번에는 같은 줄이 되풀이된다
    const unique = round % 2 === 0;
    let made = 0;
    const line = () => (unique ? `줄 ${made++}` : `줄 ${random(4)}`);
    const old = Array.from({ length: random(40) + 1 }, line);
    const next = [...old];
    for (let left = random(6); left > 0 && next.length > 1; left--)
      next.splice(random(next.length), 1);
    for (let left = random(12); left > 0; left--)
      next.splice(random(next.length + 1), 0, line());
    const now = after(old.join("\n"), next.join("\n"));
    assert.equal(now.text_whole, undefined);
    const gone = now.text_gone ?? [];
    const rest = [...old];
    for (const each of gone) rest.splice(rest.indexOf(each), 1);
    assert.deepEqual(
      [...rest, ...added(now)].toSorted(),
      next.toSorted(),
      `${round}번째`,
    );
    if (unique)
      assert.deepEqual(
        next.filter((each) => !added(now).includes(each)),
        rest,
        "남은 줄의 차례도 같다",
      );
  }
});

test("3천 줄이 늘거나 만 줄이 통째로 달라도 금방 끝난다", () => {
  const start = performance.now();
  const grown = after(
    history(rows(100)),
    history(rows(3100)).replace("가게 3 300원", "가게 3 취소"),
  );
  assert.ok(grown.text_added!.length);
  whole(
    after(rows(10_000).join("\n"), rows(10_000, 20_000).join("\n")),
    rows(10_000, 20_000).join("\n"),
    "changed",
  );
  const spent = performance.now() - start;
  assert.ok(spent < 1000, `${Math.round(spent)}ms`);
});

test("이어 읽기로 받은 글은 다시 주지 않고, 중간에서 잘린 줄은 다시 준다", () => {
  const pages = new TextPages(() => 0);
  const text = history(wide(300));
  const first = read(pages, text);
  const rest = page(text);
  pages.split("T1", rest, first.text_next);
  assert.equal(rest.text_id, first.text_id, "같은 글을 이어 준 것이다");
  assert.equal(rest.text_next, undefined);
  assert.deepEqual(read(pages, text, first.text_id).text_added, []);

  // 앞 절반 안에 줄 끝이 없으면 긴 줄의 가운데에서 자른다
  const long = "나".repeat(18_000);
  const cut = ["가".repeat(5_000), long, "끝"].join("\n");
  const part = read(pages, cut);
  const next = page(cut);
  pages.split("T1", next, part.text_next);
  assert.equal(part.text + next.text, cut);
  assert.deepEqual(added(read(pages, cut, part.text_id)), [long]);
});

test("한 줄이 2만 자를 넘으면 화면 전체를 주고 이어 읽을 위치를 준다", () => {
  const text = "가".repeat(limits.MAX_TEXT + 1);
  const now = after(text, text);
  whole(now, text, "changed");
  assert.match(now.text_next!, new RegExp(`^${now.text_id}-`));
});

test("전체 상한에서 잘린 화면은 남은 새 줄이 없어도 잘렸다고 알린다", () => {
  const text = history(rows(20));
  const now = after(text, text, { text_truncated: true });
  assert.deepEqual(now.text_added, []);
  assert.equal(now.text_truncated, true);
});

test("맡긴 구매의 확인 읽기가 끼어도 앞 번호가 남는다", () => {
  const pages = new TextPages(() => 0);
  let id = read(pages, history(rows(20))).text_id;
  for (let turn = 1; turn <= 10; turn++) {
    const text = history(rows(20 + turn * 20));
    // 버리는 앞 읽기도 같은 번호를 받는다. 그 답의 번호는 비서에게 가지 않는다
    read(pages, text, id);
    const now = read(pages, text, id);
    assert.deepEqual(added(now), rows(20, 1 + turn * 20));
    // 비서가 부르지 않은 읽기가 더 끼어도 남는다
    for (let more = 0; more < 6; more++) read(pages, text);
    id = now.text_id;
  }
});

test("이미 준 링크에만 표시가 붙고 단추와 입력 칸, 단추로 쓰는 링크, 끼워진 화면의 링크에는 붙지 않는다", () => {
  const link = (label: string, href?: string, more = {}) => ({
    kind: "link",
    label,
    ...(href ? { href } : {}),
    ...more,
  });
  const elements = () => [
    link("가게 1", "https://usage.example.org/1"),
    { kind: "button", label: "더보기" },
    { kind: "input", label: "검색" },
    { kind: "select", label: "기간" },
    link("더보기"),
    link("위로", URL_NOW + "#top"),
    link("펼치기", "https://usage.example.org/more", { expanded: "false" }),
    // 끼워진 화면의 더보기다. 주소가 그 화면의 문서를 가리키지만 최상위 주소와는 다르다
    link("더보기", "https://usage.example.org/frame#", { ref: "f12e3" }),
  ];
  const pages = new TextPages(() => 0);
  const text = history(rows(1));
  const first = read(pages, text, undefined, { elements: elements() });
  assert.ok(first.elements!.every((row) => row.seen === undefined));
  const same = link("가게 1", "https://usage.example.org/other");
  const next = {
    elements: [...elements(), same, link("가게 2", same.href)],
  };
  const now = read(pages, text, first.text_id, next);
  assert.deepEqual(
    now.elements!.map((row) => row.seen === true),
    [true, ...Array(9).fill(false)],
    "이름이 같고 주소가 다르거나, 주소가 같고 이름이 다르면 다른 링크다",
  );
  const again = read(pages, text, now.text_id, {
    elements: [same, ...elements()],
  });
  assert.deepEqual(
    again.elements!.map((row) => row.seen === true),
    [true, true, ...Array(7).fill(false)],
  );
  const other = read(pages, text, again.text_id, {
    document: "2",
    elements: elements(),
  });
  assert.ok(
    other.elements!.every((row) => row.seen === undefined),
    "전체를 줄 때는 링크도 모두 준다",
  );
});

test("넣은 비밀번호와 글자가 겹치는 번호는 만들지 않고, 까닭은 가리지 않는다", () => {
  // 이 파일의 다른 테스트가 만드는 글에는 없는 값이다
  for (let first = 0; first < 8; first++)
    filledValues.note(first.toString(16).repeat(4));
  filledValues.note("changed");
  const list = history(rows(200));
  for (let turn = 0; turn < 2000; turn++)
    assert.doesNotMatch(
      read(new TextPages(() => 0), "글").text_id!,
      /([0-7])\1{3}/,
    );
  const now = after(list, history(rows(5)));
  assert.deepEqual(filledValues.mask(now).text_whole, { reason: "changed" });
});

test(
  "실제 서비스에서 500건을 끝까지 펼치는 동안 답 하나의 길이가 펼친 건수를 따라 커지지 않는다",
  { skip: !executablePath, timeout: 120_000 },
  async (t) => {
    const { live, go, read: look, act } = await desk(t);
    live.pages.set(
      "/history",
      usageHistory({ clock: true, ticker: 300, memo: true }),
    );
    await go("history");
    let answer = (await look()).answer;
    const now = () => answer.result!.page as unknown as TextPage;
    const found = shops(now().text);
    const sizes: number[] = [];
    for (let turn = 1; turn <= 24; turn++) {
      const pressed = (await act(answer, ["더보기"])).answer;
      assert.equal(pressed.ok, true, JSON.stringify(pressed));
      assert.equal(pressed.result!.done, 1, JSON.stringify(pressed));
      answer = (await look({ ...RULES, textSince: now().text_id })).answer;
      assert.equal(now().text_whole, undefined);
      assert.equal(now().text_truncated, false);
      found.push(...shops(added(now()).join("\n")));
      // Control Plane 이 비서에게 줄 만큼만 센다. 이미 준 링크는 뺀다
      const { text_added, text_gone, elements } = now();
      const given = answer
        .result!.page.elements.filter((_, at) => !elements![at].seen)
        .map(({ ref, kind, label }) => ({ ref, kind, label }));
      sizes.push(JSON.stringify([text_added, text_gone, given]).length);
    }
    assert.deepEqual(found, upTo(500));
    t.diagnostic(`답의 길이: ${sizes.join(", ")}`);
    // 요소가 상한(150개)에 닿은 뒤로는 늘지 않는다
    assert.ok(Math.max(...sizes.slice(5)) <= sizes[4] * 1.2, sizes.join(", "));
    for (const wrong of [
      { textSince: "0a1b2c3" },
      { textSince: "0a1b2c3d-19990" },
      { textSince: 3 },
      { textSince: null },
      { textSince: "0a1b2c3d", textFrom: "0a1b2c3d-19990" },
      { textSince: "0a1b2c3d", find: "더보기" },
    ])
      assert.equal(
        (await look({ ...RULES, ...wrong })).answer.ok,
        false,
        JSON.stringify(wrong),
      );
  },
);
