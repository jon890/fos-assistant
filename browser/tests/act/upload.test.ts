// 비서가 고른 파일이 화면의 파일 칸에 들어가고, 받지 않는 칸이면 까닭을 돌려주고, 사본이 남지 않는지 확인한다.
// 사본의 규칙은 메모리만으로, 넣기는 실제 Chromium 과 합성 화면으로 본다. TEST_CHROMIUM 이 없으면 뒤의 것은 건너뛴다.

import assert from "node:assert/strict";
import test, { type TestContext } from "node:test";
import { parseAct } from "../../service/act/acts.ts";
import { KEEP_MS } from "../../service/act/files.ts";
import {
  MAX_COPY_BYTES,
  UploadCopies,
  type UploadFile,
  unfit,
} from "../../service/act/upload-copies.ts";
import { LiveBrowser, SHOP } from "../support/live-browser.ts";
import { RULES } from "./dialog-desk.ts";

/** Control Plane 이 한 번에 보내는 조각의 크기다. base64 로 늘어도 요청 본문의 상한(1MiB) 안이다. */
const PART = 512 * 1024;
const CONVERSATION = "101";
const ID = "0".repeat(31) + "1";
const OTHER_ID = "0".repeat(31) + "2";

const put = (
  copies: UploadCopies,
  body: Record<string, unknown>,
  bytes: Buffer,
) =>
  copies.run("file.put", {
    conversation: CONVERSATION,
    id: ID,
    name: "연습 문서.pdf",
    type: "application/pdf",
    size: bytes.length,
    offset: 0,
    dataBase64: bytes.toString("base64"),
    ...body,
  });

test("조각을 차례로 받아 한 파일로 모으고, 같은 조각을 다시 받아도 내용이 같다", () => {
  const copies = new UploadCopies();
  const part = (offset: number, text: string) =>
    put(copies, { size: 6, offset }, Buffer.from(text));
  part(0, "abc");
  assert.equal(copies.open(CONVERSATION, [ID]), null, "덜 받은 사본");
  part(0, "abc");
  assert.deepEqual(part(3, "def"), { received: 6 });
  assert.equal(
    copies.open(CONVERSATION, [ID])?.[0].buffer.toString(),
    "abcdef",
  );
});

test("빈 자리를 남기거나 크기를 넘기는 조각은 받지 않는다", () => {
  const copies = new UploadCopies();
  put(copies, { size: 6 }, Buffer.from("abc"));
  for (const [offset, text] of [
    [4, "ef"],
    [3, "defg"],
  ] as const)
    assert.throws(() => put(copies, { size: 6, offset }, Buffer.from(text)));
  assert.throws(() =>
    put(copies, { id: OTHER_ID, offset: 1 }, Buffer.from("a")),
  );
  assert.throws(
    () => put(copies, { size: MAX_COPY_BYTES + 1 }, Buffer.from("a")),
    { code: "too_large" },
  );
});

test("다른 대화가 보낸 사본은 없는 것과 같다", () => {
  const copies = new UploadCopies();
  put(copies, {}, Buffer.from("abc"));
  assert.equal(copies.open("102", [ID]), null);
  assert.throws(() => put(copies, { conversation: "102" }, Buffer.from("abc")));
});

test("쓰지 않은 사본은 10분이 지나면 지우고, 합계 상한을 넘으면 먼저 받은 것부터 지운다", () => {
  let now = 0;
  const copies = new UploadCopies(() => now);
  put(copies, {}, Buffer.from("abc"));
  now = KEEP_MS - 1;
  assert.ok(copies.open(CONVERSATION, [ID]));
  now = KEEP_MS;
  assert.equal(copies.open(CONVERSATION, [ID]), null);

  put(copies, {}, Buffer.from("abc"));
  put(copies, { id: OTHER_ID, size: MAX_COPY_BYTES }, Buffer.from("a"));
  assert.equal(copies.open(CONVERSATION, [ID]), null);
});

test("파일 칸이 받는 형식과 개수를 사람이 고를 때와 같게 본다", () => {
  const file = (name: string, mimeType: string): UploadFile => ({
    name,
    mimeType,
    buffer: Buffer.from("a"),
  });
  const pdf = file("연습.PDF", "application/pdf");
  const jpg = file("연습.jpg", "image/jpeg");
  const field = { accept: "", multiple: false, folder: false };
  for (const [accept, files, expected] of [
    ["", [pdf], null],
    [".pdf", [pdf], null],
    ["image/*", [jpg], null],
    ["image/*, .pdf", [pdf], null],
    ["image/jpeg", [jpg], null],
    ["image/jpg,image/png", [jpg], null],
    ["image/jpg", [pdf], "accept"],
    ["*/*", [pdf], null],
    // HTML 의 꼴이 아닌 낱말은 브라우저도 무시한다
    ["jpg", [pdf], null],
    ["image/*", [pdf], "accept"],
    [".hwp,.docx", [pdf], "accept"],
    ["", [pdf, jpg], "multiple"],
  ] as const)
    assert.equal(
      unfit({ ...field, accept }, [...files]),
      expected,
      `${accept} ${files.length}`,
    );
  assert.equal(
    unfit({ ...field, accept: "image/*", multiple: true }, [jpg, pdf]),
    "accept",
  );
  assert.equal(unfit({ ...field, folder: true }, [pdf]), "no_chooser");
});

test("올리기 단계는 사본의 번호가 있을 때만, 요청에 혼자 있을 때만 받는다", () => {
  const step = {
    action: "upload",
    effect: "write",
    files: [ID],
    target: { ref: "e1", kind: "input", label: "", human: false, state: "" },
  };
  const parse = (...steps: object[]) =>
    parseAct({ documentUrl: "https://a.example/", document: "1", steps });
  assert.deepEqual(parse(step)?.steps[0].files, [ID]);
  for (const files of [
    undefined,
    [],
    ["../문서"],
    ["/tmp/a"],
    Array(11).fill(ID),
  ])
    assert.equal(parse({ ...step, files }), null);
  assert.equal(parse(step, step), null);
});

interface Uploaded {
  stopped?: string;
  refused?: string;
  done?: number;
  moved?: boolean;
}

async function site(t: TestContext, pages: Record<string, string>) {
  const browser = await LiveBrowser.start();
  t.after(() => browser.stop());
  for (const [path, html] of Object.entries(pages))
    browser.pages.set(path, html);
  let next = 1;
  const read = async () => {
    const answer = await browser.call("screen.read", RULES);
    assert.ok(answer.ok, JSON.stringify(answer));
    return answer.result!;
  };
  const open = async (path: string) => {
    const moved = await browser.call("screen.navigate", {
      ...RULES,
      conversation: CONVERSATION,
      url: new URL(path, SHOP).href,
    });
    assert.ok(moved.ok, JSON.stringify(moved));
    return read();
  };
  const send = async (
    files: { name: string; type: string; body: string }[],
    conversation = CONVERSATION,
  ) => {
    const ids: string[] = [];
    for (const { name, type, body } of files) {
      const id = (next++).toString(16).padStart(32, "0");
      const bytes = Buffer.from(body);
      for (let offset = 0; offset < bytes.length; offset += PART) {
        const answer = await browser.call("file.put", {
          conversation,
          id,
          name,
          type,
          size: bytes.length,
          offset,
          dataBase64: bytes.subarray(offset, offset + PART).toString("base64"),
        });
        assert.ok(answer.ok, JSON.stringify(answer));
      }
      ids.push(id);
    }
    return ids;
  };
  const act = async (label: string, step: object) => {
    const { page, tabId } = await read();
    const element = page.elements.find((each) => each.label === label);
    assert.ok(element, `${label}: ${JSON.stringify(page.elements)}`);
    return browser.call(
      "screen.act",
      {
        ...RULES,
        conversation: CONVERSATION,
        actId: crypto.randomUUID(),
        tabId,
        documentUrl: page.url,
        document: page.document,
        steps: [
          {
            effect: "write",
            target: {
              ref: element.ref,
              kind: element.kind,
              label,
              human: false,
              state: "",
            },
            ...step,
          },
        ],
      },
      { deadline: 15_000 },
    );
  };
  const upload = async (
    label: string,
    files: { name: string; type: string; body: string }[],
  ) => {
    const answer = await act(label, {
      action: "upload",
      files: await send(files),
    });
    assert.ok(answer.ok, JSON.stringify(answer));
    return answer.result as unknown as Uploaded;
  };
  const text = async () => (await read()).page.text;
  return { browser, read, open, send, act, upload, text };
}

const PDF = { name: "연습 문서.pdf", type: "application/pdf", body: "가나다" };
const JPG = { name: "연습 사진.jpg", type: "image/jpeg", body: "jpg" };
const PNG = { name: "연습 그림.png", type: "image/png", body: "png!" };
/** 고른 파일의 이름과 내용을 화면에 적는 사이트의 코드다. 조금 늦게 읽어 사본을 지운 뒤에도 읽히는지 본다. */
const SHOW = `<p id="shown">아직 없음</p><script>
  const show = (input) => setTimeout(async () => {
    const texts = await Promise.all([...input.files].map(async (file) => file.name + "=" + (await file.text())));
    shown.textContent = "받음 " + texts.join(", ");
  }, 300);
</script>`;

test(
  "비서가 고른 파일을 파일 칸과 단추로 여는 고르기 창에 넣고, 받지 않으면 까닭을 준다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 90_000 },
  async (t) => {
    const { browser, read, open, send, act, upload, text } = await site(t, {
      "/field": `<label>첨부 <input type="file" accept=".pdf" onchange="show(this)"></label>${SHOW}`,
      "/many": `<label>사진들 <input type="file" accept="image/*" multiple onchange="show(this)"></label>${SHOW}`,
      "/button": `<button type="button" onclick="pick.click()">사진 추가</button><input id="pick" type="file" accept="image/*" style="display:none" onchange="show(this)"><button type="button">아무 일 없음</button>${SHOW}`,
      "/made": `<button type="button" onclick="const input = document.createElement('input'); input.type = 'file'; input.onchange = () => show(input); input.click()">파일 선택</button>${SHOW}`,
      "/label": `<label for="hidden">이력서 올리기</label><input id="hidden" type="file" hidden onchange="show(this)"><label for="name">이름</label><input id="name">${SHOW}`,
    });
    const shown = async (expected: string) => {
      const until = Date.now() + 5_000;
      while (Date.now() < until) if ((await text()).includes(expected)) return;
      assert.fail(`${expected}: ${await text()}`);
    };
    const element = async (label: string) =>
      (await read()).page.elements.find((each) => each.label === label) as
        | { input_type?: string; file?: object }
        | undefined;

    await t.test(
      "파일 칸에 바로 넣고 화면 읽기에 고른 파일이 보인다",
      async () => {
        await open("/field");
        assert.deepEqual((await element("첨부"))?.file, {
          accept: ".pdf",
          multiple: false,
          chosen: [],
        });
        const result = await upload("첨부", [PDF]);
        assert.equal(result.stopped, undefined, JSON.stringify(result));
        assert.equal(result.done, 1);
        await shown("받음 연습 문서.pdf=가나다");
        assert.deepEqual((await element("첨부"))?.file, {
          accept: ".pdf",
          multiple: false,
          chosen: ["연습 문서.pdf"],
        });
      },
    );

    await t.test("받지 않는 형식과 개수면 넣지 않고 까닭을 준다", async () => {
      await open("/field");
      for (const [files, refused] of [
        [[JPG], "accept"],
        [[PDF, PDF], "multiple"],
      ] as const) {
        const result = await upload("첨부", [...files]);
        assert.equal(result.stopped, "refused");
        assert.equal(result.refused, refused);
      }
      assert.match(await text(), /아직 없음/);
    });

    await t.test("여러 개를 받는 칸에 여러 파일을 넣는다", async () => {
      await open("/many");
      assert.equal((await upload("사진들", [JPG, PNG])).stopped, undefined);
      await shown("받음 연습 사진.jpg=jpg, 연습 그림.png=png!");
    });

    await t.test("보이지 않는 칸은 그 칸을 여는 단추로 넣는다", async () => {
      await open("/button");
      assert.equal((await upload("사진 추가", [JPG])).stopped, undefined);
      await shown("받음 연습 사진.jpg=jpg");
      const result = await upload("사진 추가", [PDF]);
      assert.equal(result.refused, "accept");
    });

    await t.test("누를 때 만들어지는 칸에도 넣는다", async () => {
      await open("/made");
      assert.equal((await upload("파일 선택", [PDF])).stopped, undefined);
      await shown("받음 연습 문서.pdf=가나다");
    });

    await t.test(
      "숨긴 칸의 이름표만 번호를 받아 그 이름표로 넣는다",
      async () => {
        const { page } = await open("/label");
        assert.deepEqual(
          page.elements.map((each) => each.label),
          ["이력서 올리기", "이름"],
        );
        assert.equal((await upload("이력서 올리기", [PDF])).stopped, undefined);
        await shown("받음 연습 문서.pdf=가나다");
      },
    );

    await t.test("고르기 창이 열리지 않는 단추면 그 까닭을 준다", async () => {
      await open("/button");
      const result = await upload("아무 일 없음", [JPG]);
      assert.equal(result.refused, "no_chooser");
    });

    await t.test(
      "그냥 누르기로 고르기 창을 열어도 화면이 멈추지 않는다",
      async () => {
        await open("/button");
        const pressed = await act("사진 추가", { action: "click" });
        assert.ok(pressed.ok, JSON.stringify(pressed));
        assert.equal((await upload("사진 추가", [JPG])).stopped, undefined);
        await shown("받음 연습 사진.jpg=jpg");
      },
    );

    await t.test(
      "넣은 사본은 다시 쓰지 못하고 다른 대화의 사본은 넣지 않는다",
      async () => {
        await open("/field");
        const files = await send([PDF]);
        assert.ok((await act("첨부", { action: "upload", files })).ok);
        const again = await act("첨부", { action: "upload", files });
        assert.equal(again.code, "page_changed");
        const others = await send([PDF], "102");
        const refused = await act("첨부", { action: "upload", files: others });
        assert.equal(refused.code, "page_changed");
      },
    );

    await t.test("한 번에 올리는 크기의 상한까지 넣는다", async () => {
      await open("/field");
      const [id] = await send([
        { ...PDF, body: Buffer.alloc(MAX_COPY_BYTES, "a").toString() },
      ]);
      const answer = await act("첨부", { action: "upload", files: [id] });
      assert.equal(answer.result?.done, 1, JSON.stringify(answer));
    });

    await t.test("서비스 로그에 파일 이름과 내용이 없다", () => {
      assert.doesNotMatch(browser.output, /연습|가나다/);
    });
  },
);

test(
  "고르는 창이 열리기 전에 쓰는 요청은 막고 별도 파일 칸 창은 일반 화면 조작으로 열어 넣을 수 있다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 90_000 },
  async (t) => {
    const { browser, read, open, act, upload, text } = await site(t, {
      "/needs-write": `<button type="button" onclick="fetch('/sent', { method: 'POST' }).then(() => pick.click()).catch(() => {})">파일 선택</button><input id="pick" type="file" hidden>`,
      "/sent": "<p>서버 요청</p>",
      "/popup-start": `<button type="button" onclick="window.open('/popup-field', '_blank')">첨부 창 열기</button>`,
      "/popup-field": `<label>첨부 <input type="file" accept=".pdf" onchange="show(this)"></label>${SHOW}`,
    });

    const blocked = await open("/needs-write");
    assert.equal((await upload("파일 선택", [PDF])).refused, "no_chooser");
    assert.equal((await read()).tabId, blocked.tabId);
    assert.ok(!browser.requests.includes("POST /sent"));

    const start = await open("/popup-start");
    const before = (await browser.tabs()).map(({ id }) => id);
    assert.equal((await upload("첨부 창 열기", [PDF])).refused, "no_chooser");
    assert.equal((await read()).tabId, start.tabId);
    assert.deepEqual(
      (await browser.tabs()).map(({ id }) => id),
      before,
    );

    const pressed = await act("첨부 창 열기", { action: "click" });
    assert.ok(pressed.ok, JSON.stringify(pressed));
    assert.equal(pressed.result?.done, 1);
    const until = Date.now() + 5_000;
    while (Date.now() < until) {
      const current = await read();
      if (
        current.page.url.endsWith("/popup-field") &&
        current.page.elements.some((element) => element.label === "첨부")
      )
        break;
      await new Promise((resolve) => setTimeout(resolve, 50));
    }
    const popup = await read();
    assert.notEqual(popup.tabId, start.tabId);
    assert.equal(popup.page.url, SHOP + "popup-field");
    assert.equal((await upload("첨부", [PDF])).done, 1);
    const shown = Date.now() + 5_000;
    let displayed = await text();
    while (
      Date.now() < shown &&
      !displayed.includes("받음 연습 문서.pdf=가나다")
    ) {
      await new Promise((resolve) => setTimeout(resolve, 50));
      displayed = await text();
    }
    assert.match(displayed, /받음 연습 문서.pdf=가나다/);
    assert.ok(!browser.requests.some((request) => request.startsWith("POST ")));
    assert.doesNotMatch(browser.output, /연습|가나다/);
  },
);

test(
  "파일을 넣자마자 보내는 화면이면 알리고, 고르기 창이 열리기 전에는 아무것도 보내지 않는다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 90_000 },
  async (t) => {
    const form = (inside: string, more = "") =>
      `<form action="/sent" method="post" enctype="multipart/form-data" ${more}>${inside}</form>`;
    const { browser, read, open, act, upload, text } = await site(t, {
      "/sent": "<p>보냄</p>",
      "/still": `<label>첨부 <input type="file"></label>`,
      "/auto": form(
        `<label>첨부 <input type="file" name="file" onchange="this.form.submit()"></label>`,
      ),
      "/auto-button": form(
        `<button type="button" onclick="pick.click()">사진 추가</button><input id="pick" type="file" name="file" hidden onchange="this.form.submit()">`,
      ),
      "/auto-move": `<label>첨부 <input type="file" onchange="location.href = '/sent'"></label>`,
      "/post": form(`<input name="title" value="제목"><button>게시</button>`),
      "/get": `<form action="/sent"><input name="title" value="제목"><button>게시</button></form>`,
      "/blank": form(`<button>게시</button>`, 'target="_blank"'),
      "/script": `<button type="button" onclick="fetch('/sent', { method: 'POST', body: '글' })">게시</button>`,
      "/beacon": `<button type="button" onclick="navigator.sendBeacon('/sent', '글')">게시</button>`,
      "/link": `<a href="/sent">게시</a>`,
    });
    const sent = () =>
      browser.requests.filter((each) => each.endsWith(" /sent"));

    await t.test("넣기만 한 화면에는 옮겨 갔다고 하지 않는다", async () => {
      await open("/still");
      const result = await upload("첨부", [PDF]);
      assert.equal(result.done, 1);
      assert.equal(result.moved, undefined);
    });

    for (const [path, label, request] of [
      ["/auto", "첨부", "POST /sent"],
      ["/auto-button", "사진 추가", "POST /sent"],
      ["/auto-move", "첨부", "GET /sent"],
    ] as const)
      await t.test(
        `${path}: 넣자마자 보내거나 옮겨 가면 그 사실을 함께 준다`,
        async () => {
          await open(path);
          const before = sent().length;
          const result = await upload(label, [PDF]);
          assert.equal(result.stopped, undefined, JSON.stringify(result));
          assert.equal(result.done, 1);
          assert.equal(result.moved, true);
          assert.match(await text(), /보냄/);
          assert.deepEqual(sent().slice(before), [request]);
        },
      );

    for (const path of [
      "/post",
      "/get",
      "/blank",
      "/script",
      "/beacon",
      "/link",
    ])
      await t.test(
        `${path}: 파일을 받는 자리가 아닌 것을 주면 아무것도 보내지 않고 까닭을 준다`,
        async () => {
          const opened = await open(path);
          const before = sent().length;
          const result = await upload("게시", [PDF]);
          assert.equal(result.stopped, "refused", JSON.stringify(result));
          assert.equal(result.refused, "no_chooser");
          assert.equal(result.moved, undefined);
          assert.equal((await read()).page.url, opened.page.url);
          assert.deepEqual(sent().slice(before), []);
          // 막은 것은 그 누르기뿐이다. 이어서 보통 누르기로 누르면 나간다
          const pressed = await act("게시", { action: "click" });
          assert.ok(pressed.ok, JSON.stringify(pressed));
          const until = Date.now() + 5_000;
          while (sent().length === before && Date.now() < until)
            await new Promise((resolve) => setTimeout(resolve, 50));
          assert.equal(sent().length, before + 1);
        },
      );
  },
);
