import { expect, test } from "@playwright/test";
import { loginFormSources } from "./login-script-sources.ts";

/**
 * Control Plane의 기존 JavaScript 식과 이미지 TypeScript 원본을 같은 실제 Chrome 검사로 비교한다.
 * 칸의 종류와 빈 칸 표시만 돌려주고 값과 화면 글을 돌려주지 않는지, 넣기 앞의 초점과 비우기 명령이 같은 칸을 다루는지 본다
 * (docs/features/browser/in-chat-login/design.md 의 「PR1 로그인 화면 판정」). 서버를 부르지 않는다.
 */

type Field = { n: number; kind: string; empty: boolean; invalid: boolean };
type State = {
  url: string;
  top: boolean;
  timeOrigin: number;
  newPassword: boolean;
  fields: Field[];
};

function read() {
  return null;
}

function command(value: object) {
  return value;
}

for (const source of loginFormSources) {
  test(`[${source.name}] 아이디와 비밀번호 화면은 종류만 돌려주고 값과 이름은 돌려주지 않는다 @both`, async ({
    page,
  }) => {
    await page.setContent(`
    <form><label for="u">아이디</label><input id="u" value="fos-test-user">
    <input type="password" value="fos-test-secret-1">
    <input type="hidden" name="token" value="x"><button>로그인</button></form>`);
    const state = (await source.evaluate(page, read())) as State;

    expect(state.top).toBe(true);
    expect(state.fields.map((field) => field.kind)).toEqual([
      "username",
      "password",
    ]);
    expect(state.fields.every((field) => !field.empty)).toBe(true);
    expect(JSON.stringify(state)).not.toContain("fos-test");
    expect(JSON.stringify(state)).not.toContain("아이디");
  });

  test(`[${source.name}] 인증번호 칸은 code 이고 카드 번호 칸과 보안코드 칸은 code 가 아니다 @both`, async ({
    page,
  }) => {
    await page.setContent(`
    <input placeholder="인증번호 6자리">
    <input autocomplete="one-time-code">
    <input placeholder="카드 번호">
    <input placeholder="보안코드">`);
    const state = (await source.evaluate(page, read())) as State;

    expect(state.fields.map((field) => field.kind)).toEqual([
      "code",
      "code",
      "text",
      "text",
    ]);
  });

  test(`[${source.name}] 아이디 표시가 없으면 비밀번호 앞의 가장 가까운 글자 칸이 아이디이고, 새 비밀번호와 aria-invalid 를 알린다 @both`, async ({
    page,
  }) => {
    await page.setContent(`
    <input name="q"><input name="who"><input type="password" aria-invalid="true">
    <input type="password" autocomplete="new-password">`);
    const state = (await source.evaluate(page, read())) as State;

    expect(state.fields.map((field) => field.kind)).toEqual([
      "text",
      "username",
      "password",
      "password",
    ]);
    expect(state.fields[2].invalid).toBe(true);
    expect(state.newPassword).toBe(true);
  });

  test(`[${source.name}] 숨은 칸과 읽기 전용 칸은 세지 않는다 @both`, async ({
    page,
  }) => {
    await page.setContent(`
    <input name="email" style="display:none"><input readonly name="id">
    <input type="email"><input type="password">`);
    const state = (await source.evaluate(page, read())) as State;

    expect(state.fields.map((field) => field.kind)).toEqual([
      "username",
      "password",
    ]);
  });

  // 카카오 계정 로그인 화면의 칸 구조다(2026-12-04 실제 화면에서 읽음). 처음 화면은 아이디와 비밀번호 칸이고, 제출 뒤 추가 인증은 새 문서 없이
  // 같은 문서 안에서 칸 없는 안내와 단추로 다시 그린다
  const KAKAO_LOGIN = `
  <div id="root"><form>
    <input type="text" name="loginId" autocomplete="webauthn" placeholder="카카오메일 아이디, 이메일, 전화번호 ">
    <input type="password" name="password" autocomplete="off" placeholder="비밀번호">
    <label><input type="checkbox" name="saveSignedIn">간편로그인 정보 저장</label>
    <button type="submit">로그인</button><button type="button">QR코드 로그인</button>
  </form></div>`;

  test(`[${source.name}] 카카오 계정 로그인 화면은 아이디와 비밀번호 칸이고, 같은 문서에 그린 추가 인증은 칸이 없다 @both`, async ({
    page,
  }) => {
    await page.setContent(KAKAO_LOGIN);
    const login = (await source.evaluate(page, read())) as State;

    expect(login.fields.map((field) => field.kind)).toEqual([
      "username",
      "password",
    ]);
    expect(login.newPassword).toBe(false);

    await page.evaluate(() => {
      document.getElementById("root")!.innerHTML =
        '<img alt="새로운 메시지를 확인해 주세요"><p>카카오톡으로 보낸 메시지를 확인해 주세요</p><button type="button">확인</button>';
    });
    const auth = (await source.evaluate(page, read())) as State;

    expect(auth.fields).toEqual([]);
    expect(auth.timeOrigin).toBe(login.timeOrigin);
  });

  test(`[${source.name}] 초점 명령은 종류가 같은 칸에만 초점을 주고 이미 있던 글을 고르며, 우리가 넣은 표시를 남긴다 @both`, async ({
    page,
  }) => {
    await page.setContent(
      `<input type="email" value="old"><input type="password">`,
    );

    expect(await source.evaluate(page, read())).toMatchObject({
      marked: false,
    });
    expect(
      await source.evaluate(
        page,
        command({ op: "focus", n: 0, kind: "password" }),
      ),
    ).toMatchObject({ ok: false });
    expect(
      await source.evaluate(
        page,
        command({ op: "focus", n: 0, kind: "username" }),
      ),
    ).toMatchObject({ ok: true });
    expect(await source.evaluate(page, read())).toMatchObject({
      marked: true,
    });
    await page.keyboard.insertText("new");
    expect(await page.locator("input[type=email]").inputValue()).toBe("new");
  });

  test(`[${source.name}] 제출 명령은 양식의 제출 단추 좌표를, 단추가 없으면 Enter 를 알린다 @both`, async ({
    page,
  }) => {
    await page.setContent(`
    <form><input type="email"><input type="password"><button type="button">보기</button><button>로그인</button></form>
    <div><input id="lone" type="password"></div>`);

    const withButton = (await source.evaluate(
      page,
      command({ op: "submit", n: 1 }),
    )) as {
      ok: boolean;
      enter: boolean;
      x: number;
      y: number;
    };
    expect(withButton).toMatchObject({ ok: true, enter: false });
    const box = await page
      .getByRole("button", { name: "로그인" })
      .boundingBox();
    expect(withButton.x).toBeCloseTo((box?.x ?? 0) + (box?.width ?? 0) / 2, 0);

    expect(
      await source.evaluate(page, command({ op: "submit", n: 2 })),
    ).toMatchObject({
      ok: true,
      enter: true,
    });
  });

  test(`[${source.name}] 비우기 명령은 그 종류의 칸만 비우고 입력 사건을 낸다 @both`, async ({
    page,
  }) => {
    await page.setContent(
      `<input type="email" value="fos-test-user"><input type="password" value="fos-test-secret-1">`,
    );
    await page.evaluate(() => {
      (window as unknown as { inputs: number }).inputs = 0;
      document.addEventListener(
        "input",
        () => (window as unknown as { inputs: number }).inputs++,
      );
    });

    expect(
      await source.evaluate(
        page,
        command({ op: "clear", kinds: ["password"] }),
      ),
    ).toMatchObject({ ok: true, cleared: 1 });
    expect(await page.locator("input[type=password]").inputValue()).toBe("");
    expect(await page.locator("input[type=email]").inputValue()).toBe(
      "fos-test-user",
    );
    expect(
      await page.evaluate(
        () => (window as unknown as { inputs: number }).inputs,
      ),
    ).toBe(1);
  });

  test(`[${source.name}] 제출 감지는 같은 이름의 격리 공간에서만 바인딩을 부르고, 화면을 옮겨도 다시 걸리며 로그인 양식만 값을 보낸다 @both`, async ({
    page,
  }) => {
    const pages: Record<string, string> = {
      "/login": `<form><input type="email" value="fos-test-user"><input type="password" value="fos-test-secret-1"><button type="button">로그인</button></form>`,
      "/change": `<form><input type="password" value="old"><input type="password" value="new"><button type="button">바꾸기</button></form>`,
      "/again": `<input name="login" value="fos-test-user-2"><input type="password" value="fos-test-secret-2"><span role="button">로그인</span>`,
    };
    await page.route("https://login.example.test/**", (route) =>
      route.fulfill({
        contentType: "text/html; charset=utf-8",
        body: pages[new URL(route.request().url()).pathname] ?? "",
      }),
    );
    // 이미 열린 로그인 화면에 화면을 연다. 운전기와 같은 순서로 지금 문서와 새 문서에 감지를 건다
    await page.goto("https://login.example.test/login");
    const cdp = await page.context().newCDPSession(page);
    const got: string[] = [];
    cdp.on("Runtime.bindingCalled", (event) => {
      if (event.name === "fosLoginSubmit") got.push(event.payload);
    });
    // Page 를 켜야 새 문서마다 격리 공간에 식이 걸린다
    await cdp.send("Runtime.enable");
    await cdp.send("Page.enable");
    await cdp.send("Runtime.addBinding", {
      name: "fosLoginSubmit",
      executionContextName: "fos-login-watch",
    });
    await cdp.send("Page.addScriptToEvaluateOnNewDocument", {
      source: source.expression(
        command({ op: "watch", binding: "fosLoginSubmit" }),
      ),
      worldName: "fos-login-watch",
    });
    const { frameTree } = await cdp.send("Page.getFrameTree");
    const { executionContextId } = await cdp.send("Page.createIsolatedWorld", {
      frameId: frameTree.frame.id,
      worldName: "fos-login-watch",
    });
    const armed = await cdp.send("Runtime.evaluate", {
      expression: source.expression(
        command({ op: "watch", binding: "fosLoginSubmit" }),
      ),
      contextId: executionContextId,
      returnByValue: true,
    });
    expect(armed.result.value).toEqual({ ok: true });
    // 원격 화면의 로그인 탭에도 기동 뒤 점검이 찾을 표시가 남는다
    expect(await source.evaluate(page, read())).toMatchObject({
      marked: true,
    });

    expect(
      await page.evaluate(
        () =>
          typeof (window as unknown as Record<string, unknown>).fosLoginSubmit,
      ),
    ).toBe("undefined");
    await page.getByRole("button", { name: "로그인" }).click();
    await page.goto("https://login.example.test/change");
    await page.getByRole("button", { name: "바꾸기" }).click();
    await page.goto("https://login.example.test/again");
    await page.locator("input[type=password]").press("Enter");

    // 첫 줄은 제출한 문서의 주소다. 서버가 로그인 호스트에서 보낸 값인지 본다
    await expect
      .poll(() =>
        got.map((payload) => {
          const line = payload.indexOf("\n");
          return {
            url: payload.slice(0, line),
            ...(JSON.parse(payload.slice(line + 1)) as object),
          };
        }),
      )
      .toEqual([
        {
          url: "https://login.example.test/login",
          username: "fos-test-user",
          password: "fos-test-secret-1",
          // 이름, id, 이름표가 없는 칸이라 견줄 정보가 없다
          field: "",
          screen: "",
        },
        {
          url: "https://login.example.test/again",
          username: "fos-test-user-2",
          password: "fos-test-secret-2",
          // 이름, id, 이름표가 없는 칸이라 견줄 정보가 없다
          field: "",
          screen: "",
        },
      ]);
  });
}
