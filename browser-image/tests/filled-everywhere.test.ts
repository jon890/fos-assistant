// 사이트가 넣은 비밀번호를 어느 자리에 다시 보여도 서비스의 답에 남지 않는지, 칸을 정하지 않고 모든 글을 훑어 본다.

import assert from "node:assert/strict";
import test from "node:test";
import { FilledValues } from "../service/filled-values.ts";
import { until } from "./live-browser.ts";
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

test("답에 새 칸이 생겨도 저절로 가리고, 서비스가 만든 번호는 비밀번호와 겹쳐도 그대로 둔다", () => {
  const filled = new FilledValues();
  filled.note("1234");
  assert.deepEqual(
    filled.mask({
      ref: "e1234",
      document: "1234.5",
      tabs: [{ id: "A1234" }],
      elements: [{ id: "x1234", 새칸: { 안: ["1234"] } }],
    }),
    {
      ref: "e1234",
      document: "1234.5",
      tabs: [{ id: "A1234" }],
      elements: [{ id: "x[가린 값]", 새칸: { 안: ["[가린 값]"] } }],
    },
  );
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
