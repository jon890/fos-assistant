// 양식(form)은 안에 든 칸의 name 과 id 를 자기 속성으로 내놓는다. 칸 이름이 DOM 속성 이름과 같아도 비서의 읽기, 로그인 요약, 사진 검사가
// 끝나고, 겹치지 않는 이름일 때와 같은 결과를 주는지 실제 Chromium 으로 확인한다. TEST_CHROMIUM 이 없으면 건너뛴다.

import assert from "node:assert/strict";
import { test } from "node:test";
import { type CDPSession, chromium } from "playwright-core";
import { loginForm } from "../../service/login/login-form.ts";
import {
  loginScreenExpression,
  loginScreenSource,
} from "../../service/login/login-screen.ts";
import { pageExpression } from "../../service/page/page-read.ts";
import { photoExpression } from "../../service/page/photo-check.ts";
import { screenParts } from "../../service/page/screen-parts.ts";

/** 식 하나를 기다리는 상한이다. 끝나지 않는 반복은 Chromium 이 이때 멈추고 오류로 답한다. */
const LIMIT_MS = 2_000;

const SITE = "https://shop.example.org/";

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
  "요소마다 로그인 명령": `(() => {
    const screen = ${loginScreenSource};
    const { elements, timeOrigin } = screen(null);
    return elements.map((row) =>
      ["keep", "markKeep", "locate", "focused", "box", "choose", "focus"].map((op) =>
        screen({ ...row, op, origin: timeOrigin, dialog: true })));
  })()`,
  "요소마다 비서의 조작": `(() => {
    document.addEventListener("submit", (event) => event.preventDefault(), true);
    const page = (command) => ${pageExpression({ op: "@" }).replace('{"op":"@"}', "command")};
    return page(null).elements.flatMap((row) =>
      ["locate", "cover", "focus", "paragraph", "safe", ...(row.href ? [] : ["click"])].map((op) => {
        const { el, ...rest } = page({ op, ref: row.ref, kind: row.kind, label: row.label, ...(op === "safe" ? { effect: row.effect, text: "3" } : {}) });
        return rest;
      }));
  })()`,
};

/** 읽기를 끝나지 않게 하거나, 오류로 끝내거나, 결과를 바꾸던 이름이다. */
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
  "nextElementSibling",
  "previousElementSibling",
  "nextSibling",
  "previousSibling",
  "childNodes",
  "nodeType",
  "checkVisibility",
  "hasAttribute",
  "scrollIntoView",
  "isContentEditable",
  "classList",
  "clientHeight",
  "scrollHeight",
  "scrollTop",
  // 양식에는 없고 단추나 칸에만 있는 속성이다. 단추 역할을 맡은 양식에서 읽으면 칸이 나온다
  "value",
  "type",
  "form",
  "disabled",
  "readOnly",
  "labels",
  "href",
  "checked",
];

/** 열 개보다 적어 비밀 칸 옆에 있을 때만 키패드로 보는 단추 묶음이다. */
const KEYPAD =
  '<div class="pad"><button type="button">1</button><button type="button">2</button><button type="button">3</button><button type="button">확인</button></div>';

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
  "이체 제목 바로 뒤의 양식": (field) =>
    `<h1>이체</h1><form>${field}<input name="to" value="홍길동"><button>확인</button></form>`,
  "메뉴 제목 아래 목록에 든 양식": (field) =>
    `<h3>이체</h3><ul><li><a href="/transfer">이체</a></li><li><form>${field}찾기</form></li></ul><h3>조회</h3><h3>카드</h3>`,
  "숨긴 라디오가 양식 바로 아래에 있는 주문서": (field) =>
    `<form action="/order">${field}<input type="radio" name="way" style="display:none">카드<p>합계 0원</p><button>결제하기</button></form>`,
  "비밀번호 양식 앞뒤의 키패드": (field) =>
    `<div>${KEYPAD}<form>${field}<input type="password" name="secret"></form>${KEYPAD}</div>`,
  "금액 단위가 옆 양식에 적힌 결제 화면": (field) =>
    `<div><p>합계 0원</p><button>결제하기</button></div><div><input name="due" value="12"><form>${field}만원</form></div>`,
  "결제 단추인 양식": (field) =>
    `<div><p>합계 0원</p><form role="button" tabindex="0">${field}결제하기</form></div><button>좌석</button>`,
  "단추, 라디오, 스위치, 탭인 양식": (field) =>
    `<form role="button" aria-expanded="false" aria-haspopup="listbox">${field}펼치기</form><form role="radio" aria-checked="true">${field}하나</form>
     <form role="switch" aria-checked="false">${field}알림</form><div role="tablist"><form role="tab">${field}첫째</form></div>
     <form role="link" onclick="void 0">${field}이동</form><form role="button">${field}닫기</form>`,
  "키마다 양식인 키패드": (field) =>
    `<div>${Array.from({ length: 10 }, (_, key) => `<form role="button">${field}${key}</form>`).join("")}</div>`,
  "편집기인 양식과 편집기를 품은 양식": (field) =>
    `<form contenteditable="true" title="메모">${field}적은 글</form><form>${field}바로 적은 글<div contenteditable="true" title="본문">글</div><button type="button">첨부</button></form>`,
  "안에서 굴리는 양식": (field) =>
    `<form style="height:80px;overflow:auto">${field}<div style="height:300px">긴 글</div><button type="button">아래</button></form><div style="height:600px">다음 글</div>`,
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
  // 읽을 수 없는 주소(about:blank)에서는 모든 요소가 잠겨 차이가 드러나지 않는다
  await page.route("**/*", (route) =>
    route.fulfill({
      contentType: "text/html; charset=utf-8",
      body: "<!doctype html>",
    }),
  );
  await page.goto(SITE);
  const session = await page.context().newCDPSession(page);
  return Object.assign(session, { page });
}

async function run(
  session: CDPSession,
  expression: string,
  what: string,
  contextId?: number,
) {
  const answer = await session
    .send("Runtime.evaluate", {
      expression,
      returnByValue: true,
      contextId,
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

async function readAll(
  session: CDPSession,
  html: string,
  what: string,
  issued: Set<string>,
) {
  const values: Record<string, unknown> = {};
  for (const [read, expression] of Object.entries(READS)) {
    await show(session, html);
    const label = `${what}, ${read}`;
    const result = await run(session, expression, label);
    // show가 매번 새 양식을 만든다. 같은 화면을 다시 읽어 버튼별 식별자가 유지되는지 먼저 확인한다.
    if (result?.elements?.some((row: { submits?: unknown }) => row.submits)) {
      assert.deepEqual(await run(session, expression, label), result, label);
      for (const row of result.elements) {
        if (!row.submits) continue;
        const id = row.submits.form;
        assert.match(id, /^[a-f0-9]{32}$/, label);
        assert.ok(!issued.has(id), label);
        issued.add(id);
        // 새 양식끼리는 무작위 식별자만 버튼 번호로 맞추고 주소와 방식 등 나머지는 그대로 비교한다.
        row.submits.form = row.ref;
      }
    }
    values[read] = result;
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

// 이름과 식의 조합이 많아 화면마다 따로 시간을 잰다
for (const [screen, html] of Object.entries(SCREENS))
  test(
    `칸 이름이 DOM 속성 이름과 같아도 겹치지 않는 이름일 때와 같은 결과를 준다: ${screen}`,
    { skip: !process.env.TEST_CHROMIUM, timeout: 60_000 },
    async (t) => {
      const session = await open(t);
      const field = (name: string) =>
        html(`<input type="hidden" name="${name}">`);
      const issued = new Set<string>();
      const plain = await readAll(session, field("plain"), "plain", issued);
      for (const name of NAMES)
        assert.deepEqual(
          await readAll(session, field(name), name, issued),
          plain,
          name,
        );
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

test(
  "비밀번호 양식 옆의 키패드는 칸 이름이 이웃 요소의 속성 이름과 같아도 비서가 누르지 못한다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 30_000 },
  async (t) => {
    const session = await open(t);
    for (const name of [
      "plain",
      "nextElementSibling",
      "previousElementSibling",
    ])
      for (const side of ["뒤", "앞"]) {
        const form = `<form><input type="hidden" name="${name}"><input type="password"></form>`;
        await show(
          session,
          `<main>${side === "뒤" ? form + KEYPAD : KEYPAD + form}</main>`,
        );
        const { elements } = await run(session, READS["읽기"], name);
        const keys = elements.filter(
          (row: { kind: string }) => row.kind === "button",
        );
        assert.equal(keys.length, 4);
        for (const { label, delegatable, effect } of keys)
          assert.deepEqual(
            { delegatable, effect },
            { delegatable: undefined, effect: "locked" },
            `${name}, 키패드가 양식 ${side}, ${label}`,
          );
      }
  },
);

test(
  "읽은 뒤에 붙은 양식의 shadow DOM 비밀번호 칸이 글자로 바뀌면 칸 이름이 nodeType 이어도 사진을 찍지 않는다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 30_000 },
  async (t) => {
    const session = await open(t);
    for (const name of ["plain", "nodeType"]) {
      await show(session, "<p>안내</p>");
      await run(session, READS["읽기"], name);
      await run(
        session,
        `(() => {
          const form = document.createElement("form");
          form.innerHTML = '<input type="hidden" name="${name}"><div></div>';
          const root = form.querySelector("div").attachShadow({ mode: "open" });
          root.innerHTML = '<input type="password" value="synthetic">';
          document.body.append(form);
          globalThis.shownField = root.querySelector("input");
          return true;
        })()`,
        name,
      );
      await run(session, `shownField.type = "text"; true`, name);
      const { safe } = await run(session, photoExpression, name);
      assert.equal(safe, false, name);
    }
  },
);

test(
  "끼워진 화면에서 옮겨 온 양식의 shadow DOM 비밀번호 칸이 글자로 바뀌어도 사진을 찍지 않는다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 30_000 },
  async (t) => {
    const session = await open(t);
    // 읽기는 화면마다 격리된 실행 공간에서 돈다. 끼워진 화면에서 먼저 읽힌 요소는 바깥 문서의 Element 가 아니다
    const world = async (frameId: string) =>
      (
        await session.send("Page.createIsolatedWorld", {
          frameId,
          worldName: "fos-read",
        })
      ).executionContextId;
    const { frameTree } = await session.send("Page.getFrameTree");
    for (const name of ["plain", "nodeType", "querySelectorAll"]) {
      await show(session, `<p>안내</p><iframe></iframe>`);
      await run(
        session,
        `(() => {
          const inner = document.querySelector("iframe").contentDocument;
          inner.body.innerHTML = '<form><input type="hidden" name="${name}"><div></div></form>';
          const root = inner.querySelector("div").attachShadow({ mode: "open" });
          root.innerHTML = '<input type="password" value="synthetic">';
          globalThis.movedForm = inner.querySelector("form");
          globalThis.shownField = root.querySelector("input");
          return true;
        })()`,
        name,
      );
      const { frameTree: now } = await session.send("Page.getFrameTree");
      const [child] = now.childFrames ?? [];
      const inner = await world(child.frame.id);
      const top = await world(frameTree.frame.id);
      await run(session, READS["읽기"], name, inner);
      await run(session, READS["읽기"], name, top);
      await run(session, "document.body.append(movedForm); true", name);
      await run(session, `shownField.type = "text"; true`, name);
      const { safe } = await run(session, photoExpression, name, top);
      assert.equal(safe, false, name);
    }
  },
);

test(
  "칸 이름이 querySelectorAll 이어도 로그인 양식의 제출 단추를 찾는다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 30_000 },
  async (t) => {
    const session = await open(t);
    const found = [];
    for (const name of ["plain", "querySelectorAll"]) {
      await show(
        session,
        `<form><input type="hidden" name="${name}"><input name="user"><button>로그인</button></form>`,
      );
      const { ok, enter, x, y } = await run(
        session,
        `(${loginForm.toString()})({ op: "submit", n: 0 })`,
        name,
      );
      found.push({ ok, enter, x, y });
    }
    assert.equal(found[0].enter, false);
    assert.deepEqual(found[1], found[0]);
  },
);

test(
  "로그인 단추와 유지 선택이 양식이고 칸 이름이 closest, getAttribute 여도 원격 화면의 로그인 제출을 한 번 알린다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 30_000 },
  async (t) => {
    const session = await open(t);
    for (const name of ["plain", "closest", "getAttribute"]) {
      await show(
        session,
        `<input name="user" value="synthetic-id"><input type="password" value="synthetic">
         <form role="switch" aria-checked="true" data-fos-keep><input type="hidden" name="${name}">로그인 유지</form>
         <form role="button" id="go"><input type="hidden" name="${name}">로그인</form>`,
      );
      await run(
        session,
        `globalThis.sent = []; globalThis.fosTest = (value) => sent.push(value);
         (${loginForm.toString()})({ op: "watch", binding: "fosTest" })`,
        name,
      );
      // Playwright 의 locator.click 도 이런 이름에서 오류로 끝나 좌표로 누른다
      const { x, y } = await run(
        session,
        `Element.prototype.getBoundingClientRect.call(document.getElementById("go")).toJSON()`,
        name,
      );
      await session.page.mouse.click(x + 5, y + 5);
      const sent: string[] = await run(session, "sent", name);
      assert.equal(sent.length, 1, name);
      const [address, keep, values] = sent[0].split("\n");
      assert.deepEqual([address, keep], [SITE, "keep:1"], name);
      const { username, password } = JSON.parse(values);
      assert.deepEqual(
        [username, password],
        ["synthetic-id", "synthetic"],
        name,
      );
    }
  },
);

test(
  "칸 이름이 양식의 속성 이름과 같아도 확정 단추가 양식을 보내는 실제 주소와 방식을 준다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 60_000 },
  async (t) => {
    const session = await open(t);
    const submits = async (form: string) => {
      await show(
        session,
        `<h2>결제 수단</h2><label><input type="radio" checked>카드</label>${form}`,
      );
      const { elements } = await run(session, pageExpression(), form);
      const submission = elements.at(-1).submits;
      if (!submission) return;
      const { form: identity, ...details } = submission;
      assert.match(identity, /^[a-f0-9]{32}$/);
      return details;
    };
    for (const name of ["plain", "action", "method", "target"])
      assert.deepEqual(
        await submits(
          `<form method="post" action="/next#top"><input type="hidden" name="${name}" value="1"><button>결제하기</button></form>`,
        ),
        { url: SITE + "next", method: "post", target: "" },
        name,
      );
    assert.deepEqual(
      await submits(
        `<form action="/next"><button formaction="/pay" formmethod="post" formtarget="_top">결제하기</button></form>`,
      ),
      { url: SITE + "pay", method: "post", target: "_top" },
    );
    // 양식을 보내지 않는 단추에는 양식의 값을 준다. 스크립트가 그 양식을 보낼 수 있다
    assert.deepEqual(
      await submits(
        `<form method="post" action="/next"><button type="button" formaction="/pay">결제하기</button></form>`,
      ),
      { url: SITE + "next", method: "post", target: "" },
    );
    assert.equal(await submits("<button>결제하기</button>"), undefined);
  },
);
