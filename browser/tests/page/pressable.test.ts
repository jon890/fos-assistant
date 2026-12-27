// 두 읽기(비서의 읽기, 로그인 요약)가 요소마다 지금 눌리는지를 같은 판정으로 알리는지 실제 Chromium 으로 확인한다.
// TEST_CHROMIUM 이 없으면 Chromium 을 쓰는 검사를 건너뛴다.

import assert from "node:assert/strict";
import { test } from "node:test";
import { chromium } from "playwright-core";
import { loginScreenExpression } from "../../service/login/login-screen.ts";
import { pageExpression } from "../../service/page/page-read.ts";

type Row = {
  ref: string;
  label: string;
  pressable: boolean;
  blocked_by?: string;
};
type Digest = {
  elements: { n: number; label: string; pressable: boolean }[];
  refs: { ref: string; n: number }[];
};

const FOLDED = "height:0;overflow:hidden";
const POPUP =
  "position:fixed;inset:0;z-index:5;background:#0008;display:flex;align-items:end";
const HEADER =
  "position:fixed;top:0;left:0;right:0;height:60px;background:#fff";

test(
  "요소마다 지금 눌리는지와 눌리지 않는 까닭을 알린다",
  { skip: !process.env.TEST_CHROMIUM },
  async (t) => {
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
      args: ["--no-sandbox", "--disable-dev-shm-usage"],
    });
    t.after(() => browser.close());
    const page = await browser.newPage({
      viewport: { width: 1000, height: 700 },
    });
    const show = (html: string) =>
      page.setContent(
        `<!doctype html><meta charset="utf-8"><body style="margin:0">${html}`,
      );
    const rows = async () =>
      ((await page.evaluate(pageExpression())) as { elements: Row[] }).elements;
    /** 이름마다 막힌 까닭이다. 눌리면 빈 글이다. */
    const blocks = async () =>
      Object.fromEntries(
        (await rows()).map((row) => {
          assert.equal(row.pressable, row.blocked_by === undefined, row.label);
          return [row.label, row.blocked_by ?? ""];
        }),
      );

    await t.test(
      "높이가 0 인 탭 안의 단추는 접힌 것으로 알리고, 탭을 열면 눌리는 것으로 알린다",
      async () => {
        await show(
          `<button onclick="document.getElementById('panel').style.height='auto'">간편 로그인</button>
           <div id="panel" style="${FOLDED}"><ul style="overflow:auto"><li><button>안쪽</button></li></ul></div><p style="height:900px">본문</p>`,
        );
        assert.deepEqual(await blocks(), { "간편 로그인": "", 안쪽: "folded" });
        await page.getByText("간편 로그인").click();
        assert.deepEqual(await blocks(), { "간편 로그인": "", 안쪽: "" });
      },
    );

    await t.test(
      "모달 안에서 고정 머리글 밑에 들어간 단추는 굴리면 눌리므로 눌리는 것으로, 모달 밖의 단추는 덮인 것으로 알린다",
      async () => {
        const dialog = (inside: string) =>
          `<dialog style="padding:0;margin:0;border:0;width:600px;height:400px;overflow:auto">
             <div style="position:fixed;top:0;left:0;width:600px;height:60px;background:#fff">머리글</div>${inside}</dialog>`;
        const content = `<div style="height:1200px;padding-top:100px"><button>안쪽</button></div>`;
        for (const [name, html] of [
          ["문서의 모달", dialog(content)],
          [
            "웹 컴포넌트의 모달",
            `<x-modal><template shadowrootmode="open">${dialog("<slot></slot>")}</template>${content}</x-modal>`,
          ],
        ]) {
          await show(`<button>바깥</button>${html}`);
          await page.evaluate(() => {
            const root = document.querySelector("x-modal")?.shadowRoot;
            const modal = (root ?? document).querySelector("dialog")!;
            modal.showModal();
            modal.scrollTop = 80;
          });
          assert.deepEqual(await blocks(), { 바깥: "covered", 안쪽: "" }, name);
        }
      },
    );

    await t.test(
      "화면에 이름이 host 인 양식이나 그림이 있어도 읽기가 끝나고 덮인 단추를 알린다",
      { timeout: 10_000 },
      async () => {
        const cover = `<div style="position:fixed;inset:0;background:#fff">안내</div>`;
        const widget = `<x-a><template shadowrootmode="open">${cover}</template></x-a>`;
        for (const named of ['<form name="host"></form>', '<img name="host">'])
          for (const top of [cover, widget]) {
            await show(`${named}<button>안쪽</button>${top}`);
            assert.deepEqual(await blocks(), { 안쪽: "covered" }, named);
          }
      },
    );

    await t.test(
      "본문이 따로 스크롤되는 화면에서 굴리면 보이는 단추는 눌리는 것으로, 접힌 단추는 접힌 것으로 알린다",
      async () => {
        const content = `<button>위</button><p style="height:1500px">본문</p><button>아래</button>
          <div style="${FOLDED}"><button>접힘</button></div>`;
        for (const css of [
          "html,body{height:100%;overflow-x:hidden}",
          "html{overflow:hidden}body{overflow:auto;height:100%}",
          "body{overflow-x:hidden}",
        ])
          for (const doctype of ["<!doctype html>", ""]) {
            await page.setContent(
              `${doctype}<meta charset="utf-8"><style>${css}</style><body style="margin:0">${content}`,
            );
            const name = `${css} ${doctype}`;
            assert.deepEqual(
              await blocks(),
              { 위: "", 아래: "", 접힘: "folded" },
              name,
            );
            await page.getByText("아래").scrollIntoViewIfNeeded();
            assert.deepEqual(
              await blocks(),
              { 위: "", 아래: "", 접힘: "folded" },
              `${name} 굴린 뒤`,
            );
          }
        // 본문 상자를 굴릴 수 없으면 넘친 단추는 보일 수 없다
        await page.setContent(
          `<!doctype html><meta charset="utf-8"><style>html{overflow:hidden}body{overflow:clip;height:300px;margin:0}</style>${content}`,
        );
        assert.deepEqual(await blocks(), {
          위: "",
          아래: "folded",
          접힘: "folded",
        });
      },
    );

    await t.test(
      "로그인 요약은 갈 곳이 없는 링크의 호스트를 비워 단추처럼 쓰는 링크를 구분하게 한다",
      async () => {
        await page.route("https://www.example.org/", (route) =>
          route.fulfill({
            contentType: "text/html; charset=utf-8",
            body: `<a href="#none">네이버로 로그인</a><a href="#">카카오로 로그인</a><a href="javascript:void 0">구글로 로그인</a><a href="/event">행사</a><a href="https://ad.example.net/x">광고</a>`,
          }),
        );
        await page.goto("https://www.example.org/");
        const { elements } = (await page.evaluate(loginScreenExpression())) as {
          elements: { label: string; href: string }[];
        };
        assert.deepEqual(
          Object.fromEntries(elements.map((each) => [each.label, each.href])),
          {
            "네이버로 로그인": "",
            "카카오로 로그인": "",
            "구글로 로그인": "",
            행사: "www.example.org",
            광고: "ad.example.net",
          },
        );
        await page.goto("about:blank");
      },
    );

    await t.test(
      "넓은 팝업에 덮인 단추는 덮인 것으로, 팝업 위의 단추는 눌리는 것으로 알린다",
      async () => {
        await show(
          `<button>아래</button><a href="/x">링크</a><input aria-label="칸"><div style="${POPUP}"><button>닫기</button></div>`,
        );
        assert.deepEqual(await blocks(), {
          아래: "covered",
          링크: "covered",
          칸: "covered",
          닫기: "",
        });
      },
    );

    await t.test(
      "상자 안이나 화면을 굴리면 보이는 단추는 눌리는 것으로 알린다",
      async () => {
        const list = `<div style="height:80px;overflow:auto"><p style="height:400px">목록</p><button>상자 끝</button></div>`;
        await show(
          `${list}<div style="height:300px;overflow:auto"><p style="height:600px"></p>${list.replace("상자 끝", "두 겹 끝")}</div>
           <div style="width:200px;overflow-x:auto;white-space:nowrap"><span style="display:inline-block;width:600px">가로</span><button>가로 끝</button></div>
           <p style="height:2000px"></p><button>쪽 끝</button>`,
        );
        assert.deepEqual(await blocks(), {
          "상자 끝": "",
          "두 겹 끝": "",
          "가로 끝": "",
          "쪽 끝": "",
        });
      },
    );

    await t.test(
      "화면 밖에 고정했거나 굴려서 갈 수 없는 자리의 단추는 접힌 것으로 알린다",
      async () => {
        await show(
          `<button style="position:fixed;left:-400px;top:10px">서랍</button><button style="position:absolute;top:-300px">위</button>
           <div style="overflow:clip;height:40px"><p style="height:200px"></p><button>잘림</button></div>`,
        );
        assert.deepEqual(await blocks(), {
          서랍: "folded",
          위: "folded",
          잘림: "folded",
        });
      },
    );

    await t.test(
      "꺼진 단추와 누르기를 받지 않는 단추는 꺼진 것으로 알린다",
      async () => {
        await show(
          `<button disabled>꺼짐</button><button aria-disabled="true">흐림</button><fieldset disabled><button>묶음</button></fieldset>
           <div inert><button>막힘</button></div><button style="pointer-events:none">통과</button><button>켜짐</button>`,
        );
        assert.deepEqual(await blocks(), {
          꺼짐: "disabled",
          흐림: "disabled",
          묶음: "disabled",
          막힘: "disabled",
          통과: "disabled",
          켜짐: "",
        });
      },
    );

    await t.test(
      "고정 머리글 아래의 단추는 화면을 굴려 피할 수 있을 때만 눌리는 것으로 알린다",
      async () => {
        const under = `<button style="position:absolute;top:10px;left:10px">머리글 아래</button><div style="${HEADER}">머리글</div>`;
        await show(under);
        assert.deepEqual(await blocks(), { "머리글 아래": "covered" });
        await show(
          `<button style="position:absolute;top:210px;left:10px">머리글 아래</button><div style="${HEADER}">머리글</div><p style="height:2000px"></p>`,
        );
        await page.evaluate(() => scrollTo(0, 200));
        assert.deepEqual(await blocks(), { "머리글 아래": "" });
      },
    );

    await t.test(
      "이름이 빈 링크와 단추는 이웃한 글 하나로 채우고, 후보가 둘이거나 다른 단추가 함께 있으면 비워 둔다",
      async () => {
        const icon = `<i style="display:block;width:40px;height:40px;background:#ccc"></i>`;
        await show(
          `<ul><li><a href="/one">${icon}</a><p>인증 앱 하나</p></li><li><button>${icon}</button><p>인증 앱 둘</p></li>
           <li><a href="/two">${icon}</a><p>후보 하나</p><p>후보 둘</p></li><li><button>${icon}</button><button>${icon}</button><p>함께 쓰는 글</p></li>
           <li><button>제 이름</button><p>이웃 글</p></li></ul>`,
        );
        assert.deepEqual(
          (await rows()).map((row) => row.label),
          ["인증 앱 하나", "인증 앱 둘", "", "", "", "제 이름"],
        );
      },
    );

    await t.test(
      "같은 화면에서 비서의 읽기와 로그인 요약이 같은 요소에 같은 판정을 준다",
      async () => {
        await show(
          `<div style="${HEADER}"><button>머리</button></div><main style="padding-top:80px"><input aria-label="아이디"><button>로그인</button>
           <button aria-disabled="true">흐림</button><div style="${FOLDED}"><a href="/sns">간편</a></div>
           <div style="height:60px;overflow:auto"><p style="height:300px"></p><button>목록 끝</button></div></main>
           <div style="position:fixed;left:0;top:80px;width:600px;height:60px;background:#fff"><button>안내 닫기</button></div>`,
        );
        const read = await rows();
        const digest = (await page.evaluate(
          loginScreenExpression({
            op: "digest",
            refs: read.map((row) => row.ref),
          }),
        )) as Digest;
        assert.equal(digest.refs.length, read.length);
        const mine = Object.fromEntries(
          read.map((row) => [row.label, row.pressable]),
        );
        const theirs = Object.fromEntries(
          digest.refs.map(({ n }) => {
            const el = digest.elements.find((each) => each.n === n)!;
            return [el.label, el.pressable];
          }),
        );
        assert.deepEqual(theirs, mine);
        assert.deepEqual(new Set(Object.values(mine)), new Set([true, false]));
      },
    );

    await t.test(
      "보이는 이름표가 있는 숨은 체크 상자는 이름표의 자리로 판정한다",
      async () => {
        const keep = `<input type="checkbox" id="keep" style="position:absolute;width:0;height:0;appearance:none"><label for="keep">로그인 상태 유지</label>`;
        const read = async () =>
          (
            (await page.evaluate(loginScreenExpression())) as Digest
          ).elements.map((el) => [el.label, el.pressable]);
        await show(keep);
        assert.deepEqual(await read(), [["로그인 상태 유지", true]]);
        await show(`${keep}<div style="${POPUP}"></div>`);
        assert.deepEqual(await read(), [["로그인 상태 유지", false]]);
      },
    );
  },
);
