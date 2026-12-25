// 양식(form)은 안에 든 칸의 name 과 id 를 자기 속성으로 내놓는다. 칸 이름이 DOM 속성 이름과 같아도 비서의 읽기, 로그인 요약, 사진 검사가
// 끝나고, 겹치지 않는 이름일 때와 같은 결과를 주는지 실제 Chromium 으로 확인한다. TEST_CHROMIUM 이 없으면 건너뛴다.

import assert from "node:assert/strict";
import { test } from "node:test";
import { type CDPSession, chromium } from "playwright-core";
import { loginScreenExpression } from "../service/login-screen.ts";
import { pageExpression } from "../service/page-read.ts";
import { photoExpression } from "../service/photo-check.ts";
import { screenParts } from "../service/screen-parts.ts";

/** 식 하나를 기다리는 상한이다. 끝나지 않는 반복은 Chromium 이 이때 멈추고 오류로 답한다. */
const LIMIT_MS = 2_000;

const READS = {
  읽기: pageExpression(),
  "칸 값을 담는 읽기": pageExpression({ op: "read", fieldValues: true }),
  "끼워진 화면의 읽기": pageExpression({ op: "read", inner: true }),
  "구매를 맡긴 읽기": pageExpression({ op: "read", purchaseAssigned: true }),
  "로그인 요약": loginScreenExpression(),
  "인증 칸을 찾는 로그인 요약": loginScreenExpression({
    op: "digest",
    refs: ["e1", "e2", "e3"],
    authRefs: ["e2", "e3"],
  }),
  "덮은 창 찾기": pageExpression({
    op: "cover",
    ref: "e1",
    kind: "button",
    label: "뒤",
  }),
  "사진 검사": photoExpression,
};

/** 읽기를 끝나지 않게 하거나 오류로 끝내던 이름이다. */
const NAMES = [
  "parentElement",
  "assignedSlot",
  "id",
  "tagName",
  "closest",
  "matches",
  "contains",
  "getAttribute",
  "getBoundingClientRect",
  "getClientRects",
  "getRootNode",
  "querySelector",
  "querySelectorAll",
  "innerText",
  "textContent",
  "shadowRoot",
  "elements",
  "children",
];

/** 이름을 줄 칸(hidden)을 양식에 넣은 화면이다. */
const SCREENS: Record<string, (field: string) => string> = {
  "로그인 양식": (field) =>
    `<h2>로그인</h2><form method="post" action="/login">${field}<label>아이디 <input name="user"></label><input type="password" name="secret">
     <button>로그인</button><p>안내</p><div role="button">간편 로그인</div></form><div><button>1</button></div>`,
  "검색 양식": (field) =>
    `<form action="/search">${field}<input type="search" name="q" value="가나"><button>검색</button><div><span role="button">필터</span> 옆 글</div>
     <table><tr><th>이름</th><td><input name="title" value="hello"></td></tr></table><details><summary>더 보기</summary>안쪽</details></form>`,
  "화면을 덮은 양식": (field) =>
    `<button>뒤</button><form style="position:fixed;inset:0;background:#fff">${field}<div role="dialog"><button type="button">닫기</button>
     <input name="code" value="12"></div></form>`,
  "0원 결제 양식": (field) =>
    `<form action="/order">${field}<p>합계 0원</p><button>결제하기</button><button type="button" role="tab">좌석</button></form><button>다른 상품</button>`,
  "이름 없는 단추가 한 줄로 놓인 양식": (field) =>
    `<form style="display:flex">${field}${'<button type="button" style="width:40px;height:40px"></button>'.repeat(11)}</form>`,
  "대화 상자인 양식과 메뉴 제목": (field) =>
    `<form role="dialog" aria-label="안내" onclick="void 0">${field}<h2>안내</h2><div role="radio" aria-checked="true">하나</div></form>
     <h3>이체</h3><ul><li><a href="/transfer">이체</a></li></ul><h3>조회</h3><h3>카드</h3>`,
};

async function open(t: { after(work: () => Promise<void>): void }) {
  const browser = await chromium.launch({
    executablePath: process.env.TEST_CHROMIUM,
    args: ["--no-sandbox", "--disable-dev-shm-usage"],
  });
  t.after(() => browser.close());
  const page = await browser.newPage({
    viewport: { width: 1000, height: 700 },
  });
  const session = await page.context().newCDPSession(page);
  return session;
}

async function run(session: CDPSession, expression: string, what: string) {
  const answer = await session
    .send("Runtime.evaluate", {
      expression,
      returnByValue: true,
      timeout: LIMIT_MS,
    })
    .catch((error: Error) => assert.fail(`${what}: ${error.message}`));
  assert.equal(
    answer.exceptionDetails,
    undefined,
    `${what}: ${answer.exceptionDetails?.exception?.description}`,
  );
  return answer.result.value;
}

const show = (session: CDPSession, html: string) =>
  run(
    session,
    `document.body.innerHTML = ${JSON.stringify(html)}; globalThis.fosClickNames = undefined; true`,
    "화면 넣기",
  );

async function readAll(session: CDPSession, html: string, what: string) {
  const values: Record<string, unknown> = {};
  for (const [read, expression] of Object.entries(READS)) {
    await show(session, html);
    values[read] = await run(session, expression, `${what}, ${read}`);
  }
  return values;
}

test(
  "칸 이름이 parentElement 인 로그인 양식에서 화면 읽기와 로그인 화면 요약이 끝난다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 30_000 },
  async (t) => {
    const session = await open(t);
    for (const attribute of ["name", "id"]) {
      await show(
        session,
        `<form><input ${attribute}="parentElement"><input type="password"><button>로그인</button></form>`,
      );
      for (const [read, expression] of Object.entries(READS))
        await run(session, expression, `${attribute}, ${read}`);
      const { elements } = await run(session, READS["읽기"], "요소");
      assert.deepEqual(
        elements.map((row: { label: string }) => row.label),
        [attribute === "name" ? "parentElement" : "", "", "로그인"],
      );
    }
  },
);

test(
  "칸 이름이 DOM 속성 이름과 같아도 겹치지 않는 이름일 때와 같은 결과를 준다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 120_000 },
  async (t) => {
    const session = await open(t);
    for (const [screen, html] of Object.entries(SCREENS))
      await t.test(screen, async () => {
        const field = (name: string) =>
          html(`<input type="hidden" name="${name}">`);
        const plain = await readAll(session, field("plain"), "plain");
        for (const name of NAMES)
          assert.deepEqual(
            await readAll(session, field(name), name),
            plain,
            name,
          );
      });
  },
);

test(
  "웹 컴포넌트 안의 요소와 문서에서 떼어 낸 요소에서 부모를 전과 같이 찾는다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 30_000 },
  async (t) => {
    const session = await open(t);
    for (const name of [
      "plain",
      "parentElement",
      "assignedSlot",
      "getRootNode",
    ]) {
      await show(session, `<div id="host"><b id="light">받은 글</b></div>`);
      const found = await run(
        session,
        `(() => {
          const { above, holds, near, dom } = (${screenParts.toString()})();
          const host = document.getElementById("host");
          const root = host.attachShadow({ mode: "open" });
          root.innerHTML = '<form><input name="${name}"><button>안쪽</button><slot></slot></form>';
          const [form, button, slot] = ["form", "button", "slot"].map((each) => root.querySelector(each));
          const light = document.getElementById("light");
          const loose = document.createElement("form");
          loose.innerHTML = '<input name="${name}"><i></i>';
          const inner = loose.querySelector("i");
          return {
            "단추의 부모는 양식이다": above(button) === form,
            "shadow root 바로 아래 양식의 위는 웹 컴포넌트다": dom.parent(form) === null && above(form) === host,
            "slot 으로 받은 요소의 위는 slot 이다": above(light) === slot && holds(form, light),
            "웹 컴포넌트가 안쪽 단추를 품는다": holds(host, button) && holds(document.body, button),
            "경계를 넘어 바깥 요소를 찾는다": near(button, "#host") === host,
            "떼어 낸 요소의 부모는 떼어 낸 양식이다": above(inner) === loose,
            "떼어 낸 양식의 위는 없다": above(loose) === null,
            "문서는 떼어 낸 요소를 품지 않는다": !holds(document.body, inner) && near(inner, "body") === null,
          };
        })()`,
        name,
      );
      for (const [what, ok] of Object.entries(found))
        assert.equal(ok, true, `${name}: ${what}`);
    }
  },
);
