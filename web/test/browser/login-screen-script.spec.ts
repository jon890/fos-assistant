import { readFileSync } from "node:fs";
import { join } from "node:path";
import { expect, test } from "@playwright/test";

/**
 * Control Plane 이 휴대폰 앱 승인 화면을 읽는 식(`backend/src/main/resources/browser/login-screen.js`)을 실제 Chrome 에서 돌린다.
 * 안내 문장, 남은 시간, 승인 패널 안의 단추만 돌려주고 칸 값과 화면 전체 글은 돌려주지 않는지, 누르기 명령이 같은 문서의 같은 단추에만
 * 좌표를 주는지 본다(docs/features/browser/in-chat-login/design.md 의 「PR6 승인 화면 읽기」, 「PR6 카드 단추와 누르기」). 서버를 부르지 않는다.
 */
const SOURCE = readFileSync(
  join(import.meta.dirname, "../../../backend/src/main/resources/browser/login-screen.js"),
  "utf8",
);

type Button = { n: number; label: string; resend: boolean };
type Screen = {
  top: boolean;
  timeOrigin: number;
  guide: string[];
  remaining: number | null;
  expired: boolean;
  buttons: Button[];
  clickables: number;
  writing: boolean;
  textInput: boolean;
  ok?: boolean;
  x?: number;
  y?: number;
};

function read() {
  return SOURCE.replace("__COMMAND__", JSON.stringify({ op: "approval" }));
}

function press(n: number, label: string) {
  return SOURCE.replace("__COMMAND__", JSON.stringify({ op: "press", n, label }));
}

const KAKAO = `
  <header><a href="/">홈</a><button>메뉴</button></header>
  <main>
    <section id="panel">
      <h2>추가 인증</h2>
      <p>카카오톡 메시지를 확인해 주세요. 받은 메시지에서 확인을 누르면 로그인돼요.</p>
      <span class="time">4:59</span>
      <button>다른 방법으로 인증</button>
      <a href="/help/resend">인증 요청 다시 보내기</a>
      <a href="https://other.example.org/help">도움말</a>
    </section>
  </main>
  <footer><a href="/terms">약관</a></footer>`;

test("승인 화면은 안내 문장, 남은 초, 패널 안 같은 호스트 단추만 돌려준다", async ({ page }) => {
  await page.route("https://login.example.com/**", (route) =>
    route.fulfill({ contentType: "text/html; charset=utf-8", body: KAKAO }),
  );
  await page.goto("https://login.example.com/approve");
  const screen = (await page.evaluate(read())) as Screen;

  expect(screen.top).toBe(true);
  expect(screen.guide).toEqual([
    "카카오톡 메시지를 확인해 주세요.",
    "받은 메시지에서 확인을 누르면 로그인돼요.",
  ]);
  expect(screen.remaining).toBe(299);
  expect(screen.expired).toBe(false);
  expect(screen.buttons.map((button) => [button.label, button.resend])).toEqual([
    ["다른 방법으로 인증", false],
    ["인증 요청 다시 보내기", true],
  ]);
  expect(screen.writing).toBe(false);
  expect(screen.textInput).toBe(false);
  expect(JSON.stringify(screen)).not.toContain("추가 인증");
  expect(JSON.stringify(screen)).not.toContain("메뉴");
});

test("남은 시간은 「N분 N초」 와 표시 옆 값을 읽고 30분 넘는 값은 버린다", async ({ page }) => {
  await page.setContent(`<p>네이버앱에서 인증해 주세요</p><p>남은 시간 4분 59초</p><button>취소</button>`);
  expect(((await page.evaluate(read())) as Screen).remaining).toBe(299);

  await page.setContent(`<p>네이버앱에서 인증해 주세요</p><div>유효 시간 <b>2:05</b></div>`);
  const nearby = (await page.evaluate(read())) as Screen;
  expect(nearby.remaining).toBe(125);
  expect(nearby.guide).toEqual(["네이버앱에서 인증해 주세요"]);

  await page.setContent(`<p>앱에서 승인해 주세요</p><span>45:00</span>`);
  expect(((await page.evaluate(read())) as Screen).remaining).toBeNull();
});

test("시간이 지났다는 문장을 알리고, 승인 낱말과 기기 낱말이 한 문장에 없으면 안내가 아니다", async ({ page }) => {
  await page.setContent(`<p>인증 시간이 초과되었습니다.</p><p>앱을 내려받으세요. 비밀번호를 확인해 주세요.</p>`);
  const screen = (await page.evaluate(read())) as Screen;

  expect(screen.expired).toBe(true);
  expect(screen.guide).toEqual([]);
  expect(screen.remaining).toBeNull();
});

test("로그인 뒤 같은 주소에 머무는 화면은 글쓰기 칸과 많은 단추를 알린다", async ({ page }) => {
  const buttons = Array.from({ length: 41 }, (_, i) => `<button>게시 ${i}</button>`).join("");
  await page.setContent(`<p>앱에서 알림을 확인하세요</p><textarea></textarea><input type="search">${buttons}`);
  const screen = (await page.evaluate(read())) as Screen;

  expect(screen.writing).toBe(true);
  expect(screen.textInput).toBe(true);
  expect(screen.clickables).toBe(41);
  // 안내 가까이에 누를 수 있는 요소가 8개를 넘으면 승인 패널이 없어 단추가 오르지 않는다
  expect(screen.buttons).toEqual([]);
});

test("칸의 값과 칸 이름은 돌려주지 않는다", async ({ page }) => {
  await page.setContent(`<p>휴대폰으로 받은 인증번호를 확인해 주세요</p><input value="fos-test-secret-Q1" aria-label="숨긴 값"><button>확인</button>`);
  const screen = (await page.evaluate(read())) as Screen;

  expect(JSON.stringify(screen)).not.toContain("fos-test-secret");
  expect(JSON.stringify(screen)).not.toContain("숨긴 값");
});

test("누르기는 같은 번호와 글의 패널 단추에만 좌표를 주고, 덮인 단추에는 주지 않는다", async ({ page }) => {
  await page.setContent(`
    <button id="spinner" style="display:none">불러오는 중</button>
    <div><p>카카오톡 메시지를 확인해 주세요</p><span>3:00</span>
    <button id="other" style="position:relative">다른 방법으로 인증</button></div>`);
  const screen = (await page.evaluate(read())) as Screen;
  const [button] = screen.buttons;

  const pressed = (await page.evaluate(press(button.n, button.label))) as Screen;
  expect(pressed.ok).toBe(true);
  expect(pressed.timeOrigin).toBe(screen.timeOrigin);
  const box = await page.locator("#other").boundingBox();
  expect(pressed.x).toBeCloseTo(box!.x + box!.width / 2, 0);

  // 같은 문서에서 다른 요소가 나타나도 번호가 바뀌지 않는다
  await page.evaluate(() => document.getElementById("spinner")!.style.removeProperty("display"));
  expect(((await page.evaluate(read())) as Screen).buttons[0].n).toBe(button.n);

  expect(((await page.evaluate(press(button.n, "게시"))) as Screen).ok).toBe(false);
  expect(((await page.evaluate(press(button.n + 1, button.label))) as Screen).ok).toBe(false);

  await page.evaluate(() => {
    const cover = document.createElement("div");
    cover.style.cssText = "position:fixed;inset:0;background:transparent";
    document.body.append(cover);
  });
  expect(((await page.evaluate(press(button.n, button.label))) as Screen).ok).toBe(false);
});

type Provider = { n: number; label: string; name: string };
type Providers = { top: boolean; timeOrigin: number; providers: Provider[]; ok?: boolean; x?: number; y?: number };

function providers() {
  return SOURCE.replace("__COMMAND__", JSON.stringify({ op: "providers" }));
}

function provider(label: string) {
  return SOURCE.replace("__COMMAND__", JSON.stringify({ op: "provider", label }));
}

const LOGIN_WITH_PROVIDERS = `
  <form><input name="id" aria-label="아이디"><input type="password" value="fos-test-secret-P2"><button>가나로 로그인</button></form>
  <button>모모로 로그인</button>
  <a href="/oauth/zeta">Continue with Zeta</a>
  <button aria-label="누리 아이디로 로그인"><span class="logo"></span></button>
  <a href="/oauth/kite"><img alt="카이트 계정으로 로그인" src="data:image/gif;base64,R0lGODlhAQABAAAAACw=" width="40" height="40"></a>
  <button>오리온으로 시작하기</button>
  <button>이메일로 로그인</button>
  <button>간편 로그인</button>
  <button>휴대폰 번호로 로그인</button>
  <button>QR 로그인</button>
  <button>다른 방법으로 로그인</button>
  <button>Sign in with email</button>
  <button style="display:none">숨은로 로그인</button>
  <button>모모로 로그인</button>
  <iframe srcdoc="<button>안쪽으로 로그인</button>"></iframe>`;

test("간편 로그인 단추는 서비스 이름 목록 없이 글 모양으로 찾고 일반 낱말과 사이트 제출 단추는 뺀다", async ({ page }) => {
  await page.setContent(LOGIN_WITH_PROVIDERS);
  const read = (await page.evaluate(providers())) as Providers;

  expect(read.top).toBe(true);
  expect(read.providers.map(({ label, name }) => [label, name])).toEqual([
    ["모모로 로그인", "모모"],
    ["Continue with Zeta", "Zeta"],
    ["누리 아이디로 로그인", "누리"],
    ["카이트 계정으로 로그인", "카이트"],
    ["오리온으로 시작하기", "오리온"],
  ]);
  expect(JSON.stringify(read)).not.toContain("fos-test-secret");
});

test("간편 로그인 단추는 다섯 개까지만 돌려주고 영어 모양도 찾는다", async ({ page }) => {
  await page.setContent(
    ["Sign in with Alpha", "Log in with Beta", "Gamma login", "델타 로그인", "엡실론로 계속하기", "Continue with Zeta"]
      .map((label) => `<button>${label}</button>`)
      .join(""),
  );
  const read = (await page.evaluate(providers())) as Providers;

  expect(read.providers.map((each) => each.name)).toEqual(["Alpha", "Beta", "Gamma", "델타", "엡실론"]);
});

test("고른 간편 로그인 단추는 같은 글이고 맨 위 요소일 때만 좌표를 준다", async ({ page }) => {
  await page.setContent(`<div style="height:2000px"></div><button id="momo">모모로 로그인</button>`);

  const pressed = (await page.evaluate(provider("모모로 로그인"))) as Providers;
  expect(pressed.ok).toBe(true);
  const box = await page.locator("#momo").boundingBox();
  expect(pressed.y).toBeCloseTo(box!.y + box!.height / 2, 0);
  expect(((await page.evaluate(provider("다른로 로그인"))) as Providers).ok).toBe(false);

  await page.evaluate(() => {
    const cover = document.createElement("div");
    cover.style.cssText = "position:fixed;inset:0;background:transparent";
    document.body.append(cover);
  });
  expect(((await page.evaluate(provider("모모로 로그인"))) as Providers).ok).toBe(false);
});

type Digest = {
  top: boolean;
  url: string;
  timeOrigin: number;
  texts: { n: number; text: string; within: number }[];
  elements: { n: number; tag: string; type: string; label: string; form: number; href: string }[];
  frames: { host: string }[];
};

function command(order: Record<string, unknown>) {
  return SOURCE.replace("__COMMAND__", JSON.stringify(order));
}

test("화면 요약은 보이는 글과 요소만 담고 칸의 값, 숨은 요소, 쿼리를 담지 않는다", async ({ page }) => {
  await page.route("https://login.example.com/**", (route) =>
    route.fulfill({
      contentType: "text/html; charset=utf-8",
      body: `<form><label for="id">아이디</label><input id="id" value="fos-test-secret-U1">
        <input type="password" aria-label="비밀번호" value="fos-test-secret-P1">
        <button type="button">보기</button><button>로그인</button></form>
        <p>처음 오셨나요?</p><div style="display:none"><button>숨김</button></div>
        <div aria-hidden="true"><a href="/x">가림</a></div>
        <a href="https://kauth.example.net/start"><img src="/img/kakao_login.png" alt="" width="40" height="20"></a>
        <textarea>fos-test-secret-T1</textarea>`,
    }),
  );
  await page.goto("https://login.example.com/login?next=fos-test-secret-Q");
  const digest = (await page.evaluate(command({ op: "digest" }))) as Digest;
  const json = JSON.stringify(digest);

  expect(digest.top).toBe(true);
  expect(digest.url).toBe("https://login.example.com/login");
  expect(json).not.toContain("fos-test-secret");
  expect(json).not.toContain("숨김");
  expect(json).not.toContain("가림");
  expect(digest.elements.map((each) => [each.tag, each.type, each.label])).toEqual([
    ["input", "", "아이디"],
    ["input", "password", "비밀번호"],
    ["button", "button", "보기"],
    ["button", "", "로그인"],
    ["a", "", "kakao_login.png"],
    ["textarea", "", ""],
  ]);
  expect(digest.elements[3].form).toBe(0);
  expect(digest.elements[4].href).toBe("kauth.example.net");
  expect(digest.texts.map((each) => each.text)).toContain("처음 오셨나요?");
});

test("요소 좌표는 같은 문서의 같은 번호와 이름표일 때만 주고, 초점은 입력 칸에만 준다", async ({ page }) => {
  await page.setContent(`<input aria-label="아이디"><button>로그인</button>`);
  const digest = (await page.evaluate(command({ op: "digest" }))) as Digest;
  const [field, button] = digest.elements;

  const located = (await page.evaluate(
    command({ op: "locate", origin: digest.timeOrigin, n: button.n, tag: "button", label: "로그인" }),
  )) as { ok: boolean; x?: number };
  expect(located.ok).toBe(true);
  expect(located.x).toBeGreaterThan(0);
  const otherLabel = (await page.evaluate(
    command({ op: "locate", origin: digest.timeOrigin, n: button.n, tag: "button", label: "가입" }),
  )) as { ok: boolean };
  expect(otherLabel.ok).toBe(false);
  const otherDocument = (await page.evaluate(
    command({ op: "locate", origin: digest.timeOrigin + 1, n: button.n, tag: "button", label: "로그인" }),
  )) as { ok: boolean };
  expect(otherDocument.ok).toBe(false);

  const focused = (await page.evaluate(
    command({ op: "focus", origin: digest.timeOrigin, n: field.n, tag: "input", label: "아이디" }),
  )) as { ok: boolean };
  expect(focused.ok).toBe(true);
  expect(await page.evaluate(() => document.documentElement.hasAttribute("data-fos-login"))).toBe(true);
  const buttonFocus = (await page.evaluate(
    command({ op: "focus", origin: digest.timeOrigin, n: button.n, tag: "button", label: "로그인" }),
  )) as { ok: boolean };
  expect(buttonFocus.ok).toBe(false);

  await page.fill("input", "fos-test-secret-C1");
  await page.evaluate(command({ op: "clear", ns: [field.n] }));
  expect(await page.inputValue("input")).toBe("");
});
