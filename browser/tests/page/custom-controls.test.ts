import assert from "node:assert/strict";
import test from "node:test";
import { chromium, selectors } from "playwright-core";
import {
  elementSelector,
  pageExpression,
  selectorEngine,
} from "../../service/page/page-read.ts";
import { limits } from "../../service/page/read-values.ts";

type Row = {
  ref: string;
  label: string;
  kind: string;
  pressable: boolean;
  effect?: string;
  human_only?: boolean;
  reason?: string;
  toggle?: boolean;
  radio?: boolean;
  checked?: boolean;
};

const options = (labels: string[]) =>
  `<div role="listbox">${labels.map((label) => `<div role="option">${label}</div>`).join("")}</div>`;
const combo = (text: string) => `<div role="combobox">${text}</div>`;
const period = (text: string, attrs = "") =>
  `<div aria-haspopup="dialog" aria-expanded="false" style="cursor:pointer" ${attrs}>${text}</div>`;
/** 역할도 초점도 없이 스크립트로만 누르기를 받는 칸이다. 사람에게는 손 모양으로만 보인다. */
const plain = (text: string, attrs = "") =>
  `<div style="cursor:pointer" ${attrs}>${text}</div>`;
const icon =
  '<svg aria-hidden="true" width="16" height="16"><path d="M1 4l7 7 7-7"/></svg>';
const calendar = (count: number) =>
  `<div role="grid" style="display:grid;grid-template-columns:repeat(7,40px)">${Array.from({ length: count }, (_, i) => `<div role="gridcell" ${i === 6 ? 'aria-disabled="true"' : ""}>${i + 1}일</div>`).join("")}</div>`;

test(
  "Chromium에서 날짜와 기간, 목록을 읽고 번호로 고른다",
  { skip: !process.env.TEST_CHROMIUM },
  async (t) => {
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    t.after(() => browser.close());
    const engine = "foscustomcontrols";
    await selectors.register(
      engine,
      { content: selectorEngine() },
      { contentScript: true },
    );
    const page = await browser.newPage();
    await page.route("https://example.org/", (route) =>
      route.fulfill({ contentType: "text/html", body: "<!doctype html>" }),
    );
    await page.goto("https://example.org/");
    const read = async (purchaseAssigned = false) =>
      (await page.evaluate(
        pageExpression({ op: "read", purchaseAssigned }),
      )) as { elements: Row[]; elements_truncated: boolean };
    const labels = async (purchaseAssigned = false) =>
      (await read(purchaseAssigned)).elements.map(({ label }) => label);
    const target = (row: Row, purchaseAssigned = false) =>
      page.locator(
        elementSelector(engine, {
          op: "locate",
          intent: "click",
          effect: "write",
          aim: true,
          purchaseAssigned,
          ref: row.ref,
          kind: row.kind,
          label: row.label,
        }),
      );
    const press = async (label: string) => {
      const row = (await read()).elements.find((each) => each.label === label);
      assert.ok(row?.pressable, label);
      await target(row).click();
    };

    await t.test(
      "숨긴 파일 칸의 이름표와 기간 칸이 함께 있어도 둘 다 읽고 다른 이름표는 세지 않는다",
      async () => {
        await page.setContent(
          `${period("2026년 3월")}<label for="file">이력서 올리기</label><input id="file" type="file" hidden><label for="name">이름</label><input id="name">`,
        );
        assert.deepEqual(await labels(), [
          "2026년 3월",
          "이력서 올리기",
          "이름",
        ]);
      },
    );

    await t.test("기간을 열고 시작월 목록에서 월을 고른다", async () => {
      await page.setContent(`${period(`2026년 3월 ${icon} 현재 ${icon}`, 'aria-label="조회 기간" onclick="picker.hidden=false"')}
      <div role="dialog" id="picker" hidden>
        <button role="combobox" aria-expanded="false" onclick="months.hidden=false">시작월</button>
        <div role="listbox" id="months" hidden><div role="option" onclick="result.value=this.textContent">4월</div></div>
      </div><output id="result"></output>`);
      assert.deepEqual(await labels(), ["조회 기간"]);
      await press("조회 기간");
      await press("시작월");
      await press("4월");
      assert.equal(await page.locator("output").textContent(), "4월");
    });

    await t.test("달력의 날짜와 목록 상자에만 번호가 붙는다", async () => {
      await page.setContent(calendar(31));
      const days = (await read()).elements;
      assert.ok(days.find(({ label }) => label === "5일")?.pressable);
      assert.equal(days.find(({ label }) => label === "7일")?.pressable, false);
      await page.setContent(calendar(27) + '<div role="gridcell">3일</div>');
      assert.deepEqual(await labels(), []);
      await page.setContent(`<span id="picker-name">종목</span><div role="combobox" aria-labelledby="picker-name" onclick="choices.hidden=false">종목 선택</div>
      <div role="listbox" id="choices" hidden><div role="option">가상 종목</div></div>`);
      await press("종목");
      assert.deepEqual(await labels(), ["종목", "가상 종목"]);
    });

    await t.test(
      "사람이 눌러 여는 칸이면 글의 모양과 꾸밈에 상관없이 번호가 붙는다",
      async () => {
        for (const [html, label] of [
          [period("2026.12.01 ~ 현재"), "2026.12.01 ~ 현재"],
          // 끝월을 특정 월로 고르면 표기가 바뀐다
          [
            period(`2026년 3월 ${icon} 2026년 11월 ${icon}`),
            "2026년 3월 2026년 11월",
          ],
          [period("2026.03 - 2026.11 (9개월)"), "2026.03 - 2026.11 (9개월)"],
          [period(`가상전자 ${icon}`), "가상전자"],
          [
            plain(`<img alt="" width="20" height="20"><b>가상전자</b>`),
            "가상전자",
          ],
          [plain('<img alt="가상페이" width="40" height="20">'), "가상페이"],
          [
            `<style>.open::after{content:"▾"}</style>${plain("정렬", 'class="open"')}`,
            "정렬",
          ],
          [`<x-view>${combo(`지역 ${icon}`)}</x-view>`, "지역"],
          [
            '<label style="cursor:pointer"><input type="radio" style="display:none">신용카드</label>',
            "신용카드",
          ],
        ]) {
          await page.setContent(`${html}<button>조회</button>`);
          assert.deepEqual(await labels(), [label, "조회"]);
        }
      },
    );

    await t.test(
      "누를 수 없거나 이미 번호가 있는 요소는 다시 세지 않는다",
      async () => {
        for (const [html, ...expected] of [
          ["<div>설명</div>"],
          [plain(icon)],
          [plain("숨긴 칸", "hidden")],
          [plain("화면 낭독기에서 뺀 칸", 'aria-hidden="true"')],
          [
            plain(
              '안을 볼 수 없는 칸 <span><template shadowrootmode="open">안내</template></span>',
            ),
          ],
          [`<button>담기 ${plain("안쪽 글")}</button>`, "담기 안쪽 글"],
          [plain("카드 <button>찜</button>"), "찜"],
          [combo('<span tabindex="0">다른 값</span>')],
          [
            '<label style="cursor:pointer"><input type="radio">보이는 칸</label>',
            "보이는 칸",
          ],
          [plain("<span>겉</span> <span>속</span>"), "겉 속"],
          [combo('<input aria-label="검색어">'), "검색어"],
        ]) {
          await page.setContent(`${html}<button>조회</button>`);
          assert.deepEqual(await labels(), [...expected, "조회"]);
        }
      },
    );

    await t.test("역할 없는 칸을 눌러 종목을 바꾼다", async () => {
      await page.setContent(`${plain(`<span id="now">가상전자</span> ${icon}`, 'onclick="list.hidden=false"')}
        <div id="list" hidden>${["가상전자 우선", "가상화학"].map((name) => plain(name, 'onclick="now.textContent=this.textContent;list.hidden=true"')).join("")}</div>`);
      await press("가상전자");
      assert.deepEqual(await labels(), [
        "가상전자",
        "가상전자 우선",
        "가상화학",
      ]);
      await press("가상화학");
      assert.deepEqual(await labels(), ["가상화학"]);
    });

    await t.test(
      "역할 없는 결제수단 글자는 번호가 붙고, 결제를 확정하는 글자는 버튼처럼 사람 몫이다",
      async () => {
        const methods = ["신용카드", "가상페이", "휴대폰 결제"];
        await page.setContent(`<h2>결제 수단</h2>
          ${methods.map((name) => plain(name, 'onclick="result.value=this.textContent"')).join("")}
          ${plain("12,000원 결제하기", 'id="pay"')}<output id="result"></output>`);
        const rows = (await read()).elements;
        assert.deepEqual(
          rows.map(({ label, human_only, reason }) => [
            label,
            human_only,
            reason,
          ]),
          [
            ...methods.map((name) => [name, undefined, undefined]),
            ["12,000원 결제하기", true, "payment"],
          ],
        );
        assert.equal(await target(rows.at(-1)!).count(), 0);
        await press("가상페이");
        assert.equal(await page.locator("output").textContent(), "가상페이");

        // 구매를 맡긴 탭에서는 이름이 같은 버튼과 표시가 같다. 돈이 나가는지는 비서가 답하고 Control Plane 이 승인을 확인한다
        const marks = async (html: string) => {
          await page.setContent(`<h2>결제 수단</h2>${html}`);
          return (await read(true)).elements.map(
            ({ label, human_only, effect }) => [label, human_only, effect],
          );
        };
        for (const name of ["결제하기", "신용카드", "계좌이체", "송금하기"])
          assert.deepEqual(
            await marks(plain(name)),
            await marks(`<button>${name}</button>`),
          );
      },
    );

    await t.test(
      "비밀 칸이 있거나 역할 없는 숫자 키패드가 뜬 화면에서는 번호를 붙이지 않는다",
      async () => {
        await page.setContent(
          `<input type="password" aria-label="비밀번호">${plain("가입")}`,
        );
        assert.deepEqual(await labels(), ["비밀번호"]);
        const keys = Array.from("4917305826", (key) => plain(key)).join("");
        await page.setContent(`<p>여섯 자리를 누르세요</p>${keys}`);
        assert.deepEqual(await labels(), []);
        assert.deepEqual(await labels(true), []);
        // 두 자리 수까지 있는 날짜와 좌석은 키패드가 아니다
        const days = Array.from({ length: 28 }, (_, day) => String(day + 1));
        await page.setContent(days.map((day) => plain(day)).join(""));
        assert.deepEqual(await labels(), days);
      },
    );

    await t.test(
      "기존 목록 선택지는 화면의 용도가 달라도 번호가 붙는다",
      async () => {
        const examples = [
          [true, "<h1>상품</h1>", ["작은 크기", "큰 크기"]],
          [false, "<button>주문하기</button>", ["파란색", "노란색"]],
          [
            false,
            '<form><input type="password" aria-label="비밀번호"><button>로그인</button></form>',
            ["서울", "부산"],
          ],
          [
            false,
            '<form><label>비밀번호<input type="password"></label><button>가입</button></form>',
            ["1월", "2월"],
          ],
          [false, "<p>정렬</p>", ["구매 많은 순", "최근 순"]],
        ] as const;
        for (const [purchase, html, expected] of examples) {
          await page.setContent(`${html}${options([...expected])}`);
          const original = (await read(purchase)).elements.filter(({ label }) =>
            expected.some((name) => name === label),
          );
          assert.deepEqual(
            original.map(({ label }) => label),
            [...expected],
          );
          await page.setContent(
            `${html}${options([...expected])}${period("3개월")}`,
          );
          const current = (await read(purchase)).elements.filter(({ label }) =>
            expected.some((name) => name === label),
          );
          assert.deepEqual(current, original);
        }
      },
    );

    await t.test("조작 직전에 화면과 조작 대상을 다시 확인한다", async () => {
      await page.setContent(combo("지역"));
      const [row] = (await read()).elements;
      assert.equal(await target(row).count(), 1);
      assert.deepEqual(await labels(true), ["지역"]);
      assert.equal(await target(row, true).count(), 1);
      await page.setContent(combo("지역") + '<input type="password">');
      assert.equal(await target(row).count(), 0);

      await page.setContent(
        period(`2026년 3월 현재 ${icon}`, 'aria-label="조회 기간"'),
      );
      const [range] = (await read()).elements;
      assert.equal(await target(range).count(), 1);
      await page
        .locator("svg")
        .first()
        .evaluate((shape) => {
          shape.outerHTML = "<button>지우기</button>";
        });
      assert.deepEqual(await labels(), ["지우기"]);
      assert.equal(await target(range).count(), 0);
    });

    await t.test(
      "긴 표에서는 기존 단추를 먼저 담고 팝업의 선택 칸도 보여 준다",
      async () => {
        const table = (withControls: boolean) =>
          `<table>${Array.from({ length: limits.MAX_ELEMENTS }, (_, index) => `<tr><td>${withControls ? combo(`선택 ${index}`) : "값"}</td><td><button>행 열기 ${index}</button></td></tr>`).join("")}</table>`;
        await page.setContent(table(false));
        const original = await labels();
        await page.setContent(table(true));
        assert.deepEqual(await labels(), original);
        assert.equal((await read()).elements_truncated, true);
        await page.setContent(
          `${table(false)}<div role="dialog" style="position:fixed;top:20px;left:20px;background:white">${combo("팝업의 선택")}</div>`,
        );
        assert.ok((await labels()).includes("팝업의 선택"));
      },
    );

    await t.test("날짜가 많은 팝업에서도 기존 단추가 모두 남는다", async () => {
      const inputs = Array.from(
        { length: limits.MAX_ELEMENTS + 1 },
        (_, index) => `<input aria-label="조건 ${index}">`,
      ).join("");
      const popup = (withDays: boolean) =>
        `<div role="dialog" style="position:fixed;top:20px;left:20px;background:white">
          <button>이전 달</button>${withDays ? calendar(31) : ""}
          <button>적용</button><button>닫기</button>
        </div>`;
      const buttons = async () =>
        (await read()).elements
          .filter(
            ({ kind, label }) => kind === "button" && !/^\d+일$/.test(label),
          )
          .map(({ label }) => label);

      const pageBeforePopup = `<button>조회</button>${inputs}`;
      await page.setContent(pageBeforePopup + popup(false));
      const original = await buttons();
      assert.deepEqual(original, ["조회", "이전 달", "적용", "닫기"]);

      await page.setContent(pageBeforePopup + popup(true));
      assert.deepEqual(await buttons(), original);
      assert.ok(
        (await read()).elements.some(
          ({ label, pressable }) => label === "5일" && pressable,
        ),
      );
      assert.equal((await read()).elements_truncated, true);
    });

    await t.test(
      "뒤쪽 화면이 버튼으로 가득 차도 뜬 달력의 날짜를 모두 담고, 기존 버튼은 날짜 수까지만 뺀다",
      async () => {
        const names = Array.from(
          { length: limits.MAX_ELEMENTS + 20 },
          (_, index) =>
            `메뉴 ${String.fromCodePoint(0xac00 + index * 28)}${String.fromCodePoint(0xb098 + index * 28)}`,
        );
        const buttons = names.map((name) => `<button>${name}</button>`);
        const popup = (inner: string) =>
          `<div role="dialog" style="position:fixed;top:0;left:0;background:white">${inner}</div>`;
        const days = Array.from({ length: 31 }, (_, index) => `${index + 1}일`);
        const split = async () => {
          const all = await labels();
          const shown = all.filter((label) => days.includes(label));
          return { all, shown, kept: all.filter((each) => /^메뉴/.test(each)) };
        };

        await page.setContent(
          buttons.join("") + popup(`${calendar(31)}<button>적용</button>`),
        );
        const full = await split();
        assert.deepEqual(full.shown, days);
        assert.ok(full.all.includes("적용"));
        assert.equal(full.all.length, limits.MAX_ELEMENTS);
        assert.deepEqual(
          full.kept,
          names.slice(0, limits.MAX_ELEMENTS - days.length - 1),
        );

        // 앞 화면에 깔린 날짜가 있으면 기존 버튼보다 먼저 자리를 내준다
        const room = limits.MAX_ELEMENTS - days.length;
        await page.setContent(
          calendar(31) + buttons.slice(0, room).join("") + popup(calendar(31)),
        );
        const both = await split();
        assert.deepEqual(both.shown, days);
        assert.deepEqual(both.kept, names.slice(0, room));

        // 두 달을 함께 띄워도 기존 버튼을 더 빼지 않는다
        await page.setContent(
          buttons.join("") + popup(calendar(31) + calendar(31)),
        );
        assert.equal(
          (await split()).kept.length,
          limits.MAX_ELEMENTS - days.length,
        );
      },
    );

    await t.test(
      "누를 것이 많은 상품 화면에 뜬 창에서 이름에 구매가 든 고르는 칸도 번호가 붙는다",
      async () => {
        const goods = Array.from(
          { length: limits.MAX_ELEMENTS + 1 },
          (_, index) => `<button>상품 ${index}</button>`,
        ).join("");
        await page.setContent(
          `${goods}<div role="dialog" style="position:fixed;top:0;left:0;background:white">${combo("구매 옵션")}${plain("구매 수량")}</div>`,
        );
        const all = await labels();
        assert.ok(all.includes("구매 옵션"));
        assert.ok(all.includes("구매 수량"));
      },
    );

    await t.test(
      "선택지를 안에 품은 칸은 열기 전에는 칸에, 열면 선택지마다 번호가 붙는다",
      async () => {
        for (const handler of [
          'onclick="now.textContent=this.textContent"',
          "",
        ]) {
          const items = ["가상전자 우선", "가상화학"]
            .map((name) => `<li ${handler}>${name}</li>`)
            .join("");
          await page.setContent(
            plain(
              `<span id="now">가상전자</span><ul id="list" hidden>${items}</ul>`,
              "onclick=\"list.hidden=false;if(event.target.tagName==='LI')now.textContent=event.target.textContent\"",
            ),
          );
          assert.deepEqual(await labels(), ["가상전자"]);
          await press("가상전자");
          // 항목 밖에 자기 이름이 있는 칸은 연 뒤에도 남는다. 항목마다 따로 눌리는 것이 분명하면 항목만 센다
          const opened = await labels();
          if (!handler) assert.match(opened.shift()!, /^가상전자/);
          assert.deepEqual(opened, ["가상전자 우선", "가상화학"]);
          await press("가상화학");
          assert.equal(await page.locator("#now").textContent(), "가상화학");
        }
        // 안쪽 항목을 눌러도 바깥 칸이 함께 눌리므로 바깥의 이름도 본다. 옆 항목의 이름은 보지 않는다
        const marks = async (html: string) => {
          await page.setContent(html);
          return (await read(true)).elements.map(({ label, human_only }) => [
            label,
            human_only,
          ]);
        };
        assert.deepEqual(
          await marks(
            plain("<ul><li>상품</li><li>금액</li></ul><b>송금하기</b>"),
          ),
          [
            ["상품 금액 송금하기", true],
            ["상품", true],
            ["금액", true],
          ],
        );
        assert.deepEqual(
          await marks(plain("<ul><li>신용카드</li><li>계좌이체</li></ul>")),
          [
            ["신용카드", undefined],
            ["계좌이체", true],
          ],
        );
      },
    );

    await t.test(
      "누르면 눌릴 수 있는 것 가운데 하나라도 결제를 확정하는 이름이면 사람 몫이다",
      async () => {
        const long = "주문 상품과 배송 안내를 모두 확인했습니다. ".repeat(6);
        for (const html of [
          plain('<img alt="결제하기" width="90" height="30">'),
          `<span id="pay-name" hidden>결제하기</span>${plain("다음", 'aria-labelledby="pay-name"')}`,
          plain("다음", 'title="결제하기"'),
          plain("<div>총 12,000원</div><div>결제하기</div>"),
          plain("총 12,000원<br>결제하기"),
          plain(`<p>${long}</p><p>결제하기</p>`),
          plain('<div>안내</div><div aria-label="결제하기">다음</div>'),
          plain("<div>받는 분</div><div>송금하기</div>"),
        ]) {
          await page.setContent(html);
          const rows = (await read()).elements;
          assert.deepEqual(
            rows.map(({ human_only, reason }) => [human_only, reason]),
            [[true, "payment"]],
            html,
          );
          assert.equal(await target(rows[0]).count(), 0, html);
        }
        for (const text of [
          "<div>신용카드</div><div>3개월</div>",
          "주문<br>내역",
        ]) {
          await page.setContent(plain(text));
          assert.equal((await read()).elements[0].human_only, undefined, text);
        }
        // 안쪽 항목을 눌러도 눌리는 바깥 칸의 이름이 두 줄이어도 같다
        await page.setContent(
          plain(
            "<ul><li>상품</li><li>금액</li></ul><div>주문</div><div>확정</div>",
          ),
        );
        assert.ok((await read()).elements.every((row) => row.human_only));
      },
    );

    const split = (way: string) =>
      `<div style="display:flex;flex-direction:${way}"><span>주문</span><span>확정</span></div>`;
    for (const html of [
      "주문<br>확정",
      "Place<br>Order",
      "confirm<br>transfer",
      "총 12,000원<br>주문<br>확정<br>안내",
      split("row"),
      split("column"),
    ])
      await t.test(
        `확정하는 이름을 나눠 적은 칸도 사람 몫이다: ${html}`,
        async () => {
          await page.setContent(plain(html));
          assert.deepEqual(
            (await read()).elements.map(({ reason }) => reason),
            ["payment"],
          );
        },
      );

    await t.test(
      "역할 없는 요소로 만든 비밀번호 키패드는 어떻게 놓여도 번호를 붙이지 않는다",
      async () => {
        const digits = Array.from("4917305826");
        const rows = (cell: (key: string) => string, box = "div") =>
          [0, 3, 6, 9]
            .map(
              (at) =>
                `<${box}>${digits
                  .slice(at, at + 3)
                  .map(cell)
                  .join("")}</${box}>`,
            )
            .join("");
        const key = (name: string) => plain(name);
        const wrapped = (name: string) =>
          `<div><div>${plain(name)}</div></div>`;
        const bare = (name: string) => `<span>${name}</span>`;
        const guide = "<div>비밀번호 6자리</div>";
        for (const pad of [
          rows(key),
          rows(wrapped),
          plain(rows(bare)),
          rows(bare).replaceAll("<div>", '<div style="cursor:pointer">'),
          plain(rows((name) => `<p>${name}</p>`)),
        ]) {
          // 다른 곳의 두 자리 수가 판정을 풀지 않는다
          await page.setContent(
            `<main>${plain("10")}${plain("20개씩 보기")}</main><section>${guide}<div>${pad}</div>${plain("닫기")}</section>`,
          );
          for (const assigned of [false, true])
            assert.deepEqual(
              await labels(assigned),
              ["10", "20개씩 보기", "닫기"],
              pad,
            );
        }
      },
    );

    // 순서를 섞은 숫자 열 개다
    const digits = Array.from("4917305826");
    const image = (name: string) =>
      `<img alt="${name}" style="display:inline-block;width:20px;height:20px">`;
    const keysOf = (cell: (name: string) => string) =>
      digits.map(cell).join("");
    const plainKeys = keysOf((name) => plain(name));
    for (const [shape, pad] of [
      ["숫자 그림", keysOf((name) => plain(image(name)))],
      [
        "이름표와 svg 그림",
        keysOf((name) => plain(icon, `aria-label="${name}"`)),
      ],
      ["빈 요소가 붙은 숫자", keysOf((name) => plain(`${name}<span></span>`))],
      ["남은 시간이 함께 있는 키", `<div>45</div>${plainKeys}`],
      [
        "분과 초를 나눠 적은 시간이 함께 있는 키",
        `<p><b>02</b>:<b>59</b></p>${plainKeys}`,
      ],
      ["숫자 그림 열 개를 감싼 상자", plain(keysOf(image))],
      ["숫자 그림과 남은 시간을 감싼 상자", plain(`<b>45</b>${keysOf(image)}`)],
    ])
      await t.test(
        `역할 없는 키패드에 번호를 붙이지 않는다: ${shape}`,
        async () => {
          await page.setContent(`<p>여섯 자리</p><div>${pad}</div>`);
          for (const assigned of [false, true])
            assert.deepEqual(await labels(assigned), []);
        },
      );
    for (const [shape, extra, left] of [
      ["00 키", "00", []],
      ["10 버튼", "10", ["10"]],
    ] as const)
      await t.test(
        `역할 없는 키패드에 ${shape} 칸이 함께 있어도 숫자 키에는 번호를 붙이지 않는다`,
        async () => {
          for (const order of [
            plainKeys,
            [..."1234567890"].map((name) => plain(name)).join(""),
          ])
            for (const pad of [order + plain(extra), plain(extra) + order]) {
              await page.setContent(`<div>${pad}</div>`);
              assert.deepEqual(await labels(), left);
            }
        },
      );

    await t.test(
      "달력과 쪽 번호, 수량을 고르는 역할 없는 칸에는 그대로 번호가 붙는다",
      async () => {
        const range = (from: number, to: number) =>
          Array.from({ length: to - from + 1 }, (_, at) => String(from + at));
        const cells = (names: string[]) =>
          names.map((name) => plain(name)).join("");
        for (const groups of [
          // 앞달의 끝과 다음 달의 첫머리가 함께 있는 달력
          [range(29, 31), range(1, 30), range(1, 11)],
          // 지난 날짜는 누를 수 없는 달과 그 다음 달
          [range(5, 31), range(1, 30)],
          // 달력 옆의 인원과 쪽 번호
          [range(1, 31), range(0, 5)],
          [range(1, 10), range(1, 5)],
          [range(1, 12), ["-", "1", "+"]],
        ]) {
          await page.setContent(
            groups.map((names) => `<div>${cells(names)}</div>`).join(""),
          );
          assert.deepEqual(await labels(), groups.flat(), groups.join(" / "));
        }
        await page.setContent(
          `<div>${range(1, 31)
            .map((name, at) => (at % 6 ? plain(name) : `<div>${name}</div>`))
            .join("")}</div>`,
        );
        assert.equal((await labels()).length, 25);
      },
    );

    await t.test(
      "항목을 여럿 품은 카드는 항목 밖에 적은 이름으로도 읽는다",
      async () => {
        await page.setContent(
          plain("<b>가상 노트북</b><ul><li>16GB</li><li>1kg</li></ul>"),
        );
        const names = await labels();
        assert.match(names[0], /^가상 노트북/);
        assert.deepEqual(names.slice(1), ["16GB", "1kg"]);
      },
    );

    await t.test(
      "늘 떠 있는 메뉴의 역할 없는 칸은 본문의 버튼을 밀어내지 않는다",
      async () => {
        const body = Array.from(
          { length: limits.MAX_ELEMENTS + 1 },
          (_, index) => `<button>담기 ${index}</button>`,
        ).join("");
        const menu = Array.from({ length: 40 }, (_, index) =>
          plain(`분류 ${index}`),
        ).join("");
        await page.setContent(body);
        const before = await labels();
        await page.setContent(
          `${body}<div style="position:fixed;top:0;left:0;background:white">${menu}</div>`,
        );
        assert.deepEqual(await labels(), before);
      },
    );

    await t.test(
      "숨긴 체크 칸과 라디오의 이름표는 켜졌는지 함께 준다",
      async () => {
        const choice = (type: string, name: string, more = "") =>
          `<label style="cursor:pointer"><input type="${type}" name="pay" style="display:none" ${more}>${name}</label>`;
        await page.setContent(
          choice("radio", "신용카드", "checked") +
            choice("radio", "가상페이") +
            choice("checkbox", "약관 동의"),
        );
        const states = async () =>
          (await read()).elements.map(({ label, toggle, radio, checked }) => [
            label,
            toggle,
            radio,
            checked,
          ]);
        assert.deepEqual(await states(), [
          ["신용카드", true, true, true],
          ["가상페이", true, true, false],
          ["약관 동의", true, undefined, false],
        ]);
        await page.getByText("가상페이").click();
        await page.getByText("약관 동의").click();
        assert.deepEqual(await states(), [
          ["신용카드", true, true, false],
          ["가상페이", true, true, true],
          ["약관 동의", true, undefined, true],
        ]);
      },
    );
  },
);
