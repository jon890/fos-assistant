// 화면 사진을 찍는지, 비밀값이 글자로 드러나면 막는지 실제 Chromium 으로 확인한다. 값은 모두 합성이다.
// TEST_CHROMIUM 이 없으면 건너뛴다.

import assert from "node:assert/strict";
import { test } from "node:test";
import { chromium, selectors } from "playwright-core";
import { filledValues } from "../../service/act/filled-values.ts";
import { selectorEngine } from "../../service/page/page-read.ts";
import { readScreen } from "../../service/page/screenshot.ts";
import type { Command } from "../../service/stream/stream-cdp.ts";
import { TabInputs } from "../../service/stream/stream-input.ts";

const TOP = "https://www.example.org/";
const SAME = "https://auth.example.org/";
const OTHER = "https://widget.example.net/";
const CARD = "4111111111111111";
const frame = (src: string, style = "") =>
  `<iframe src="${src}" style="width:400px;height:200px;${style}"></iframe>`;
/** 한 글자씩 칸에 나눠 적은 표의 한 줄이다. 줄을 바꿔 적어 칸 사이에 빈칸이 있다. */
const cells = (text: string, tag = "td") =>
  Array.from(text, (each) => `<${tag}>${each}</${tag}>`).join("\n  ");
const code = `<label>인증번호 <input value="123456"></label>`;
const card = `<label>카드 번호 <input value="${CARD}"></label>`;

test(
  "비밀값이 글자로 드러난 화면만 사진을 막는다",
  { skip: !process.env.TEST_CHROMIUM },
  async (t) => {
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
      args: ["--no-sandbox", "--disable-dev-shm-usage", "--site-per-process"],
    });
    t.after(() => browser.close());
    await selectors.register(
      "fosphoto",
      { content: selectorEngine() },
      { contentScript: true },
    );
    const context = await browser.newContext({
      viewport: { width: 800, height: 600 },
    });
    let bodies: Record<string, string> = {};
    await context.route("**/*", (route) =>
      route.fulfill({
        contentType: "text/html; charset=utf-8",
        body: `<!doctype html><meta charset="utf-8"><body>${bodies[route.request().url()] ?? ""}`,
      }),
    );
    const page = await context.newPage();
    const session = await context.newCDPSession(page);
    const open = async (top: string, inner: Record<string, string> = {}) => {
      bodies = { [TOP]: top, ...inner };
      await page.goto(TOP);
    };
    const look = (photo: boolean) =>
      readScreen(
        page,
        session,
        TOP,
        { ownedSites: [] },
        photo ? { engine: "fosphoto" } : null,
        AbortSignal.timeout(10_000),
      );
    const shot = () =>
      look(true).then(
        (result) => (result.imageBase64 ? "찍힘" : "빈 사진"),
        (error) => error.code,
      );
    /** 화면마다 새로 열어 찍고, 이름과 결과를 한 번에 대조한다. */
    const expectAll = async (
      expected: string,
      screens: Record<string, [string, Record<string, string>?]>,
    ) => {
      const results: Record<string, string> = {};
      for (const [name, [top, inner]] of Object.entries(screens)) {
        await open(top, inner);
        results[name] = await shot();
      }
      assert.deepEqual(
        results,
        Object.fromEntries(
          Object.keys(screens).map((name) => [name, expected]),
        ),
      );
    };

    await t.test(
      "검색어, 아이디, 점으로 가려진 비밀번호와 빈 비밀 칸이 있는 화면은 찍는다",
      () =>
        expectAll("찍힘", {
          검색어: [`<input type="search" aria-label="검색" value="겨울 외투">`],
          "로그인 양식": [
            `<form><label>아이디 <input value="hong"></label><label>비밀번호 <input type="password" value="hidden-1"></label></form>`,
          ],
          "스타일로 가린 비밀번호": [
            `<label>비밀번호 <input style="-webkit-text-security:disc" value="hidden-1"></label>`,
          ],
          "앱에 옮겨 적을 코드": [
            `<div><p>7자리 인증코드</p><input readonly value="1364319"></div>`,
          ],
          "빈 인증번호와 카드 번호": [
            `<label>인증번호 <input></label><label>카드 번호 <input></label>`,
          ],
          "숨은 인증번호 칸": [`<div style="display:none">${code}</div>`],
          "인증번호 받기 단추 옆의 휴대폰 번호": [
            `<div><input aria-label="휴대폰" value="01012345678"><button>인증번호 받기</button></div>`,
          ],
          "뒷자리를 가린 등본": [
            `<table><tr><td>900101-1******</td></tr></table>`,
          ],
          "붙여 쓴 상품 번호": [`<p>상품 번호 8801011234567</p>`],
          "보이지 않는 주민등록번호": [
            `<p style="display:none">900101-1234567</p>`,
          ],
          "따로 적힌 여섯 자리와 일곱 자리": [
            `<p>접수 900101</p><p>문서 1234567</p>`,
          ],
          "날짜 칸이 붙어 있는 달력": [
            `<div>${Array.from({ length: 31 }, (_, day) => `<button>${day + 1}</button>`).join("")}</div>`,
          ],
          "날짜 칸을 줄을 바꿔 적은 달력": [
            `<table><tr>${Array.from({ length: 31 }, (_, day) => `<td>${day + 1}</td>`).join("\n  ")}</tr></table>`,
          ],
          // 13번째 숫자까지가 0001021004803 이라 00년 1월 2일생의 번호 모양이다
          "한 자리 숫자가 이어진 야구 점수표": [
            `<table><tr><th>팀</th>${cells("123456789RHEB", "th")}</tr>
              <tr><th>가상팀</th>${cells("0001021004803")}</tr>
              <tr><th>합성팀</th>${cells("1000020103710")}</tr></table>`,
          ],
          "민감한 값이 없는 일반 양식": [
            `<form><label>팀 이름 <input value="가상팀"></label><p>연습 경기 안내</p></form>`,
          ],
          "열세 칸보다 긴 점수표": [
            `<table><tr>${cells("20001021004803115")}</tr></table>`,
          ],
          "날짜 옆의 금액": [
            `<table><tr><td>2025-12-28</td><td>1234567원</td></tr></table>`,
          ],
          "보이는 글 사이의 보이지 않는 주민등록번호": [
            `<p>안내</p><p style="display:none"><span>900101</span>-<span>1234567</span></p><p>끝</p>`,
          ],
          "번호 모양이 아닌 긴 숫자": [
            `<input aria-label="주문 조회" value="${CARD.slice(0, 15)}2">`,
          ],
        }),
    );

    await t.test(
      "글자로 보이는 비밀번호, 사용자가 넣은 인증번호, 주민등록번호, 카드 번호가 있는 화면은 찍지 않는다",
      () =>
        expectAll("secret_visible", {
          "처음부터 글자로 보이는 비밀번호": [
            `<label>비밀번호 <input value="shown-1"></label>`,
          ],
          "고칠 수 있는 칸의 인증번호": [code],
          "표의 제목만 OTP 인 칸": [
            `<table><tr><th>OTP</th><td><input value="123456"></td></tr></table>`,
          ],
          "끼워진 화면의 잠긴 인증번호": [
            `<iframe srcdoc='<div><p>7자리 인증코드</p><input readonly value="1234567"></div>' style="width:400px;height:200px"></iframe>`,
          ],
          "한 글자씩 나눈 인증번호": [
            `<div>인증번호 입력<br>${`<input maxlength="1" size="1" value="1">`.repeat(6)}</div>`,
          ],
          "한 글자씩 나눈 주민등록번호": [
            `<div>주민등록번호<br>${`<input maxlength="1" size="1" value="1">`.repeat(6)}</div>`,
          ],
          "인증번호 받기 단추 옆의 주민등록번호 앞자리": [
            `<table><tr><th>주민등록번호 앞 6자리</th><td><input value="900101"><button>인증번호 받기</button></td></tr></table>`,
          ],
          "인증번호 받기 단추 옆의 글자로 보이는 비밀번호": [
            `<table><tr><th>비밀번호</th><td><input value="482913"><button>인증번호 받기</button></td></tr></table>`,
          ],
          "카드 번호": [`<label>카드 번호 <input value="${CARD}"></label>`],
          "네 칸으로 나눈 카드 번호": [
            `<div><b>카드번호</b>${`<input size="4" value="4111">`.repeat(4)}</div>`,
          ],
          "두 칸으로 나눈 주민등록번호": [
            `<div><b>주민등록번호</b><input value="900101"> - <input type="password"></div>`,
          ],
          "이름 없는 칸의 카드 번호": [`<input value="${CARD}">`],
          "등본의 표에 글로 적힌 주민등록번호": [
            `<table><tr><td>홍길동</td><td>900101-1234567</td></tr></table>`,
          ],
          "옆 칸의 날짜와 붙어 있는 주민등록번호": [
            `<table><tr><td>900101-1234567</td><td>2020-01-01</td></tr></table>`,
          ],
          "앞 칸의 순번과 붙어 있는 주민등록번호": [
            `<table><tr><td>1</td><td>900101-1234567</td></tr></table>`,
          ],
          "빈칸으로 나눈 주민등록번호": [`<p>홍길동 900101 1234567</p>`],
          "전각 줄표로 나눈 주민등록번호": [`<p>홍길동 900101－1234567</p>`],
          "앞뒤를 다른 요소로 나눠 적은 주민등록번호": [
            `<p>주민등록번호 <span>900101</span> <b>-</b> <span>1234567</span></p>`,
          ],
          "앞뒤를 줄이 바뀐 다른 요소로 나눠 적은 주민등록번호": [
            `<p>주민등록번호 <span>900101</span>\n              <span>1234567</span></p>`,
          ],
          "이름표와 앞자리가 한 요소에 있고 뒷자리만 나눠 적은 주민등록번호": [
            `<p><span>주민등록번호 900101-</span><span>1234567</span></p>`,
          ],
          "나눠 적은 번호와 옆 칸의 숫자가 붙어 있는 주민등록번호": [
            `<table><tr><td><span>900101</span><b>-</b><span>1234567</span></td><td>2020</td></tr></table>`,
          ],
          "나눠 적은 번호와 앞 칸의 순번이 붙어 있는 주민등록번호": [
            `<table><tr><td>12</td><td><span>900101</span><b>-</b><span>1234567</span></td></tr></table>`,
          ],
          "한 글자씩 다른 요소에 적은 주민등록번호": [
            `<p>${Array.from("900101-1234567", (each) => `<span>${each}</span>`).join("")}</p>`,
          ],
          "줄을 바꿔 한 글자씩 칸에 적은 주민등록번호": [
            `<table><tr>${Array.from("900101-1234567", (each) => `<td>${each}</td>`).join("\n  ")}</tr></table>`,
          ],
          "줄표 없이 한 글자씩 칸에 적은 주민등록번호": [
            `<table><tr>${cells("9001011234568")}</tr></table>`,
          ],
          "양식에 이름표 없이 한 글자씩 적은 번호": [
            `<form><label>이름 <input value="가상"></label><table><tr>${cells("2010013999999")}</tr></table></form>`,
          ],
          "이름표 옆에 한 글자씩 적은 2020년 10월 뒤의 주민등록번호": [
            `<table><tr><th>주민등록번호</th>${cells("2010013234568")}</tr></table>`,
          ],
          "제목에만 이름이 있고 한 글자씩 적은 외국인등록번호": [
            `<h1>외국인등록번호 확인</h1><table><tr>${cells("2010015234568")}</tr></table>`,
          ],
          "한 글자씩 적은 주민등록번호가 있는 점수표": [
            `<table><tr>${cells("0001021004803")}</tr><tr>${cells("9001011234568")}</tr></table>`,
          ],
          "한 글자 순번 옆에 칸으로 나눈 번호": [
            `<table><tr><td>1</td>${cells("2010013234568")}</tr></table>`,
          ],
          "이름 칸으로 떨어진 한 글자 순번과 번호": [
            `<table><tr><td>1</td><td>홍길동</td>${cells("2010013234568")}</tr></table>`,
          ],
          "다른 줄의 짧은 등급만 있는 번호": [
            `<table><tr><td>A</td></tr><tr><td>B</td></tr><tr>${cells("2010013234568")}</tr></table>`,
          ],
          "끼워진 화면에 이름표 없이 한 글자씩 적은 번호": [
            `<p>주민등록번호</p>${frame(SAME)}`,
            { [SAME]: `<table><tr>${cells("2010013234568")}</tr></table>` },
          ],
          "shadow DOM 안에 이름표와 함께 한 글자씩 적은 번호": [
            `<div><template shadowrootmode="open"><b>주민등록번호</b> ${cells("2010013234568", "i")}</template></div>`,
          ],
          "긴 들여쓰기 뒤에 뒷자리가 오는 주민등록번호": [
            `<p><span>900101</span><span>${" ".repeat(60)}1234567</span></p>`,
          ],
          "줄표 없이 붙여 쓴 주민등록번호": [`<p>9001011234568</p>`],
          "검증 숫자가 맞지 않는 2020년 10월 뒤의 주민등록번호": [
            `<p>2010013234568</p>`,
          ],
          "전각 숫자로 적은 주민등록번호": [
            `<p>９００１０１－１２３４５６７</p>`,
          ],
          "shadow root 바로 아래에 적힌 주민등록번호": [
            `<div><template shadowrootmode="open">900101-1234567</template></div>`,
          ],
          "상자가 없는 요소 안의 주민등록번호": [
            `<p><span style="display:contents">900101-1234567</span></p>`,
          ],
          "끼워진 화면에 글로 적힌 주민등록번호": [
            `<iframe srcdoc="<p>900101-1234567</p>" style="width:400px;height:200px"></iframe>`,
          ],
          "shadow DOM 안에 글로 적힌 주민등록번호": [
            `<div><template shadowrootmode="open"><p>900101-1234567</p></template></div>`,
          ],
          "카드 유효기간": [
            `<input type="month" autocomplete="cc-exp" value="2030-12">`,
          ],
          "shadow DOM 안의 카드 번호": [
            `<div><template shadowrootmode="open">${card}</template></div>`,
          ],
        }),
    );

    await t.test(
      "비밀번호 보기를 켜면 이름으로 알 수 없는 칸이라도 찍지 않고, 읽기도 그 값을 주지 않는다",
      async () => {
        const secret = "shown-secret-1";
        const toggle = async () => {
          await page.locator("input").evaluate((el: HTMLInputElement) => {
            el.type = "text";
          });
        };
        await open(`<input type="password" aria-label="PW" value="${secret}">`);
        assert.equal(await shot(), "찍힘");
        await toggle();
        assert.equal(await shot(), "secret_visible");
        assert.ok(!JSON.stringify(await look(false)).includes(secret));

        // 화면을 읽은 뒤에 생긴 칸도 기억한다
        await open(`<main></main>`);
        await look(false);
        await page.evaluate((value) => {
          document.querySelector("main")!.innerHTML =
            `<input type="password" aria-label="PW" value="${value}">`;
        }, secret);
        await toggle();
        assert.equal(await shot(), "secret_visible");
      },
    );

    await t.test(
      "찍는 사이에 비밀번호 보기를 켜면 찍은 사진을 버린다",
      async () => {
        await open(`<input type="password" aria-label="PW" value="shown-1">`);
        const send = session.send.bind(session);
        session.send = (async (method: string, params: never) => {
          const result = await send(method as never, params);
          if (method === "Page.captureScreenshot")
            await page.locator("input").evaluate((el: HTMLInputElement) => {
              el.type = "text";
            });
          return result;
        }) as never;
        try {
          assert.equal(await shot(), "secret_visible");
        } finally {
          session.send = send;
        }
      },
    );

    await t.test(
      "끼워진 화면은 출처가 달라도 안을 확인해, 비밀값이 드러난 것이 보일 때만 막는다",
      async () => {
        const plain = `<p>안내</p><input aria-label="검색" value="외투">`;
        await expectAll("찍힘", {
          "같은 사이트": [frame(SAME), { [SAME]: plain }],
          "다른 사이트": [frame(OTHER), { [OTHER]: plain }],
          "숨은 다른 사이트의 카드 번호": [
            frame(OTHER, "visibility:hidden"),
            { [OTHER]: card },
          ],
        });
        await expectAll("secret_visible", {
          "같은 사이트의 카드 번호": [frame(SAME), { [SAME]: card }],
          "다른 사이트의 카드 번호": [frame(OTHER), { [OTHER]: card }],
          "두 겹 안의 카드 번호": [
            frame(SAME),
            { [SAME]: frame(OTHER), [OTHER]: card },
          ],
          "글로 끼운 화면의 카드 번호": [
            `<iframe srcdoc='${card}' style="width:400px;height:200px"></iframe>`,
          ],
        });
      },
    );

    const inputs = new TabInputs(
      session.send.bind(session) as unknown as Command,
      {},
      async () => {},
      async () => true,
    );
    session.on("Runtime.bindingCalled", (params) =>
      inputs.event("Runtime.bindingCalled", params),
    );
    const typing = `<label>인증번호 <input></label>`;
    const locked = (value: string) =>
      `<label>인증번호 <input readonly value="${value}"></label>`;
    const type = async (...texts: string[]) => {
      await page.locator("input").first().focus();
      for (const text of texts) await inputs.run({ type: "text", text });
    };
    /** 화면을 읽고 찍은 결과다. 코드를 주면 그 값과 "찍힘", 주지 않으면 "가림" 과 "secret_visible" 이다. */
    const seen = async (value: string) => {
      const { page: read } = await look(false);
      const codes = read!.elements.flatMap((row) => row.shown_code ?? []);
      const told = JSON.stringify(read).includes(value);
      assert.equal(told, codes.includes(value));
      return [told ? value : "가림", await shot()];
    };
    const HIDDEN = ["가림", "secret_visible"];

    await t.test(
      "사용자가 넣은 인증번호는 칸을 잠그거나 새로 그리거나 다음 문서에 보여도 주지도 찍지도 않는다",
      async () => {
        const lock = () =>
          page.locator("input").evaluate((el: HTMLInputElement) => {
            el.readOnly = true;
          });
        // 한 글자씩 치다 지우고 다시 친 번호다
        await open(typing);
        await type(..."48290");
        await inputs.run({ type: "key", key: "Backspace" });
        await type("1", "3");
        assert.equal(await page.locator("input").inputValue(), "482913");
        await lock();
        assert.deepEqual(await seen("482913"), HIDDEN);
        await page.evaluate((html) => {
          document.querySelector("label")!.outerHTML = html;
        }, locked("482913"));
        assert.deepEqual(await seen("482913"), HIDDEN);
        await open(locked("482 913"));
        assert.deepEqual(await seen("482 913"), HIDDEN);

        // 소문자로 붙여넣은 번호를 사이트가 대문자로 바꿔 바로 잠근다
        await open(
          `<label>인증번호 <input oninput="this.value = this.value.toUpperCase(); this.readOnly = true"></label>`,
        );
        await type("a7k2qx");
        assert.deepEqual(await seen("A7K2QX"), HIDDEN);

        // 문자 메시지를 통째로 붙여넣으면 사이트가 숫자만 남기고 잠근다
        await open(
          `<label>인증번호 <input oninput="this.value = this.value.replace(/\\D/g, ''); this.readOnly = true"></label>`,
        );
        await type(
          "[Web발신] [본인인증] 본인확인 인증번호 [315901]를 화면에 입력해 주세요. 타인에게 알려주지 마세요.",
        );
        assert.equal(await page.locator("input").inputValue(), "315901");
        assert.deepEqual(await seen("315901"), HIDDEN);

        // 가운데를 고친 번호는 친 차례와 달라, 지켜보는 화면이 알린 칸의 값으로 안다
        await open(typing);
        await inputs.watch();
        await type("660155");
        await page
          .locator("input")
          .evaluate((el: HTMLInputElement) => el.setSelectionRange(2, 3));
        await inputs.run({ type: "text", text: "9" });
        await open(locked("669155"));
        assert.deepEqual(await seen("669155"), HIDDEN);

        // shadow DOM 과 하위 도메인의 끼워진 화면에 넣은 번호다
        await open(
          `<div id=host></div><script>host.attachShadow({mode:"open"}).innerHTML="${typing}"</script>`,
        );
        await type("330718");
        await lock();
        assert.deepEqual(await seen("330718"), HIDDEN);
        await open(frame(SAME), { [SAME]: typing });
        await inputs.watch();
        const inner = page.frameLocator("iframe").locator("input");
        await inner.focus();
        await inputs.run({ type: "text", text: "515023" });
        await inner.evaluate((el: HTMLInputElement) =>
          el.setSelectionRange(0, 1),
        );
        await inputs.run({ type: "text", text: "8" });
        assert.equal(await inner.inputValue(), "815023");
        await open(locked("815023"));
        assert.deepEqual(await seen("815023"), HIDDEN);
      },
    );

    await t.test(
      "사이트가 띄운 코드는 앞에서 휴대폰 번호를 넣었거나 그 칸을 다시 써도 주고, 끼워진 화면에 있으면 주지 않는다",
      async () => {
        await open(`<label>휴대폰 <input></label>`);
        await inputs.watch();
        await type(..."01012345678");
        await page.evaluate(() => {
          const input = document.querySelector("input")!;
          input.previousSibling!.textContent = "인증번호 ";
          input.value = "902817";
          input.readOnly = true;
        });
        assert.deepEqual(await seen("902817"), ["902817", "찍힘"]);
        // 눌러 보기만 한 칸이다
        await page.locator("input").focus();
        await inputs.watch();
        assert.deepEqual(await seen("902817"), ["902817", "찍힘"]);
        await open(locked("1364319"));
        assert.deepEqual(await seen("1364319"), ["1364319", "찍힘"]);

        await open(frame(SAME), {
          [SAME]: `<div><p>인증번호</p><input type="tel" readonly value="740193"></div>`,
        });
        assert.deepEqual(await seen("740193"), HIDDEN);
      },
    );

    await t.test(
      "서버가 넣은 비밀번호를 사이트가 코드 칸에 다시 보여도 코드로 주지도 찍지도 않는다",
      async () => {
        filledValues.note("7391pw");
        await open(locked("7391PW".toLowerCase()));
        const { page: read } = await look(false);
        const [row] = read!.elements;
        assert.equal(row.shown_code, undefined);
        assert.equal(row.value_withheld, true);
        assert.ok(!JSON.stringify(filledValues.mask(read)).includes("7391pw"));
        assert.equal(await shot(), "secret_visible");
      },
    );

    await t.test(
      "서버가 넣은 비밀번호가 화면 어디에든 보이거나 보이는지 확인하지 못하면 찍지 않고, 가려졌거나 보이지 않으면 찍는다",
      async () => {
        const password = "synthetic-pw-8xY";
        filledValues.note(password);
        const shadow = (mode: string) =>
          `<div id="host"></div><script>host.attachShadow({mode:"${mode}"}).innerHTML="<p>${password}</p>"</script>`;
        await expectAll("찍힘", {
          "넣은 값이 없는 화면": [`<p>안녕하세요</p><input value="hong">`],
          "점으로 가려진 칸": [
            `<input type="password" value="${password}"><input style="-webkit-text-security:disc" value="${password}">`,
          ],
          "보이지 않는 칸": [
            `<input style="display:none" value="${password}"><input style="visibility:hidden" value="${password}">`,
          ],
          "숨은 다른 사이트": [
            frame(OTHER, "visibility:hidden"),
            { [OTHER]: `<p>${password}</p>` },
          ],
        });
        await expectAll("secret_visible", {
          "화면 글": [`<p>비밀번호 ${password} 가 틀렸어요</p>`],
          "나눠 그린 글": [`<p>synthetic-<b>pw</b>-8xY</p>`],
          "스타일로 그린 글": [
            `<style>p::before{content:attr(data-v)}</style><p data-v="${password}"></p>`,
          ],
          "이름 없는 글 칸": [`<input value="${password}">`],
          "아이디 칸": [`<label>아이디 <input value="${password}"></label>`],
          "글 상자": [`<textarea>${password}</textarea>`],
          "고르기 칸": [`<select><option>${password}</option></select>`],
          "단추 이름": [`<input type="button" value="${password}">`],
          "안내 글": [`<input placeholder="${password}">`],
          "비밀번호 칸의 안내 글": [
            `<input type="password" placeholder="${password}">`,
          ],
          "shadow DOM": [shadow("open")],
          "닫힌 shadow DOM": [shadow("closed")],
          "같은 사이트의 끼워진 화면": [
            frame(SAME),
            { [SAME]: `<input value="${password}">` },
          ],
          "두 겹 안의 다른 사이트": [
            frame(SAME),
            { [SAME]: frame(OTHER), [OTHER]: `<p>${password}</p>` },
          ],
          "body 가 둘인 화면": [
            `<p>${password}</p><script>document.documentElement.append(document.createElement("body"))</script>`,
          ],
        });

        // 처음 값이 아니라 지금 칸에 든 값으로 본다
        await open(`<label>아이디 <input value="hong"></label>`);
        assert.equal(await shot(), "찍힘");
        await page.locator("input").fill(password);
        assert.equal(await shot(), "secret_visible");

        await open("<p>안녕하세요</p>");
        const send = session.send.bind(session);
        session.send = ((method: string, params: never) =>
          method === "DOMSnapshot.captureSnapshot"
            ? Promise.reject(new Error("읽지 못함"))
            : send(method as never, params)) as never;
        try {
          assert.equal(await shot(), "secret_visible");
        } finally {
          session.send = send;
        }
      },
    );

    // 멈춘 화면이 남아 뒤의 화면을 열지 못하므로 마지막에 둔다
    await t.test(
      "보이는 끼워진 화면이 답하지 않아 확인하지 못하면 찍지 않는다",
      async () => {
        await open(frame(OTHER), {
          [OTHER]: `<p>안내</p><script>onmessage = () => { for (;;); }</script>`,
        });
        assert.equal(await shot(), "찍힘");
        await page.evaluate(() => frames[0].postMessage("stop", "*"));
        assert.equal(await shot(), "secret_visible");
      },
    );
  },
);
