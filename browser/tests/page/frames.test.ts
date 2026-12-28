// 같은 등록 도메인의 끼워진 화면을 최상위 화면과 함께 읽고, 그 번호로 누르고 글자를 넣는지 실제 Chromium 으로 확인한다.
// TEST_CHROMIUM 이 없으면 Chromium 을 쓰는 검사를 건너뛴다.

import assert from "node:assert/strict";
import { test } from "node:test";
import { chromium, selectors } from "playwright-core";
import { playwrightDriver, runAct } from "../../service/act/acts.ts";
import {
  type FrameFacts,
  frameNumber,
  frameRef,
} from "../../service/page/frames.ts";
import { selectorEngine } from "../../service/page/page-read.ts";
import { readScreen } from "../../service/page/screenshot.ts";
import type { SiteRules } from "../../service/server/sites.ts";
import { screenRows } from "../../service/act/targets.ts";
import { desk, RULES } from "../act/dialog-desk.ts";
import { type Result, SHOP, until } from "../support/live-browser.ts";

const TOP = "https://www.example.org/";
const INNER = "https://auth.example.org/inner";
const button = (label: string) =>
  `<button onclick="document.title=(document.title||'')+'${label}|'">${label}</button>`;
const frame = (src = INNER, style = "") =>
  `<iframe src="${src}" style="width:400px;height:200px;${style}"></iframe>`;

type Row = {
  ref: string;
  kind?: string;
  label: string;
  pressable: boolean;
  blocked_by?: string;
  value?: string;
  value_present?: boolean;
  value_withheld?: boolean;
  selected?: string;
  options?: string[];
  checked?: boolean;
  human_only?: boolean;
};

test("끼워진 화면의 번호는 문서가 새로 열리면 달라지고, 요소 번호를 화면과 그 안의 번호로 나눈다", () => {
  assert.equal(frameNumber("A", "L1"), frameNumber("A", "L1"));
  assert.notEqual(frameNumber("A", "L1"), frameNumber("A", "L2"));
  assert.match(`f${frameNumber("A", "L1")}e1`, /^f[1-9][0-9]{0,5}e1$/);
  assert.deepEqual(frameRef("f12e3"), { number: 12, ref: "e3" });
  assert.equal(frameRef("e3"), null);
});

test(
  "같은 등록 도메인의 끼워진 화면을 읽고 조작한다",
  { skip: !process.env.TEST_CHROMIUM },
  async (t) => {
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
      args: ["--no-sandbox", "--disable-dev-shm-usage"],
    });
    t.after(() => browser.close());
    await selectors.register(
      "fosframes",
      { content: selectorEngine() },
      { contentScript: true },
    );
    const context = await browser.newContext({
      viewport: { width: 1000, height: 700 },
    });
    let bodies: Record<string, string> = {};
    await context.route("**/*", (route) =>
      route.fulfill({
        contentType: "text/html; charset=utf-8",
        body: `<!doctype html><meta charset="utf-8"><body style="margin:0">${bodies[route.request().url()] ?? ""}`,
      }),
    );
    const page = await context.newPage();
    const session = await context.newCDPSession(page);
    const open = async (top: string, inner: Record<string, string> = {}) => {
      bodies = { [TOP]: top, ...inner };
      await page.goto(TOP);
    };
    let rules: SiteRules = { ownedSites: [] };
    const read = async (purchaseAssigned = false) =>
      (
        await readScreen(
          page,
          session,
          TOP,
          rules,
          null,
          new AbortController().signal,
          purchaseAssigned,
        )
      ).page as unknown as {
        text: string;
        elements: Row[];
        mergeable?: boolean;
      };
    const labels = async (purchaseAssigned = false) =>
      (await read(purchaseAssigned)).elements.map((row) => row.label);
    /** 번호와 이름을 읽어 둔 뒤 조작한다. between 은 읽은 뒤 조작하기 전에 화면에 생기는 일이다. */
    const act = async (
      ref: (rows: Row[]) => Row,
      step: { action: "click" | "type"; text?: string } = { action: "click" },
      between = async () => {},
    ) => {
      const driver = playwrightDriver(
        page,
        session,
        "fosframes",
        false,
        () => 1_500,
        undefined,
        rules,
      );
      const value = (await driver.read()) as unknown as {
        url: string;
        document: string;
        elements: Row[];
      };
      const picked = ref(value.elements);
      const rows = screenRows(value, () => true);
      const {
        ref: number,
        kind,
        label,
        human,
        state,
      } = rows.find((row) => row.ref === picked.ref)!;
      const several = rows.filter((row) => row.label === label).length > 1;
      await between();
      return runAct(
        driver,
        {
          documentUrl: value.url,
          document: value.document,
          steps: [
            {
              ...step,
              target: {
                ref: number,
                kind,
                label,
                human,
                state,
                ...(several
                  ? {
                      rows: rows.map((row) => [
                        row.ref,
                        row.kind,
                        row.label,
                        row.human,
                      ]),
                    }
                  : {}),
              },
              effect: "write",
              free: false,
              allowHuman: false,
            },
          ],
        },
        rules,
        () => false,
        () => 1_500,
      );
    };
    const titles = () => Promise.all(page.frames().map((each) => each.title()));
    const inside = (rows: Row[]) => rows.find((row) => row.ref[0] === "f")!;

    await t.test(
      "끼워진 화면의 글과 요소를 겹치지 않는 번호로 더하고, 그 화면의 단추를 누른다",
      async () => {
        await open(`<p>바깥 글</p>${button("바깥")}${frame()}`, {
          [INNER]: `<p>안쪽 글</p>${button("안쪽")}`,
        });
        const value = await read();
        assert.match(value.text, /바깥 글[\s\S]*끼워진 화면[\s\S]*안쪽 글/);
        assert.deepEqual(
          value.elements.map((row) => [row.label, row.pressable]),
          [
            ["바깥", true],
            ["안쪽", true],
          ],
        );
        assert.match(value.elements[1].ref, /^f[1-9][0-9]{0,5}e1$/);
        assert.equal(value.mergeable, undefined);
        assert.equal((await act(inside)).done, 1);
        assert.deepEqual(await titles(), ["", "안쪽|"]);
      },
    );

    await t.test(
      "웹 컴포넌트(shadow root) 안의 끼워진 화면도 덮은 것이 없으면 눌리는 것으로, 덮이거나 접혔으면 눌리지 않는 것으로 알린다",
      async () => {
        const widget = (host = "", before = "") =>
          `<div style="${host}"><x-widget><template shadowrootmode="open"><div>${before}${frame()}</div></template></x-widget></div>`;
        const cover = (size: string) =>
          `<div style="position:fixed;top:0;left:0;${size};z-index:9;background:#fff">안내</div>`;
        // 덮개와 slot 을 함께 가진 바깥 웹 컴포넌트에 끼워진 화면을 품은 웹 컴포넌트를 넣는다
        const slotted = (around: string, inner = widget()) =>
          `<x-shell><template shadowrootmode="open">${around}<div><slot></slot></div></template>${inner}</x-shell>`;
        const under = `<div style="position:absolute;top:0;left:0;width:300px;height:150px;z-index:-1">바탕</div>`;
        const small = cover("width:300px;height:150px");
        const cases: [string, string, string | undefined][] = [
          ["slot 을 감싼 웹 컴포넌트", slotted(""), undefined],
          ["slot 아래에 깔린 바탕", slotted(under), undefined],
          [
            "slot 옆의 전체 덮개",
            slotted(cover("right:0;bottom:0")),
            "covered",
          ],
          ["slot 옆의 작은 덮개", slotted(small), "covered"],
          ["slot 옆의 작은 덮개와 바탕", slotted(small + under), "covered"],
          [
            "slot 에 바로 넣은 끼워진 화면의 덮개",
            slotted(small, frame()),
            "covered",
          ],
          [
            "겹쳐 감싼 웹 컴포넌트의 덮개",
            slotted(small, slotted("")),
            "covered",
          ],
          [
            "누르지 못하게 한(inert) 상자",
            `<div inert>${widget()}</div>`,
            "disabled",
          ],
          ["덮개 없음", widget(), undefined],
          ["문서의 전체 덮개", widget() + cover("right:0;bottom:0"), "covered"],
          [
            "문서의 작은 덮개",
            widget() + cover("width:300px;height:150px"),
            "covered",
          ],
          [
            "웹 컴포넌트 안의 덮개",
            widget("", cover("width:300px;height:150px")),
            "covered",
          ],
          ["접힌 상자", widget("height:0;overflow:hidden"), "folded"],
        ];
        await open(`<div aria-hidden="true">${widget()}</div>`, {
          [INNER]: button("안쪽"),
        });
        assert.deepEqual(await labels(), [], "숨겼다고 표시한 상자");
        const seen: typeof cases = [];
        for (const [name, top] of cases) {
          await open(top, { [INNER]: button("안쪽") });
          const { elements } = await read();
          assert.deepEqual(
            elements.map((row) => row.label),
            ["안쪽"],
            name,
          );
          seen.push([name, top, elements[0].blocked_by]);
        }
        assert.deepEqual(
          seen.map(([name, , blocked]) => [name, blocked]),
          cases.map(([name, , blocked]) => [name, blocked]),
        );
      },
    );

    await t.test(
      "두 화면에 이름이 같은 단추가 있어도 고른 화면의 단추만 누른다",
      async () => {
        await open(`${button("확인")}${frame()}`, { [INNER]: button("확인") });
        assert.equal((await act(inside)).done, 1);
        assert.deepEqual(await titles(), ["", "확인|"]);
        await open(`${button("확인")}${frame()}`, { [INNER]: button("확인") });
        assert.equal((await act((rows) => rows[0])).done, 1);
        assert.deepEqual(await titles(), ["확인|", ""]);
      },
    );

    await t.test(
      "끼워진 화면의 칸에 글자를 넣고, 읽기는 그 값을 주지 않는다",
      async () => {
        await open(frame(), { [INNER]: `<input aria-label="검색">` });
        const typed = await act(inside, { action: "type", text: "합성 글" });
        assert.equal(typed.done, 1);
        assert.equal(
          await page.frames()[1].locator("input").inputValue(),
          "합성 글",
        );
        const [row] = (await read()).elements;
        assert.deepEqual([row.value, row.value_present], [undefined, true]);
      },
    );

    await t.test(
      "끼워진 화면의 고르기 칸과 라디오는 고른 값을 주지 않고 골랐는지만 알리며, 체크 칸은 켜졌는지 알린다",
      async () => {
        const fields = `<select aria-label="통신사"><option value="">고르세요</option><option value="a" selected>가나통신</option></select>
          <select aria-label="출생 연도"><option value="">고르세요</option><option value="1990">1990</option></select>
          <label><input type="radio" name="sex" checked>여</label><label><input type="radio" name="sex">남</label>
          <label><input type="radio" name="app">다라인증</label><label><input type="checkbox" checked>필수 동의</label>`;
        await open(frame(), { [INNER]: fields });
        const seen = async () =>
          (await read()).elements.map((row) => [
            row.label,
            row.selected,
            row.checked,
            row.value_withheld,
            row.value_present,
          ]);
        assert.deepEqual(await seen(), [
          ["통신사", undefined, undefined, true, true],
          ["출생 연도", undefined, undefined, true, undefined],
          ["여", undefined, undefined, true, true],
          ["남", undefined, undefined, true, true],
          ["다라인증", undefined, undefined, true, undefined],
          ["필수 동의", undefined, true, undefined, undefined],
        ]);
        assert.deepEqual((await read()).elements[0].options, [
          "고르세요",
          "가나통신",
        ]);
        // 고른 값을 몰라도 라디오와 체크 칸을 누를 수 있다
        const press = (label: string) =>
          act((rows) => rows.find((row) => row.label === label)!);
        assert.equal((await press("남")).done, 1);
        assert.equal((await press("필수 동의")).done, 1);
        assert.deepEqual(
          await page
            .frames()[1]
            .locator("input")
            .evaluateAll((all) =>
              all.map((each) => (each as HTMLInputElement).checked),
            ),
          [false, true, false, false],
        );
        // 최상위 화면의 고른 값은 전처럼 알린다
        await open(fields);
        const top = (await read()).elements;
        assert.deepEqual([top[0].selected, top[2].checked], ["가나통신", true]);
      },
    );

    await t.test(
      "플러그인이 맡는 사이트가 끼워져 있으면 그 화면만 빼고 읽고, 그 안의 단추를 누르지 않는다",
      async () => {
        const mail = "https://mail.example.org/";
        const inner = {
          [INNER]: button("안쪽"),
          [mail]: `<p>받은 메일</p>${button("답장")}`,
        };
        await open(`${button("바깥")}${frame(mail)}${frame()}`, inner);
        assert.deepEqual(await labels(), ["바깥", "답장", "안쪽"]);
        const reply = (await read()).elements[1].ref;
        rules = {
          ownedSites: [{ host: "mail.example.org", connectorId: "mail" }],
        };
        try {
          const value = await read();
          assert.deepEqual(
            value.elements.map((row) => row.label),
            ["바깥", "안쪽"],
          );
          assert.doesNotMatch(value.text, /받은 메일/);
          // 조작이 스스로 읽은 목록에도 없어 앞에서 받은 번호로 누를 수 없다
          const driver = playwrightDriver(
            page,
            session,
            "fosframes",
            false,
            () => 1_500,
            undefined,
            rules,
          );
          const rows = ((await driver.read()) as unknown as { elements: Row[] })
            .elements;
          assert.equal(
            rows.some((row) => row.ref === reply),
            false,
          );
          assert.equal((await act(inside)).done, 1);
          assert.deepEqual(await titles(), ["", "", "안쪽|"]);
        } finally {
          rules = { ownedSites: [] };
        }
      },
    );

    await t.test(
      "읽은 뒤 끼워진 화면만 새로 열리면 이름이 같은 단추가 있어도 누르지 않는다",
      async () => {
        await open(frame(), { [INNER]: button("확인") });
        const again = async () => {
          await page.frames()[1].goto(INNER);
        };
        await assert.rejects(act(inside, { action: "click" }, again), {
          code: "page_changed",
        });
        assert.deepEqual(await titles(), ["", ""]);
      },
    );

    await t.test(
      "다른 등록 도메인이거나 보이지 않거나 구매를 맡긴 탭이면 끼워진 화면을 더하지 않는다",
      async () => {
        const other = "https://ads.example.net/";
        await open(
          `${button("바깥")}${frame(other)}${frame(INNER, "visibility:hidden")}`,
          { [other]: button("광고"), [INNER]: button("숨김") },
        );
        assert.deepEqual(await labels(), ["바깥"]);
        await open(`${button("바깥")}${frame()}`, { [INNER]: button("안쪽") });
        assert.deepEqual(await labels(), ["바깥", "안쪽"]);
        assert.deepEqual(await labels(true), ["바깥"]);
      },
    );

    await t.test(
      "바깥이나 안쪽 한 곳이라도 이체나 결제 화면이면 안쪽의 확인 단추를 열지 않는다",
      async () => {
        const transfer = `<h1>이체 확인</h1><p>받는 분에게 50,000원을 보냅니다</p>`;
        await open(`${transfer}${frame()}`, { [INNER]: button("확인") });
        assert.deepEqual(await labels(), []);
        const second = "https://pay.example.org/";
        await open(`${button("바깥")}${frame()}${frame(second)}`, {
          [INNER]: button("확인"),
          [second]: `<h1>결제하기</h1><p>총 12,000원</p>${button("결제하기")}`,
        });
        assert.deepEqual(await labels(), ["바깥"]);
      },
    );

    await t.test(
      "끼워진 화면을 덮은 팝업과, 그 화면이 든 접힌 상자를 안쪽 요소에도 알린다",
      async () => {
        const nested = "https://deep.example.org/";
        const inner = {
          [INNER]: `${button("안쪽")}<p style="height:900px"></p>${button("굴려야 보임")}${frame(nested)}`,
          [nested]: button("두 겹"),
        };
        const blocks = async () =>
          (await read()).elements.map((row) => [
            row.label,
            row.blocked_by ?? "",
          ]);
        await open(frame(), inner);
        assert.deepEqual(await blocks(), [
          ["안쪽", ""],
          ["굴려야 보임", ""],
          ["두 겹", ""],
        ]);
        await open(
          `${frame()}<div style="position:fixed;inset:0;background:#0008"></div>`,
          inner,
        );
        assert.deepEqual(
          (await blocks()).map(([, blocked]) => blocked),
          ["covered", "covered", "covered"],
        );
        await open(
          `<div style="height:0;overflow:hidden">${frame()}</div>`,
          inner,
        );
        assert.deepEqual(
          (await blocks()).map(([, blocked]) => blocked),
          ["folded", "folded", "folded"],
        );
      },
    );

    await t.test(
      "최상위 요소가 상한까지 차도 끼워진 화면의 요소를 따로 더하고 그 상한을 넘기지 않는다",
      async () => {
        const many = (name: string, count: number) =>
          Array.from(
            { length: count },
            (_, n) => `<button>${name} ${n}</button>`,
          ).join("");
        await open(`${many("바깥", 160)}${frame()}`, {
          [INNER]: many("안쪽", 60),
        });
        const value = await read();
        assert.deepEqual(
          [
            value.elements.filter((row) => row.ref[0] === "f").length,
            screenRows(value, () => true).length,
          ],
          [50, 200],
        );
        assert.equal((await act(inside)).done, 1);
      },
    );

    // 화면마다의 사실이다. 요청이 frames 를 줄 때만 이 읽기와 조작을 쓴다. 어느 화면을 보이고 누를지는 Control Plane 이 정한다
    const PAY = "12,000원 결제하기";
    const SHEET = `<h1>주문/결제</h1><p>상품 1개 12,000원</p>${button(PAY)}`;
    const METHODS = `<p>결제 금액 12,000원</p>
      <label><input type="radio" name="pay" checked>신용카드</label><label><input type="radio" name="pay">간편결제</label>
      <select aria-label="할부"><option>일시불</option><option selected>3개월</option></select>
      ${button("쿠폰 적용")}${button(PAY)}`;
    type Facts = { url: string; document: string; elements: Row[] } & {
      text: string;
      frames: FrameFacts[];
    };
    const facts = async (purchaseAssigned = true) =>
      (
        await readScreen(
          page,
          session,
          TOP,
          rules,
          null,
          new AbortController().signal,
          purchaseAssigned,
          undefined,
          undefined,
          true,
        )
      ).page as unknown as Facts;
    const rowsOf = (each: FrameFacts) =>
      (each.page?.elements ?? []) as unknown as Row[];
    /** 사실로 읽은 끼워진 화면의 요소 하나를 누른다. 실제로 눌렀으면 참이다. */
    const pressed = async (seen: Facts, label: string) => {
      const elements = seen.frames.flatMap(rowsOf);
      const row = screenRows({ elements }, () => true).find(
        (each) => each.label === label,
      )!;
      const { ref, kind, human, state } = row;
      try {
        const { done } = await runAct(
          playwrightDriver(
            page,
            session,
            "fosframes",
            true,
            () => 1_500,
            undefined,
            null,
            [frameRef(ref)!.number],
          ),
          {
            documentUrl: seen.url,
            document: seen.document,
            steps: [
              {
                action: "click",
                target: { ref, kind, label, human, state },
                effect: "delegated",
                free: false,
                allowHuman: false,
              },
            ],
          },
          rules,
          () => false,
          () => 1_500,
        );
        return done === 1;
      } catch (error) {
        assert.equal((error as { code?: string }).code, "page_changed");
        return false;
      }
    };

    await t.test(
      "사실로 읽으면 결제 화면이어도 최상위와 합치지 않고 화면마다 주소와 글, 요소, 고른 것을 주고, 그 번호로 누른다",
      async () => {
        await open(`${SHEET}<b>결제 수단</b>${frame()}`, { [INNER]: METHODS });
        assert.equal(((await read(true)) as Partial<Facts>).frames, undefined);
        const seen = await facts();
        assert.deepEqual(
          seen.elements.map((row) => row.label),
          [PAY],
        );
        assert.doesNotMatch(seen.text, /쿠폰/);
        const [inner] = seen.frames;
        assert.equal(seen.frames.length, 1);
        assert.deepEqual(
          [inner.url, inner.visible, inner.read, inner.names],
          [INNER, true, true, ["결제 수단"]],
        );
        assert.match(inner.page!.text, /결제 금액 12,000원/);
        assert.equal("mergeable" in inner.page!, false);
        assert.deepEqual(
          rowsOf(inner).map((row) => [row.label, row.selected ?? row.checked]),
          [
            ["신용카드", true],
            ["간편결제", false],
            ["할부", "3개월"],
            ["쿠폰 적용", undefined],
            [PAY, undefined],
          ],
        );
        for (const row of rowsOf(inner))
          assert.equal(frameRef(row.ref)?.number, inner.frame);
        assert.equal(await pressed(seen, "쿠폰 적용"), true);
        assert.equal(await pressed(seen, PAY), true);
        assert.deepEqual(await titles(), ["", `쿠폰 적용|${PAY}|`]);
      },
    );

    await t.test(
      "다른 도메인과 http, 두 겹, 이체와 인증 화면도 빼지 않고 따로 주고, 읽지 못한 화면은 읽지 못했다고 준다",
      async () => {
        const other = "https://pay.example.net/";
        const plain = "http://auth.example.org/plain";
        const nested = "https://auth.example.org/nested";
        const hidden = "https://auth.example.org/hidden";
        await open(
          `${frame()}${frame(other)}${frame(plain)}${frame(hidden, "display:none")}`,
          {
            [INNER]: `<h1>계좌 이체</h1>${frame(nested)}`,
            [nested]: `<h1>본인 인증</h1><input aria-label="인증번호">`,
            [other]: button("다른 곳"),
            [plain]: button("평문"),
            [hidden]: button("숨음"),
          },
        );
        const { frames } = await facts();
        const at = (url: string) => frames.find((each) => each.url === url)!;
        assert.equal(frames.length, 5);
        assert.equal(at(INNER).read, true);
        assert.equal(at(nested).parent, at(INNER).frame);
        assert.equal(at(nested).read, true);
        assert.equal(at(hidden).read, false);
        assert.equal(at(hidden).visible, false);
        assert.equal(at(hidden).page, undefined);
        // 다른 등록 도메인은 다른 렌더러에 있어 이 세션으로 읽지 못한다
        assert.deepEqual(at(other), { url: other, read: false });
        // https 화면이 끼운 http 화면은 Chromium 이 열지 않는다
        assert.equal(at("").read, false);
      },
    );

    await t.test(
      "사실로 읽어도 글자 칸의 값은 주지 않고, 칸과 화면에 붙은 이름을 준다",
      async () => {
        const field = (attributes: string, before = "") =>
          `<div>${before}<input value="12345678" ${attributes}></div>`;
        await open(`<b>카드번호</b>${frame()}`, {
          [INNER]: [
            field(`type="password" aria-label="비밀번호"`),
            field(`name="otp" autocomplete="one-time-code"`),
            field(`placeholder="카드번호"`),
            field("", "계좌번호"),
            field(`aria-label="받는 사람"`),
          ].join("<p>안내</p><textarea>12345678</textarea>"),
        });
        const seen = await facts();
        const [inner] = seen.frames;
        assert.doesNotMatch(JSON.stringify(seen), /12345678/);
        assert.deepEqual(inner.names, ["카드번호"]);
        const rows = rowsOf(inner) as (Row & { names: string[] })[];
        const inputs = rows.filter((row) => row.kind === "input");
        assert.equal(inputs.length, 5);
        for (const row of rows)
          assert.deepEqual([row.value, row.value_present], [undefined, true]);
        assert.ok(inputs[1].names.includes("one-time-code"));
        assert.ok(inputs[2].names.includes("카드번호"));
        assert.ok(inputs[3].names.includes("계좌번호"));
      },
    );

    await t.test(
      "읽은 뒤 끼워진 화면이 새로 열리거나 주소가 바뀌거나 단추가 바뀌면 번호가 달라지고 누르지 않는다",
      async () => {
        const next = "https://auth.example.org/next";
        const inner = () => page.frames()[1];
        const moves: [string, () => Promise<unknown>, boolean][] = [
          ["새로 열림", () => inner().goto(INNER), true],
          ["다른 주소로 감", () => inner().goto(next), true],
          [
            "주소만 바뀜",
            () => inner().evaluate(() => history.pushState(null, "", "/next")),
            true,
          ],
          [
            "주소의 조각만 바뀜",
            () => inner().evaluate(() => void (location.hash = "other")),
            true,
          ],
          [
            "단추의 이름이 바뀜",
            () =>
              inner().evaluate(() => {
                for (const each of document.querySelectorAll("button"))
                  each.textContent = "바뀐 단추";
              }),
            false,
          ],
        ];
        for (const [name, move, moved] of moves) {
          await open(`${SHEET}${frame()}`, {
            [INNER]: METHODS,
            [next]: METHODS,
          });
          const seen = await facts();
          await move();
          assert.equal(await pressed(seen, PAY), false, name);
          assert.deepEqual(await titles(), ["", ""], name);
          const [again] = (await facts()).frames;
          assert.equal(again.frame !== seen.frames[0].frame, moved, name);
          if (moved) assert.equal(await pressed(await facts(), PAY), true);
        }
      },
    );

    await t.test(
      "누르려고 찾는 사이에 끼워진 화면의 주소가 바뀌어도 누르지 않는다",
      async () => {
        await open(`${SHEET}${frame()}`, { [INNER]: METHODS });
        const { frames, document } = await facts();
        const driver = playwrightDriver(
          page,
          session,
          "fosframes",
          true,
          () => 1_500,
          undefined,
          null,
          [frames[0].frame!],
        );
        await driver.read();
        const { ref, label } = rowsOf(frames[0]).at(-1)!;
        await page
          .frames()[1]
          .evaluate(() => history.pushState(null, "", "/next"));
        const seen = { document, state: "" as const, same: 1 };
        const command = { ref, kind: "button", label, effect: "delegated" };
        assert.equal(
          await driver.click({ ...command, seen }, 1_000),
          "changed",
        );
        assert.deepEqual(await titles(), ["", ""]);
      },
    );

    /** 사실로 읽은 끼워진 화면의 요소들을 한 묶음으로 다룬다. between 은 조작이 화면을 다시 읽은 뒤에 생기는 일이다. */
    const actOn = async (
      seen: Facts,
      picks: Row[],
      effect: string,
      between = async () => {},
    ) => {
      const rows = screenRows(
        { elements: seen.frames.flatMap(rowsOf) },
        () => true,
      );
      const steps = picks.map(({ ref }) => {
        const row = rows.find((each) => each.ref === ref)!;
        const { kind, label, human, state } = row;
        return {
          action: "click" as const,
          target: { ref, kind, label, human, state },
          effect,
          free: false,
          allowHuman: false,
        };
      });
      const driver = playwrightDriver(
        page,
        session,
        "fosframes",
        false,
        () => 3_000,
        undefined,
        null,
        picks.map(({ ref }) => frameRef(ref)!.number),
      );
      const moving = {
        ...driver,
        read: async () => {
          const value = await driver.read();
          await between();
          return value;
        },
      };
      return runAct(
        moving,
        { documentUrl: seen.url, document: seen.document, steps },
        rules,
        () => false,
        () => 3_000,
      );
    };

    await t.test(
      "끼운 화면의 결제 확정 단추를 누르고, 누르기 직전에 최상위나 끼운 화면 하나만 바뀌어도 누르지 않는다",
      async () => {
        const sheet = `<h1>주문서</h1>${frame()}`;
        const pane = `<h2>결제 수단</h2><label><input type="radio" name="pay" checked>카드</label>${button("결제 확정")}`;
        const push = (at: number) => async () =>
          void (await page
            .frames()
            [at].evaluate(() => history.pushState(null, "", "/moved")));
        for (const [name, between, done] of [
          ["그대로", undefined, 1],
          ["최상위만 바뀜", push(0), 0],
          ["끼운 화면만 바뀜", push(1), 0],
        ] as const) {
          await open(sheet, { [INNER]: pane });
          const seen = await facts(false);
          assert.equal(seen.frames[0].page!.payment_screen, true);
          const row = rowsOf(seen.frames[0]).at(-1)!;
          const result = await actOn(seen, [row], "payment-confirm", between);
          assert.equal(result.done, done, name);
          assert.equal(result.stopped, done ? undefined : "changed", name);
          assert.deepEqual(await titles(), ["", done ? "결제 확정|" : ""]);
        }
      },
    );

    await t.test(
      "덮인 결제 단추가 눌리기를 기다리는 동안 최상위 화면의 주소가 바뀌면 누르지 않는다",
      async () => {
        await open(
          `${frame()}<div id="veil" style="position:fixed;inset:0;background:#fff">잠시</div>`,
          { [INNER]: `<h2>결제 수단</h2>${button(PAY)}` },
        );
        const seen = await facts();
        const lift = page.evaluate(() => {
          setTimeout(() => {
            history.pushState(null, "", "/moved");
            document.getElementById("veil")!.remove();
          }, 600);
        });
        assert.equal(await pressed(seen, PAY), false);
        await lift;
        assert.equal(await page.evaluate(() => location.pathname), "/moved");
        assert.deepEqual(await titles(), ["", ""]);
      },
    );

    await t.test(
      "끼운 화면의 검색과 링크는 이름을 write 로 주고, 눌러도 바깥 화면은 그대로다",
      async () => {
        const found = "https://auth.example.org/found";
        const inner = {
          [INNER]: `<form action="/found"><input name="q" type="search" aria-label="주소" value="길"><button>검색</button></form><a href="/found">다음 화면</a>`,
          [found]: "<p>찾은 결과</p>",
          [`${found}?q=%EA%B8%B8`]: "<p>찾은 결과</p>",
        };
        for (const label of ["검색", "다음 화면"]) {
          await open(`<p>주문서</p>${frame()}`, inner);
          const seen = await facts(false);
          const rows = rowsOf(seen.frames[0]) as (Row & { effect: string })[];
          for (const row of rows) assert.equal(row.effect, "write", row.label);
          const row = rows.find((each) => each.label === label)!;
          assert.equal((await actOn(seen, [row], "write")).done, 1, label);
          // 주소는 화면이 다 열리기 전에 바뀐다. 옮겨 간 화면의 글을 읽을 때까지 기다린다
          const again = await until(async () => {
            const now = await facts(false);
            const [moved] = now.frames;
            if (!moved?.read || !moved.url.startsWith(found)) return;
            return moved.page!.text && now;
          });
          assert.equal(page.url(), TOP, label);
          assert.equal(again.document, seen.document, label);
          assert.match(again.frames[0].page!.text, /찾은 결과/);
        }
      },
    );

    await t.test(
      "요소가 상한을 넘는 화면이 앞에 있어도 두 화면의 요소를 한 묶음으로 다룬다",
      async () => {
        const second = "https://pay.example.org/second";
        const many = (name: string) =>
          Array.from({ length: 60 }, (_, n) => button(`${name}${n}`)).join("");
        await open(`${frame()}${frame(second)}`, {
          [INNER]: many("앞"),
          [second]: many("뒤"),
        });
        const seen = await facts(false);
        for (const each of seen.frames) {
          assert.equal(rowsOf(each).length, 50);
          assert.equal(each.page!.elements_truncated, true);
        }
        const [front, back] = seen.frames.map(rowsOf);
        const result = await actOn(seen, [front[49], back[49]], "write");
        assert.equal(result.done, 2);
        assert.deepEqual(await titles(), ["", "앞49|", "뒤49|"]);
      },
    );

    await t.test(
      "frame 과 object 로 끼운 화면은 숨었다고 하지 않고, 그 안의 화면도 보이는지 모른다고 준다",
      async () => {
        const nested = "https://auth.example.org/nested";
        const inner = { [INNER]: frame(nested), [nested]: button("안쪽") };
        await open(
          `<object data="${INNER}" type="text/html" width="400" height="300"></object>`,
          inner,
        );
        const shown = async () =>
          (await facts()).frames.map((each) => [
            each.url,
            each.read,
            "visible" in each,
          ]);
        const unknown = [
          [INNER, false, false],
          [nested, false, false],
        ];
        // 안쪽 화면은 주소가 정해지기 전에도 목록에 있다. 두 화면의 주소가 모두 정해질 때까지 기다린다
        const settled = () =>
          until(async () => {
            const now = await shown();
            return now.length === 2 && now.every(([url]) => url) && now;
          });
        assert.deepEqual(await settled(), unknown);
        await page.setContent(
          `<html><frameset cols="*"><frame src="${INNER}"></frameset></html>`,
        );
        assert.deepEqual(await settled(), unknown);
      },
    );

    await t.test(
      "이름의 재료는 앞에 보이는 짧은 글만 주고 편집 칸의 글은 빼며, data: 주소는 종류만 준다",
      async () => {
        const secret = "12345678";
        const befores = [
          `<b style="display:none">${secret}</b>`,
          `<b style="visibility:hidden">${secret}</b>`,
          `<div contenteditable>${secret}</div>`,
          `<div><textarea>${secret}</textarea></div>`,
          `<b>카드번호<i style="display:none">${secret}</i></b>`,
        ];
        const fields = befores
          .map((before, n) => `<div>${before}<input name="f${n}"></div>`)
          .join("");
        const data = `data:text/html;charset=utf-8,${encodeURIComponent(`<p>${secret}</p>`)}`;
        await open(
          `${befores.map((before) => `<div>${before}${frame()}</div>`).join("")}${frame(data, "display:block")}`,
          { [INNER]: fields },
        );
        const { frames } = await facts();
        const plain = frames.filter((each) => each.url === INNER);
        assert.equal(plain.length, 5);
        assert.deepEqual(
          plain.map(({ names }) => names),
          [[], [], [], [], ["카드번호"]],
        );
        const rows = rowsOf(plain[0]) as (Row & { names: string[] })[];
        assert.deepEqual(
          rows
            .filter((row) => row.kind === "input")
            .map(({ names }) => names.filter((name) => !/^f\d$/.test(name))),
          [[], [], [], [], ["카드번호"]],
        );
        const [embedded] = frames.filter((each) => each.url !== INNER);
        assert.equal(embedded.url, "data:text/html");
      },
    );
  },
);

test(
  "서비스에 frames 를 주고 읽으면 끼워진 화면을 따로 주고, 그 번호로 보낸 조작은 그 화면의 단추만 누른다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 90_000 },
  async (t) => {
    const { live, go, timed, act, say } = await desk(t);
    const press = `<p>안쪽</p><button onclick="${say}'안쪽 눌림'">확인</button>`;
    live.pages.set("/inner", press);
    live.pages.set(
      "/outer",
      `<p>바깥</p><button onclick="${say}'바깥 눌림'">확인</button>
      <iframe src="/inner" style="width:400px;height:200px"></iframe>`,
    );
    assert.equal((await go("outer")).answer.ok, true);
    // 이동은 끼워진 화면이 열리기 전에 끝날 수 있어 그 화면을 읽을 때까지 기다린다
    const look = () =>
      until(async () => {
        const { answer } = await timed("screen.read", {
          ...RULES,
          frames: true,
        });
        const page = answer.result?.page as Result["page"] & {
          frames: FrameFacts[];
        };
        const inner = page?.frames[0];
        return (
          inner?.url === SHOP + "inner" &&
          inner.page?.text.includes("안쪽") && { answer, page, inner }
        );
      });
    const { answer, page, inner } = await look();
    assert.deepEqual(
      page.elements.map(({ ref, label }) => [ref, label]),
      [["e1", "확인"]],
    );
    const seen = structuredClone(answer);
    seen.result!.page.elements = inner.page!.elements as never;
    const first = await act(seen, ["확인"], { frames: true });
    assert.equal(first.answer.result?.done, 1, JSON.stringify(first.answer));
    const after = await look();
    assert.match(after.inner.page!.text, /안쪽 눌림/);
    assert.match(after.page.text, /^바깥\n/);
    // 끼워진 화면만 새로 열리면 앞 번호로는 누르지 않는다
    await go("outer");
    const next = structuredClone((await look()).answer);
    next.result!.page.elements = inner.page!.elements as never;
    const stale = await act(next, ["확인"], { frames: true });
    assert.equal(stale.answer.code, "page_changed");
  },
);
