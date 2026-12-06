import { readFileSync } from "node:fs";
import { join } from "node:path";
import { expect, test } from "@playwright/test";

/**
 * Control Plane 이 로그인 화면을 판단에 넘기려고 읽는 식(`backend/core/src/main/resources/browser/login-screen.js`)을 실제 Chrome 에서 돌린다.
 * 화면 요약이 보이는 글과 요소만 담고 칸 값을 담지 않는지, 요소 찾기와 초점이 같은 문서의 같은 요소에만 되는지 본다
 * (docs/features/browser/in-chat-login/design.md 의 「PR8 화면 요약」, 「PR8 값 넣기와 제출의 경계」). 서버를 부르지 않는다.
 */
const SOURCE = readFileSync(
  join(import.meta.dirname, "../../../backend/core/src/main/resources/browser/login-screen.js"),
  "utf8",
);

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


test("이름표 없는 칸 앞에 숨은 요소가 끼어 번호가 밀리면, 같은 번호의 다른 칸에 초점을 주지 않는다", async ({ page }) => {
  await page.setContent(`<form><input name="user"><input type="password" name="pw"></form>`);
  const digest = (await page.evaluate(command({ op: "digest" }))) as Digest & {
    elements: { name: string; id: string; autocomplete: string }[];
  };
  const password = digest.elements[1];
  const order = (n: number) =>
    command({
      op: "focus",
      origin: digest.timeOrigin,
      n,
      tag: "input",
      label: "",
      type: password.type,
      name: password.name,
      id: password.id,
      autocomplete: password.autocomplete,
    });
  // 아이디를 넣은 뒤 사이트가 양식 앞에 숨은 요소를 넣어 아이디 칸이 1번이 됐다
  await page.evaluate(() => document.forms[0].prepend(Object.assign(document.createElement("input"), { type: "hidden" })));

  const shifted = (await page.evaluate(order(password.n))) as { ok: boolean };
  expect(shifted.ok).toBe(false);
  expect(await page.evaluate(() => document.activeElement?.getAttribute("name") ?? null)).toBeNull();
  const moved = (await page.evaluate(order(password.n + 1))) as { ok: boolean };
  expect(moved.ok).toBe(true);
  expect(await page.evaluate(() => document.activeElement?.getAttribute("name"))).toBe("pw");
});

test("보기 단추가 앞에 있어도 판단이 고른 로그인 단추의 좌표만 돌려준다", async ({ page }) => {
  await page.setContent(`<form><input aria-label="아이디"><input type="password" aria-label="비밀번호">
    <button type="button" id="show">보기</button><button id="login">로그인</button></form>`);
  const digest = (await page.evaluate(command({ op: "digest" }))) as Digest;
  const login = digest.elements.find((each) => each.label === "로그인");
  expect(login).toBeDefined();

  const located = (await page.evaluate(
    command({ op: "locate", origin: digest.timeOrigin, n: login?.n, tag: "button", label: "로그인" }),
  )) as { ok: boolean; x: number; y: number };
  const box = await page.locator("#login").boundingBox();
  const show = await page.locator("#show").boundingBox();

  expect(located.ok).toBe(true);
  expect(box).not.toBeNull();
  expect(show).not.toBeNull();
  if (box && show) {
    expect(located.x).toBeGreaterThanOrEqual(box.x);
    expect(located.x).toBeLessThanOrEqual(box.x + box.width);
    expect(located.x < show.x || located.x > show.x + show.width).toBe(true);
  }
});
