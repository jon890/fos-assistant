// 같은 등록 도메인의 끼워진 화면을 최상위 화면과 함께 읽고, 그 번호로 누르고 글자를 넣는지 실제 Chromium 으로 확인한다.
// TEST_CHROMIUM 이 없으면 Chromium 을 쓰는 검사를 건너뛴다.

import assert from "node:assert/strict";
import { test } from "node:test";
import { chromium, selectors } from "playwright-core";
import { playwrightDriver, runAct } from "../../service/act/acts.ts";
import { frameNumber, frameRef } from "../../service/page/frames.ts";
import { selectorEngine } from "../../service/page/page-read.ts";
import { readScreen } from "../../service/page/screenshot.ts";
import type { SiteRules } from "../../service/server/sites.ts";
import { screenRows } from "../../service/act/targets.ts";

const TOP = "https://www.example.org/";
const INNER = "https://auth.example.org/inner";
const button = (label: string) =>
  `<button onclick="document.title=(document.title||'')+'${label}|'">${label}</button>`;
const frame = (src = INNER, style = "") =>
  `<iframe src="${src}" style="width:400px;height:200px;${style}"></iframe>`;

type Row = {
  ref: string;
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
  reason?: string;
  delegatable?: boolean;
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
        frames?: number[];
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
      "다른 등록 도메인이거나 보이지 않으면 끼워진 화면을 더하지 않는다",
      async () => {
        const other = "https://ads.example.net/";
        await open(
          `${button("바깥")}${frame(other)}${frame(INNER, "visibility:hidden")}`,
          { [other]: button("광고"), [INNER]: button("숨김") },
        );
        assert.deepEqual(await labels(), ["바깥"]);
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

    // 승인한 구매의 탭인지는 Control Plane 이 정해 purchaseAssigned 로만 알린다. 맡기지 않은 탭, 승인 전, 제출 뒤에는 모두 이 표시가 없다
    const SHEET = `<h1>주문/결제</h1><p>상품 1개 12,000원</p>`;
    const METHODS = `<p>결제 수단을 골라 주세요</p>
      <label><input type="radio" name="pay" checked>신용카드</label><label><input type="radio" name="pay">간편결제</label>
      <select aria-label="할부"><option>일시불</option><option selected>3개월</option></select>
      ${button("쿠폰 적용")}${button("12,000원 결제하기")}<input aria-label="카드번호">`;
    const KEYPAD = `<p>숫자를 눌러 주세요</p>${Array.from({ length: 10 }, (_, n) => button(String(n))).join("")}`;
    const driverOf = (purchaseAssigned: boolean) =>
      playwrightDriver(
        page,
        session,
        "fosframes",
        purchaseAssigned,
        () => 1_500,
        undefined,
        rules,
      );
    type Shown = { url: string; document: string; elements: Row[] };
    /** 승인한 구매의 읽기로 본 화면이다. */
    const assignedView = async () =>
      (await driverOf(true).read()) as unknown as Shown;
    /** 본 화면의 요소 하나를 구매 조작으로 다룬다. 실제로 했으면 참이다. */
    const pressed = async (
      seen: Shown,
      row: Row,
      purchaseAssigned = true,
      step: {
        action: "click" | "type" | "select";
        text?: string;
        option?: string;
      } = { action: "click" },
      effect = "delegated",
    ) => {
      const target = screenRows(seen, () => true).find(
        ({ ref }) => ref === row.ref,
      )!;
      const { ref, kind, label, human, state } = target;
      try {
        const { done } = await runAct(
          driverOf(purchaseAssigned),
          {
            documentUrl: seen.url,
            document: seen.document,
            steps: [
              {
                ...step,
                target: { ref, kind, label, human, state },
                effect,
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
    const named = ({ elements }: { elements: Row[] }, label: string) =>
      elements.find((row) => row.label === label)!;
    const framed = ({ elements }: { elements: Row[] }) =>
      elements.filter((row) => row.ref[0] === "f");
    const PAY = "12,000원 결제하기";

    await t.test(
      "승인한 구매의 탭에서만 끼워진 결제 화면을 합쳐 읽고, 고른 결제 수단을 알리고, 결제 단추와 일반 단추를 한 번 누른다",
      async () => {
        await open(`${SHEET}${frame()}`, { [INNER]: METHODS });
        const plain = await read();
        assert.deepEqual(framed(plain), [], "승인한 구매가 아닌 탭의 요소");
        assert.doesNotMatch(plain.text, /결제 수단을 골라/);
        const approved = await read(true);
        assert.match(approved.text, /상품 1개[\s\S]*결제 수단을 골라/);
        assert.equal(approved.mergeable, undefined);
        assert.deepEqual(
          framed(approved).map((row) => [
            row.label,
            row.delegatable === true,
            row.reason,
            row.selected ?? row.checked,
          ]),
          [
            ["신용카드", true, undefined, true],
            ["간편결제", true, undefined, false],
            ["할부", true, undefined, "3개월"],
            ["쿠폰 적용", true, undefined, undefined],
            [PAY, true, undefined, undefined],
            ["카드번호", false, "secret", undefined],
          ],
        );
        const seen = await assignedView();
        // 승인한 구매의 표시가 없으면 앞에서 본 번호를 그대로 보내도 어느 조작으로도 누르지 않는다
        for (const effect of ["delegated", "write", "approved"])
          for (const label of ["쿠폰 적용", PAY])
            assert.equal(
              await pressed(seen, named(seen, label), false, undefined, effect),
              false,
            );
        assert.deepEqual(await titles(), ["", ""]);
        for (const label of ["쿠폰 적용", PAY])
          assert.equal(await pressed(seen, named(seen, label)), true, label);
        assert.deepEqual(await titles(), ["", `쿠폰 적용|${PAY}|`]);
        assert.equal(await pressed(seen, named(seen, "간편결제")), true);
        assert.equal(
          await pressed(seen, named(seen, "할부"), true, {
            action: "select",
            option: "일시불",
          }),
          true,
        );
        const after = await read(true);
        assert.deepEqual(
          [
            named(after, "신용카드").checked,
            named(after, "간편결제").checked,
            named(after, "할부").selected,
          ],
          [false, true, "일시불"],
        );
      },
    );

    await t.test(
      "승인한 구매여도 다른 등록 도메인이나 https 가 아닌 화면은 합치지 않는다",
      async () => {
        for (const other of [
          "https://pay.example.net/",
          "http://auth.example.org/inner",
        ]) {
          await open(`${SHEET}${frame(other)}`, { [other]: METHODS });
          const value = await read(true);
          assert.deepEqual(framed(value), [], other);
          assert.doesNotMatch(value.text, /결제 수단을 골라/, other);
        }
      },
    );

    await t.test(
      "읽은 뒤 끼워진 화면이 새로 열리거나 다른 주소로 옮겨 가면 이름이 같은 결제 단추가 있어도 누르지 않는다",
      async () => {
        const next = "https://auth.example.org/next";
        const inner = () => page.frames()[1];
        const moves: [string, () => Promise<unknown>][] = [
          ["같은 주소로 새로 열림", () => inner().goto(INNER)],
          ["다른 주소로 감", () => inner().goto(next)],
          [
            "문서는 두고 주소만 바뀜",
            () => inner().evaluate(() => history.pushState(null, "", "/next")),
          ],
          [
            "주소의 조각만 바뀜",
            () => inner().evaluate(() => void (location.hash = "other")),
          ],
        ];
        for (const [name, move] of moves) {
          await open(`${SHEET}${frame()}`, {
            [INNER]: METHODS,
            [next]: METHODS,
          });
          const seen = await assignedView();
          await move();
          for (const label of ["쿠폰 적용", PAY])
            assert.equal(
              await pressed(seen, named(seen, label)),
              false,
              `${name}: ${label}`,
            );
          assert.deepEqual(await titles(), ["", ""], name);
          // 다시 읽으면 새 번호로 누른다
          const again = await assignedView();
          assert.equal(await pressed(again, named(again, PAY)), true, name);
        }
      },
    );

    await t.test(
      "승인한 구매의 읽기는 금액 글만 있는 끼워진 화면도 번호로 알려, 옮겨 간 것을 제출 전에 안다",
      async () => {
        const amount = "<p>결제 금액 12,000원</p>";
        await open(`${button(PAY)}${frame()}`, { [INNER]: amount });
        assert.equal((await read()).frames, undefined);
        const { frames, elements } = await read(true);
        assert.equal(frames?.length, 1);
        assert.deepEqual(framed({ elements }), []);
        assert.deepEqual((await read(true)).frames, frames);
        await page.frames()[1].goto(INNER);
        assert.notDeepEqual((await read(true)).frames, frames);
      },
    );

    await t.test(
      "누르려고 찾는 사이에 끼워진 화면의 주소가 바뀌어도 누르지 않는다",
      async () => {
        await open(`${SHEET}${frame()}`, { [INNER]: METHODS });
        const seen = await assignedView();
        const driver = driverOf(true);
        await driver.read();
        const { ref, kind, label } = named(seen, PAY);
        await page
          .frames()[1]
          .evaluate(() => history.pushState(null, "", "/next"));
        const command = {
          ref,
          kind,
          label,
          effect: "delegated",
          seen: { document: seen.document, state: "" as const, same: 1 },
        };
        assert.equal(await driver.click(command, 1_000), "changed");
        assert.deepEqual(await titles(), ["", ""]);
      },
    );

    await t.test(
      "승인한 구매여도 끼워진 화면의 비밀번호, 인증번호, 카드번호, 계좌번호 칸은 값을 주지 않고 글자를 넣지 않는다",
      async () => {
        const field = (attributes: string, before = "") =>
          `<div>${before}<input value="12345678" ${attributes}></div>`;
        const cases: [string, string, string?][] = [
          ["비밀번호 칸", field(`type="password" aria-label="로그인"`)],
          ["카드번호", field(`aria-label="카드 번호"`)],
          ["계좌번호", field(`aria-label="계좌번호"`)],
          ["이름만 카드번호인 칸", field(`aria-label="번호" name="cardNo1"`)],
          ["앞의 글이 계좌번호인 칸", field(`aria-label="숫자만"`, "계좌번호")],
          [
            "유효기간 고르기",
            `<select aria-label="월" id="card-number-exp" ><option>1</option><option selected>12</option></select>`,
          ],
          ["이름을 알 수 없는 칸", field("")],
          [
            "편집기",
            `<div contenteditable aria-label="계좌번호">12345678</div>`,
          ],
        ];
        for (const [name, body] of cases) {
          await open(`${SHEET}${frame()}`, {
            [INNER]: `${body}<p>안내</p>${button("쿠폰 적용")}`,
          });
          const seen = await assignedView();
          const [row] = framed(seen);
          assert.ok(row, name);
          assert.deepEqual(
            [row.human_only, row.reason, row.delegatable, row.value],
            [true, "secret", undefined, undefined],
            name,
          );
          assert.equal(row.selected, undefined, name);
          assert.equal((row as { names?: unknown }).names, undefined, name);
          for (const action of ["click", "type"] as const)
            assert.equal(
              await pressed(seen, row, true, { action, text: "99" }),
              false,
              name,
            );
          assert.doesNotMatch(
            (await page
              .frames()[1]
              .evaluate(
                () =>
                  document.querySelector("input,select")?.value ??
                  document.querySelector("[contenteditable]")!.textContent,
              )) as string,
            /99/,
            name,
          );
          assert.equal(
            await pressed(seen, named(seen, "쿠폰 적용")),
            true,
            name,
          );
        }
      },
    );

    await t.test(
      "승인한 구매여도 인증, 이체, 키패드가 어느 한 화면에 있으면 끼워진 화면을 하나도 합치지 않는다",
      async () => {
        const second = "https://pay.example.org/";
        const links = (from: number, to: number) =>
          Array.from(
            { length: to - from },
            (_, n) => `<a href="#" onclick="return false">${from + n}</a> `,
          ).join("");
        const secret = `<input type="password" aria-label="비밀번호">`;
        const cases: [string, string, Record<string, string>][] = [
          ["안쪽 키패드", SHEET, { [INNER]: KEYPAD }],
          ["안쪽 링크 키패드", SHEET, { [INNER]: links(0, 10) }],
          [
            "두 화면에 나뉜 키",
            `${SHEET}${frame(second)}`,
            { [INNER]: links(0, 5), [second]: links(5, 10) },
          ],
          [
            "바깥의 비밀 칸과 안쪽의 키",
            `${SHEET}${secret}`,
            { [INNER]: links(0, 4) },
          ],
          [
            "안쪽의 비밀 칸과 다른 화면의 키",
            `${SHEET}${frame(second)}`,
            { [INNER]: secret, [second]: links(0, 4) },
          ],
          [
            "한 줄로 놓인 이름 없는 키",
            `${SHEET}<p>비밀번호를 입력해 주세요</p>`,
            {
              [INNER]: `<div style="display:flex">${"<button style='width:20px;height:20px'></button>".repeat(10)}</div>`,
            },
          ],
          [
            "안쪽 인증번호",
            SHEET,
            { [INNER]: `<input aria-label="인증번호">${button(PAY)}` },
          ],
          [
            "바깥 결제 비밀번호",
            `<h2>결제 비밀번호 입력</h2>`,
            { [INNER]: button("확인") },
          ],
          [
            "바깥 이체",
            `<h1>이체 확인</h1><p>50,000원</p>`,
            { [INNER]: button("확인") },
          ],
          [
            "안쪽 이체",
            SHEET,
            { [INNER]: `<h1>이체 확인</h1>${button("확인")}` },
          ],
        ];
        for (const [name, top, inner] of cases) {
          await open(`${top}${frame()}`, inner);
          assert.deepEqual(framed(await assignedView()), [], name);
          assert.deepEqual(framed(await read(true)), [], name);
        }
      },
    );

    await t.test(
      "바깥 화면이 비밀 칸이라고 적은 끼워진 화면은 그 화면만 빼고 합친다",
      async () => {
        const second = "https://pay.example.org/";
        const card = `<iframe title="카드번호 입력" src="${second}" style="width:200px;height:40px"></iframe>`;
        for (const owner of [
          card,
          `<div><span>유효기간</span>${card.replace(/ title="[^"]*"/, "")}</div>`,
        ]) {
          await open(`${SHEET}${owner}${frame()}`, {
            [INNER]: button(PAY),
            [second]: `<input aria-label="숫자">`,
          });
          assert.deepEqual(
            framed(await read(true)).map((row) => row.label),
            [PAY],
          );
        }
      },
    );
  },
);
