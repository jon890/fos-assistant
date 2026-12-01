import { readFileSync } from "node:fs";
import { join } from "node:path";
import { expect, test } from "@playwright/test";

/**
 * Control Plane 이 「내 브라우저」 탭에서 돌리는 읽기 식(`backend/src/main/resources/browser/page-read.js`)을 실제 Chrome 에서 돌린다.
 * 사람만 할 요소의 판정과, 요소 하나를 다루는 명령이 승인 때와 다른 요소를 건드리지 않는지 본다
 * (docs/features/agent-browser/design.md 의 「PR3 화면 묶음 조작」). 서버를 부르지 않는다.
 */
const SOURCE = readFileSync(
  join(import.meta.dirname, "../../../backend/src/main/resources/browser/page-read.js"),
  "utf8",
)
  .replace("__MAX_TEXT__", "20000")
  .replace("__MAX_ELEMENTS__", "150")
  .replace("__MAX_HUMAN_EXTRA__", "30")
  .replace("__MAX_PAYMENT_EXTRA__", "10")
  .replace("__MAX_REF__", "9999")
  .replace("__MAX_OPTIONS__", "100")
  .replace("__MAX_ALL_OPTIONS__", "400");

const FORM = `
  <label for="name">이름</label><input id="name" type="text">
  <input type="text" placeholder="인증번호 6자리">
  <a href="#pay">결제하기</a>
  <button id="next">다음</button>
  <button disabled>제출</button>
  <div contenteditable="true" aria-label="본문">초안</div>`;

type Row = {
  ref: string;
  kind: string;
  label: string;
  human_only?: boolean;
  reason?: string;
  free_click?: boolean;
  toggle?: boolean;
  checked?: boolean;
  selected?: string;
  options?: string[];
};

function read() {
  return SOURCE.replace("__COMMAND__", "null");
}

function command(ref: string, op: string, kind: string, label: string, extra: Record<string, unknown> = {}) {
  return SOURCE.replace("__COMMAND__", JSON.stringify({ ref, op, kind, label, ...extra }));
}

/** 같은 문서인지 보려면 http 주소의 문서여야 한다. 망에 나가지 않고 그 주소로 고정 화면을 연다. */
async function openAt(page: import("@playwright/test").Page, html: string) {
  await page.route("https://shop.test/**", (route) => route.fulfill({ contentType: "text/html; charset=utf-8", body: html }));
  await page.goto("https://shop.test/page");
}

test("인증번호 칸과 결제 링크는 사람만 할 요소이고 편집기는 편집기 요소다", async ({ page }) => {
  await page.setContent(FORM);
  const value = (await page.evaluate(read())) as { elements: Row[] };
  const byLabel = new Map(value.elements.map((row) => [row.label, row]));

  expect(byLabel.get("인증번호 6자리")).toMatchObject({ human_only: true, reason: "secret" });
  expect(byLabel.get("결제하기")).toMatchObject({ kind: "link", human_only: true, reason: "payment" });
  expect(byLabel.get("본문")).toMatchObject({ kind: "editor" });
  expect(byLabel.get("이름")?.human_only).toBeUndefined();
  expect((byLabel.get("결제하기") as Row & { href?: string }).href).toMatch(/#pay$/);
});

test("요소가 상한을 넘어도 뒤쪽의 구매 단추는 보이는 차례의 번호로 남고, 일반 요소는 빠지며 명령은 앞쪽 요소를 그대로 누른다", async ({ page }) => {
  const menu = Array.from({ length: 200 }, (_, i) => `<a href="#m${i + 1}">메뉴 ${i + 1}</a>`).join("");
  await page.setContent(`${menu}<button type="button">장바구니</button><a href="#buy">구매하기</a>`);
  await page.evaluate(() => {
    (window as unknown as { clicked: string[] }).clicked = [];
    for (const el of document.querySelectorAll("a, button"))
      el.addEventListener("click", (event) => {
        event.preventDefault();
        (window as unknown as { clicked: string[] }).clicked.push(el.textContent ?? "");
      });
  });
  const value = (await page.evaluate(read())) as { elements: Row[]; elements_truncated: boolean };

  expect(value.elements_truncated).toBe(true);
  expect(value.elements).toHaveLength(151);
  expect(value.elements[149]).toMatchObject({ ref: "e150", label: "메뉴 150" });
  expect(value.elements[150]).toMatchObject({ ref: "e202", kind: "link", label: "구매하기", human_only: true, reason: "payment" });
  expect(value.elements.find((row) => row.label === "장바구니")).toBeUndefined();
  expect(await page.evaluate(command("e202", "click", "link", "구매하기"))).toMatchObject({ ok: false });
  expect(await page.evaluate(command("e201", "click", "button", "장바구니"))).toMatchObject({ ok: false });
  expect(await page.evaluate(command("e3", "click", "link", "메뉴 3"))).toMatchObject({ ok: true });
  expect(await page.evaluate(() => (window as unknown as { clicked: string[] }).clicked)).toEqual(["메뉴 3"]);
});

test("상한 뒤에 등록 단추가 많아도 양식 단추를 포함한 구매 단추 몫은 남고, 단추와 링크가 아닌 요소는 보지 않는다", async ({ page }) => {
  const menu = Array.from({ length: 150 }, (_, i) => `<a href="#m${i + 1}">메뉴 ${i + 1}</a>`).join("");
  const reviews = Array.from({ length: 40 }, () => `<button type="button">리뷰 등록</button>`).join("");
  await page.setContent(
    `${menu}<input type="password" aria-label="비밀번호">${reviews}<a href="#buy">구매하기</a><form><button>바로 구매</button></form>`,
  );
  const rows = ((await page.evaluate(read())) as { elements: Row[] }).elements;

  expect(rows.filter((row) => row.label === "리뷰 등록")).toHaveLength(20);
  expect(rows.find((row) => row.label === "구매하기")).toMatchObject({ ref: "e192", reason: "payment" });
  // 양식을 제출하는 구매 단추도 결제 단추 몫으로 남는다
  expect(rows.find((row) => row.label === "바로 구매")).toMatchObject({ ref: "e193", human_only: true, reason: "payment" });
  expect(rows.find((row) => row.label === "비밀번호")).toBeUndefined();
});

test("양식을 제출하는 단추는 이름과 관계없이 사람만 할 요소다", async ({ page }) => {
  await page.setContent(`<form><input name="q"><button>확인</button><button type="button">다른 날짜</button></form>`);
  const rows = ((await page.evaluate(read())) as { elements: Row[] }).elements;

  expect(rows.find((row) => row.label === "확인")).toMatchObject({ human_only: true, reason: "publish" });
  expect(rows.find((row) => row.label === "다른 날짜")?.human_only).toBeUndefined();
});

test("계정·보안 설정을 바꾸는 단추는 사람만 할 요소다", async ({ page }) => {
  await page.setContent(`<button type="button">계정 변경</button><button type="button">보안 설정 저장</button>`);
  const rows = ((await page.evaluate(read())) as { elements: Row[] }).elements;

  expect(rows.map((row) => row.reason)).toEqual(["account", "account"]);
});

test("명령은 이름이 같은 요소만 누르고, 사람만 할 요소와 꺼진 단추는 건드리지 않는다", async ({ page }) => {
  await page.setContent(FORM);
  await page.evaluate(() => {
    (window as unknown as { clicked: string[] }).clicked = [];
    for (const el of document.querySelectorAll("a, button"))
      el.addEventListener("click", (event) => {
        event.preventDefault();
        (window as unknown as { clicked: string[] }).clicked.push(el.textContent ?? "");
      });
  });
  const rows = ((await page.evaluate(read())) as { elements: Row[] }).elements;
  const ref = (label: string) => rows.find((row) => row.label === label)!.ref;

  expect(await page.evaluate(command(ref("다음"), "click", "button", "다른 이름"))).toMatchObject({ ok: false });
  expect(await page.evaluate(command(ref("결제하기"), "click", "link", "결제하기"))).toMatchObject({ ok: false });
  expect(await page.evaluate(command(ref("제출"), "click", "button", "제출"))).toMatchObject({ ok: false });
  expect(await page.evaluate(command(ref("다음"), "click", "button", "다음"))).toMatchObject({ ok: true });
  expect(await page.evaluate(() => (window as unknown as { clicked: string[] }).clicked)).toEqual(["다음"]);
});

test("글자 넣기 명령은 그 칸에 초점을 옮기고, 넣은 글은 화면의 요소 목록을 바꾸지 않는다", async ({ page }) => {
  await page.setContent(FORM);
  const before = (await page.evaluate(read())) as { elements: Row[] };
  const name = before.elements.find((row) => row.label === "이름")!;

  expect(await page.evaluate(command(name.ref, "focus", "input", "이름"))).toMatchObject({ ok: true });
  await page.keyboard.insertText("홍길동");

  expect(await page.inputValue("#name")).toBe("홍길동");
  const after = (await page.evaluate(read())) as { elements: Row[] };
  expect(after.elements).toEqual(before.elements);
});

test("읽기 전용 칸에는 초점을 옮기지 않아 글자 넣기가 성공으로 세지 않는다", async ({ page }) => {
  await page.setContent(`<label for="addr">주소</label><input id="addr" type="text" readonly value="서울">`);
  const row = ((await page.evaluate(read())) as { elements: (Row & { readonly?: boolean })[] }).elements[0];

  expect(row.readonly).toBe(true);
  expect(await page.evaluate(command(row.ref, "focus", "input", "주소"))).toMatchObject({ ok: false });
});

test("인증번호·카드 칸에 값이 있으면 secret_filled 가 참이고 값은 돌려주지 않으며, 비밀번호 칸의 값은 보지 않는다", async ({ page }) => {
  await page.setContent(
    `<label for="pw">비밀번호</label><input id="pw" type="password"><label for="code">인증번호</label><input id="code" type="text">`,
  );
  await page.fill("#pw", "secret-pw");
  expect(await page.evaluate(read())).toMatchObject({ secret_filled: false });
  await page.fill("#code", "123456");
  const value = await page.evaluate(read());
  expect(value).toMatchObject({ secret_filled: true });
  expect(JSON.stringify(value)).not.toContain("123456");
});

test("같은 출처의 끼워진 화면과 shadow DOM 안의 비밀 칸도 보고, 안을 볼 수 없는 끼워진 화면은 주소를 돌려준다", async ({ page }) => {
  await page.setContent(
    `<div id="host"></div><iframe id="same" srcdoc="<label for='c'>카드 번호</label><input id='c'>" style="width:200px;height:80px"></iframe>`,
  );
  await page.evaluate(() => {
    const root = document.getElementById("host")!.attachShadow({ mode: "open" });
    root.innerHTML = `<label for="otp">인증번호</label><input id="otp" type="text">`;
  });
  const frame = page.frameLocator("#same");
  await frame.locator("#c").waitFor();
  expect(await page.evaluate(read())).toMatchObject({ secret_filled: false, frames: [], frames_truncated: false });
  await frame.locator("#c").fill("4111111111111111");
  expect(await page.evaluate(read())).toMatchObject({ secret_filled: true });
  await page.setContent(`<div id="host"></div>`);
  await page.evaluate(() => {
    const root = document.getElementById("host")!.attachShadow({ mode: "open" });
    root.innerHTML = `<input aria-label="인증번호" value="123456">`;
  });
  const shadow = await page.evaluate(read());
  expect(shadow).toMatchObject({ secret_filled: true });
  expect(JSON.stringify(shadow)).not.toContain("123456");

  await page.setContent(
    `<iframe src="https://widget.invalid/card" style="width:200px;height:80px"></iframe><input type="checkbox" aria-label="비밀번호 표시" checked>`,
  );
  expect(await page.evaluate(read())).toMatchObject({ secret_filled: false, frames: ["https://widget.invalid/card"] });
});

test("달·날짜 종류의 카드 유효기간 칸도 값이 있으면 secret_filled 가 참이다", async ({ page }) => {
  await page.setContent(`<input id="exp" type="month" autocomplete="cc-exp" aria-label="유효기간">`);
  expect(await page.evaluate(read())).toMatchObject({ secret_filled: false });
  await page.fill("#exp", "2030-12");
  expect(await page.evaluate(read())).toMatchObject({ secret_filled: true });
});

test("상한에 이모지가 걸리면 그 앞에서 자르고, 짝 없는 서로게이트는 U+FFFD 로 바꾸며, 자른 이름으로도 그 요소를 누른다", async ({ page }) => {
  await page.setContent(`<p id="body"></p><button id="go"></button>`);
  await page.evaluate(() => {
    document.getElementById("body")!.textContent = "가".repeat(19999) + "😀끝";
    document.getElementById("go")!.textContent = "다".repeat(79) + "😀";
    document.title = "제목 \uDE00 " + "나".repeat(300);
  });
  const value = (await page.evaluate(read())) as { text: string; text_truncated: boolean; title: string; elements: Row[] };
  const lone = /[\uD800-\uDBFF](?![\uDC00-\uDFFF])|(?<![\uD800-\uDBFF])[\uDC00-\uDFFF]/;

  expect(value.text).toHaveLength(19999);
  expect(value.text_truncated).toBe(true);
  expect(value.title.startsWith("제목 � ")).toBe(true);
  const button = value.elements.find((row) => row.kind === "button")!;
  expect(button.label).toBe("다".repeat(79));
  for (const each of [value.text, value.title, button.label]) expect(lone.test(each)).toBe(false);
  expect(await page.evaluate(command(button.ref, "click", "button", button.label))).toMatchObject({ ok: true });
});

test("움직이는 영역의 글이 바뀌어도 문서와 검색창은 같고, 새로 고치면 문서가 바뀐다", async ({ page }) => {
  // 네이버 첫 화면처럼 뉴스·광고 링크가 수시로 바뀌는 화면이다(「PR3 화면 묶음 조작」 의 화면 지문)
  await page.goto("about:blank");
  await page.setContent(`
    <input type="search" placeholder="검색어를 입력해 주세요.">
    <button type="button">검색</button>
    <ul id="news"><li><a href="#n1">첫 소식</a></li></ul>`);
  type Read = { url: string; document: string; elements: Row[] };
  const first = (await page.evaluate(read())) as Read;
  // 첫 읽기 뒤에 사이트 스크립트가 소식 영역을 갈아 끼운 것처럼 바꾼다. 시간 간격에 기대지 않는다
  await page.evaluate(() => {
    document.getElementById("news")!.innerHTML = "<li><a href='#n2'>둘째 소식</a></li><li><a href='#n3'>셋째 소식</a></li>";
  });
  const later = (await page.evaluate(read())) as Read;
  const search = (value: Read) => value.elements.find((row) => row.kind === "input");

  // 움직이는 영역의 요소 목록은 달라졌지만, 승인 지문이 보는 문서와 검색창은 그대로다
  expect(later.elements).not.toEqual(first.elements);
  expect(later.document).toBe(first.document);
  expect(later.url).toBe(first.url);
  expect(search(later)).toEqual(search(first));
  expect(search(first)).toMatchObject({ ref: "e1", label: "검색어를 입력해 주세요." });

  await page.reload();
  const reloaded = (await page.evaluate(read())) as Read;
  expect(reloaded.document).not.toBe(first.document);
});

test("다른 문서로 가는 웹 링크와 접고 펴는 단추만 카드 없이 누를 수 있고, 나머지 누르기는 쓰기다", async ({ page }) => {
  await openAt(
    page,
    `<a href="https://shop.test/other">다른 글</a>
    <a href="#section">같은 문서</a>
    <a href="/page#x">조각만 다름</a>
    <a href="#" aria-expanded="false">메뉴 링크</a>
    <a href="javascript:void(0)">스크립트</a>
    <button aria-expanded="false">더 보기</button>
    <details><summary>자세히</summary>내용</details>
    <form><button aria-expanded="false">확인</button></form>
    <button aria-pressed="false" aria-expanded="false">좋아요</button>
    <div role="tab" aria-expanded="true">소개 탭</div>
    <button aria-expanded="false"></button>
    <button>그냥 단추</button>`,
  );
  const rows = ((await page.evaluate(read())) as { elements: Row[] }).elements;
  const free = rows.filter((row) => row.free_click).map((row) => row.label);

  expect(free).toEqual(["다른 글", "더 보기", "자세히"]);
  expect(rows.find((row) => row.label === "확인")).toMatchObject({ human_only: true });
});

test("체크 칸과 스위치는 켜짐 상태를, 고르기 칸은 고른 선택지와 선택지 이름을 돌려준다", async ({ page }) => {
  await page.setContent(`
    <label><input type="checkbox" checked>진행 중</label>
    <div role="switch" aria-checked="false" tabindex="0">인맥 알림</div>
    <div role="checkbox" aria-checked="mixed" tabindex="0">일부</div>
    <label for="y">시작 연도</label><select id="y"><option>2025</option><option selected>2026</option></select>`);
  const rows = ((await page.evaluate(read())) as { elements: Row[] }).elements;
  const byLabel = new Map(rows.map((row) => [row.label, row]));

  expect(byLabel.get("진행 중")).toMatchObject({ kind: "input", toggle: true, checked: true });
  expect(byLabel.get("진행 중")?.free_click).toBeUndefined();
  expect(byLabel.get("인맥 알림")).toMatchObject({ toggle: true, checked: false });
  expect(byLabel.get("일부")).toMatchObject({ toggle: true });
  expect(byLabel.get("일부")?.checked).toBeUndefined();
  expect(byLabel.get("시작 연도")).toMatchObject({ kind: "select", selected: "2026", options: ["2025", "2026"] });
});

test("고르기 명령은 이름이 같은 선택지 하나만 고르고 change 사건을 내며, 카드 없는 명령은 다시 센 요소가 쓰기면 누르지 않는다", async ({ page }) => {
  await page.setContent(`
    <label for="y">시작 연도</label><select id="y"><option>2025</option><option>2026</option></select>
    <label for="d">같은 이름</label><select id="d"><option>1월</option><option>1월</option></select>
    <button aria-expanded="false">더 보기</button><button>보관</button>`);
  await page.evaluate(() => {
    (window as unknown as { changed: string[] }).changed = [];
    document.getElementById("y")!.addEventListener("change", (event) =>
      (window as unknown as { changed: string[] }).changed.push((event.target as HTMLSelectElement).value),
    );
  });
  const rows = ((await page.evaluate(read())) as { elements: Row[] }).elements;
  const ref = (label: string) => rows.find((row) => row.label === label)!.ref;

  expect(await page.evaluate(command(ref("시작 연도"), "select", "select", "시작 연도", { option: "2030" }))).toMatchObject({ ok: false });
  expect(await page.evaluate(command(ref("같은 이름"), "select", "select", "같은 이름", { option: "1월" }))).toMatchObject({ ok: false });
  expect(await page.evaluate(command(ref("시작 연도"), "select", "select", "시작 연도", { option: "2026" }))).toMatchObject({ ok: true });
  expect(await page.inputValue("#y")).toBe("2026");
  expect(await page.evaluate(() => (window as unknown as { changed: string[] }).changed)).toEqual(["2026"]);
  expect(await page.evaluate(command(ref("보관"), "click", "button", "보관", { free: true }))).toMatchObject({ ok: false });
  expect(await page.evaluate(command(ref("더 보기"), "click", "button", "더 보기", { free: true }))).toMatchObject({ ok: true });
});

test("문단 나눔은 Enter 로 글을 보내는 편집기에서도 보내지 않고 문단을 둘로 만들며, 문단 나눔 입력을 보내기로 다루는 편집기에서는 실패로 알린다", async ({ page }) => {
  await page.setContent(`
    <div id="chat" contenteditable="true" aria-label="메시지"></div>
    <div id="mobile" contenteditable="true" aria-label="댓글"></div>`);
  await page.evaluate(() => {
    const win = window as unknown as { sent: string[] };
    win.sent = [];
    // Enter 키로 보내는 메신저 편집기다
    document.getElementById("chat")!.addEventListener("keydown", (event) => {
      if (event.key === "Enter") {
        win.sent.push("chat");
        (event.target as HTMLElement).textContent = "";
      }
    });
    // 문단 나눔 입력을 보내기로 다루는 편집기다. Chrome 의 insertParagraph 명령은 beforeinput 없이 input 사건만 보낸다(2026-12-01 실측)
    document.getElementById("mobile")!.addEventListener("input", (event) => {
      if ((event as InputEvent).inputType === "insertParagraph") {
        win.sent.push("mobile");
        (event.target as HTMLElement).textContent = "";
      }
    });
  });
  const rows = ((await page.evaluate(read())) as { elements: Row[] }).elements;
  const ref = (label: string) => rows.find((row) => row.label === label)!.ref;

  expect(await page.evaluate(command(ref("메시지"), "focus", "editor", "메시지"))).toMatchObject({ ok: true });
  await page.keyboard.insertText("첫 문단");
  expect(await page.evaluate(command(ref("메시지"), "paragraph", "editor", "메시지", { filled: true }))).toMatchObject({ ok: true });
  await page.keyboard.insertText("둘째 문단");
  expect(await page.innerText("#chat")).toBe("첫 문단\n둘째 문단");

  expect(await page.evaluate(command(ref("댓글"), "focus", "editor", "댓글"))).toMatchObject({ ok: true });
  await page.keyboard.insertText("한 줄");
  expect(await page.evaluate(command(ref("댓글"), "paragraph", "editor", "댓글", { filled: true }))).toMatchObject({ ok: false });
  expect(await page.evaluate(() => (window as unknown as { sent: string[] }).sent)).toEqual(["mobile"]);
});
