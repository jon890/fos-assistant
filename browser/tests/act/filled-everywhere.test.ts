// 사이트가 넣은 비밀번호를 어느 자리에 다시 보여도 서비스의 답에 남지 않는지, 칸을 정하지 않고 모든 글을 훑어 본다.

import assert from "node:assert/strict";
import test from "node:test";
import { FilledValues } from "../../service/act/filled-values.ts";
import { until } from "../support/live-browser.ts";
import { desk } from "./dialog-desk.ts";
import {
  attribute,
  everywhere,
  left,
  script,
  SHAPES,
} from "./filled-screens.ts";

test(
  "넣은 비밀번호를 화면의 모든 자리에 다시 보여도 서비스의 어느 답에도 네 글자 이상의 조각이 남지 않는다",
  {
    skip: !process.env.TEST_CHROMIUM,
    timeout: 180_000,
  },
  async (t) => {
    const { live, go, read, act, fresh, timed } = await desk(t);
    for (const [shape, password] of Object.entries(SHAPES)) {
      await fresh();
      await live.remember(password);
      const clean = (answer: unknown, where: string) =>
        assert.deepEqual(left(answer, password), [], `${shape}, ${where}`);
      // 이름과 제목이 잘리는 자리에도 걸리게 앞에 다른 글을 둔다
      for (const before of ["", "가".repeat(74), "가".repeat(36)]) {
        const where = `앞에 ${before.length}자`;
        live.pages.set("/p", everywhere(password, before));
        const moved = await go("p");
        assert.equal(moved.answer.ok, true, where);
        clean(moved.answer, where + ", 이동");
        const seen = (await read()).answer;
        assert.equal(seen.ok, true, where);
        assert.match(JSON.stringify(seen), /가린 값/);
        // 판단 모델로 가는 입력칸 설명에도 비밀번호가 든 이름표가 있어야 이 화면이 그 칸을 확인한다
        assert.ok(
          seen.result.page.login_context.fields.some((field) =>
            /가린 값/.test(field.context.join()),
          ),
          where,
        );
        clean(seen, where + ", 읽기");
        clean((await timed("screen.tabs", {})).answer, where + ", 탭 목록");
        const pressed = (await act(seen, ["누르기"])).answer;
        assert.equal(pressed.ok, true, `${shape}, ${JSON.stringify(pressed)}`);
        clean(pressed, where + ", 누르기");
      }
      live.pages.set(
        "/p",
        `<p>글</p><button onclick="alert(${attribute(script(password))})">창</button>
<iframe srcdoc="${attribute(everywhere(password))}" width="600" height="900"></iframe>`,
      );
      await go("p");
      const framed = (await read()).answer;
      clean(framed, "끼워진 화면");
      clean((await act(framed, ["창"], {}, "write", 6000)).answer, "창");
      live.pages.set(
        "/screen",
        `<title>${attribute(password)}</title><p>글</p>`,
      );
      const screen = await live.screen();
      await go("screen?" + encodeURIComponent(password));
      await until(async () =>
        screen.events.some((event) =>
          JSON.stringify(event).includes("가린 값"),
        ),
      );
      clean(screen.events, "원격 화면");
      await screen.close();
    }
  },
);

test(
  "이름이 서로 다른 비밀번호인 단추 둘은 가린 이름이 같아 누르기를 거절하고, 하나만 남은 화면을 다시 읽으면 누른다",
  {
    skip: !process.env.TEST_CHROMIUM,
    timeout: 60_000,
  },
  async (t) => {
    const { live, go, read, act, fresh } = await desk(t);
    await fresh();
    const names = [SHAPES.글자만, SHAPES.숫자만];
    for (const name of names) await live.remember(name);
    const button = (name: string) =>
      `<button onclick="document.title='눌림 ' + this.dataset.n" data-n="${names.indexOf(name)}">${name}</button>`;
    live.pages.set("/p", names.map(button).join(""));
    await go("p");
    const refused = await act((await read()).answer, ["[가린 값]"]);
    assert.equal(refused.answer.code, "page_changed");
    const title = async () => (await read()).answer.result!.page.title;
    assert.equal(await title(), "");
    for (const [at, name] of names.entries()) {
      live.pages.set("/p", button(name));
      await go("p");
      const pressed = await act((await read()).answer, ["[가린 값]"]);
      assert.equal(pressed.answer.ok, true, JSON.stringify(pressed.answer));
      assert.equal(await title(), "눌림 " + at);
    }
  },
);

test("답에 새 칸이 생겨도 저절로 가리고, 서비스가 만든 번호는 비밀번호와 겹쳐도 그대로 둔다", () => {
  const filled = new FilledValues();
  filled.note("1234");
  assert.deepEqual(
    filled.mask({
      ref: "e1234",
      document: "1234.5",
      tabs: [{ id: "A1234" }],
      marked: ["B1234"],
      event: { id: "C1234", 글: "1234" },
      changed_radios: [{ id: "a1234", label: "1234" }],
      elements: [{ id: "x1234", 새칸: { 안: ["1234"] } }],
    }),
    {
      ref: "e1234",
      document: "1234.5",
      tabs: [{ id: "A1234" }],
      marked: ["B1234"],
      event: { id: "C1234", 글: "[가린 값]" },
      changed_radios: [{ id: "a1234", label: "[가린 값]" }],
      elements: [{ id: "x[가린 값]", 새칸: { 안: ["[가린 값]"] } }],
    },
  );
});

test("한 화면에서 가린 이름이 겹치면 다시 읽을 때까지 되돌리지 않는다", () => {
  const filled = new FilledValues();
  filled.note("first-pw");
  filled.note("other-pw");
  const read = (...labels: string[]) =>
    filled.mask({ elements: labels.map((label) => ({ label })) });
  const back = () => filled.restore({ label: "[가린 값]" }).label;
  read("first-pw", "other-pw", "first-pw");
  assert.throws(back, /page_changed/);
  // 요소를 읽은 답이 아니면 하나로 정하지 않는다
  filled.mask({ label: "other-pw" });
  assert.throws(back, /page_changed/);
  read("first-pw", "first-pw");
  assert.equal(back(), "first-pw");
});

test("요소를 다시 찾는 칸은 안의 글을 가려 내보내고 되돌아오면 원래 글로 바꾼다", () => {
  const filled = new FilledValues();
  filled.note('a"b\\c');
  const proof = JSON.stringify(["a", 'a"b\\c', "https://a.test/" + 'a"b\\c']);
  const effect = "link:" + proof;
  const click_key = JSON.stringify(["button", 'a"b\\c', effect]);
  const masked = filled.mask({ effect, click_key });
  assert.equal(
    masked.effect,
    'link:["a","[가린 값]","https://a.test/hidden-value"]',
  );
  assert.ok(!masked.click_key.includes("b\\\\"), masked.click_key);
  assert.deepEqual(
    filled.restore({
      effect: masked.effect,
      clickMatch: { key: masked.click_key },
    }),
    { effect, clickMatch: { key: click_key } },
  );
});

test("문서 원문으로 내보내는 바이트에서도 넣은 비밀번호를 가린다", () => {
  const filled = new FilledValues();
  filled.note("한글pw12");
  const html = Buffer.from("<p>한글pw12 는 틀렸습니다</p>").toString("base64");
  const { htmlBase64 } = filled.mask({ htmlBase64: html });
  assert.equal(
    Buffer.from(htmlBase64, "base64").toString(),
    "<p>hidden-value 는 틀렸습니다</p>",
  );
});

test("문서 원문에 기호를 HTML 이나 주소의 꼴로 바꿔 적은 비밀번호도 가리고, 다른 글은 그대로 둔다", () => {
  const value = `a&b"c<한'1`;
  const filled = new FilledValues();
  filled.note(value);
  const numbered = (form: (code: number) => string) =>
    Array.from(value, (each) => form(each.codePointAt(0)!)).join("");
  for (const written of [
    value,
    "a&amp;b&quot;c&lt;한&apos;1",
    "a&amp;b&#34;c&lt;&#54620;&#x27;1",
    numbered((code) => `&#${code};`),
    numbered((code) => `&#x00${code.toString(16).toUpperCase()};`),
    encodeURIComponent(value),
  ]) {
    const html = `<p>R&amp;D ${written} 한글 &#54620;</p>`;
    const { htmlBase64 } = filled.mask({
      htmlBase64: Buffer.from(html).toString("base64"),
    });
    assert.equal(
      Buffer.from(htmlBase64, "base64").toString(),
      "<p>R&amp;D hidden-value 한글 &#54620;</p>",
      written,
    );
  }
});
