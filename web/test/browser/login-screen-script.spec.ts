import { expect, test } from "@playwright/test";
import { loginScreenSources } from "./login-script-sources.ts";

/**
 * Control Plane의 기존 JavaScript 식과 이미지 TypeScript 원본을 같은 실제 Chrome 검사로 비교한다.
 * 화면 요약이 보이는 글과 요소만 담고 칸 값을 담지 않는지, 요소 찾기와 초점이 같은 문서의 같은 요소에만 되는지 본다
 * (docs/features/browser/in-chat-login/design.md 의 「PR8 화면 요약」, 「PR8 값 넣기와 제출의 경계」). 서버를 부르지 않는다.
 */

type Digest = {
  top: boolean;
  url: string;
  timeOrigin: number;
  texts: { n: number; text: string; within: number; dialog?: boolean }[];
  elements: {
    n: number;
    tag: string;
    type: string;
    label: string;
    form: number;
    href: string;
    checked?: boolean;
  }[];
  frames: { host: string }[];
};

function command(order: Record<string, unknown>) {
  return order;
}

for (const source of loginScreenSources) {
  test(`[${source.name}] 화면 요약은 보이는 글과 요소만 담고 칸의 값, 숨은 요소, 쿼리를 담지 않는다 @both`, async ({
    page,
  }) => {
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
    const digest = (await source.evaluate(
      page,
      command({ op: "digest" }),
    )) as Digest;
    const json = JSON.stringify(digest);

    expect(digest.top).toBe(true);
    expect(digest.url).toBe("https://login.example.com/login");
    expect(json).not.toContain("fos-test-secret");
    expect(json).not.toContain("숨김");
    expect(json).not.toContain("가림");
    expect(
      digest.elements.map((each) => [each.tag, each.type, each.label]),
    ).toEqual([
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

  test(`[${source.name}] 체크 상자, 스위치, 라디오만 지금 켜짐을 담고, 사람이 바꾸면 다시 읽을 때 바뀐다 @both`, async ({
    page,
  }) => {
    await page.setContent(`<input aria-label="아이디">
      <label><input type="checkbox"> [필수] 이용약관</label>
      <label><input type="checkbox" checked> [선택] 소식 받기</label>
      <input type="checkbox" id="sms" checked style="position:absolute;opacity:0;width:0;height:0"><label for="sms">[선택] 문자 받기</label>
      <label><input type="radio" name="age" checked> 만 14세 이상</label>
      <div role="switch" aria-checked="true">알림 받기</div>
      <button>계속</button>`);
    const read = async () =>
      (
        (await source.evaluate(page, command({ op: "digest" }))) as Digest
      ).elements.map((each) => [each.label, each.checked]);

    expect(await read()).toEqual([
      ["아이디", undefined],
      ["[필수] 이용약관", false],
      ["[선택] 소식 받기", true],
      ["[선택] 문자 받기", true],
      ["만 14세 이상", true],
      ["알림 받기", true],
      ["계속", undefined],
    ]);

    await page.getByLabel("[선택] 소식 받기").uncheck();
    expect((await read())[2]).toEqual(["[선택] 소식 받기", false]);
  });

  test(`[${source.name}] 요소 좌표는 같은 문서의 같은 번호와 이름표일 때만 주고, 초점은 입력 칸에만 준다 @both`, async ({
    page,
  }) => {
    await page.setContent(`<input aria-label="아이디"><button>로그인</button>`);
    const digest = (await source.evaluate(
      page,
      command({ op: "digest" }),
    )) as Digest;
    const [field, button] = digest.elements;

    const located = (await source.evaluate(
      page,
      command({
        op: "locate",
        origin: digest.timeOrigin,
        n: button.n,
        tag: "button",
        label: "로그인",
      }),
    )) as { ok: boolean; x?: number };
    expect(located.ok).toBe(true);
    expect(located.x).toBeGreaterThan(0);
    const otherLabel = (await source.evaluate(
      page,
      command({
        op: "locate",
        origin: digest.timeOrigin,
        n: button.n,
        tag: "button",
        label: "가입",
      }),
    )) as { ok: boolean };
    expect(otherLabel.ok).toBe(false);
    const otherDocument = (await source.evaluate(
      page,
      command({
        op: "locate",
        origin: digest.timeOrigin + 1,
        n: button.n,
        tag: "button",
        label: "로그인",
      }),
    )) as { ok: boolean };
    expect(otherDocument.ok).toBe(false);

    const focused = (await source.evaluate(
      page,
      command({
        op: "focus",
        origin: digest.timeOrigin,
        n: field.n,
        tag: "input",
        label: "아이디",
      }),
    )) as { ok: boolean };
    expect(focused.ok).toBe(true);
    expect(
      await page.evaluate(() =>
        document.documentElement.hasAttribute("data-fos-login"),
      ),
    ).toBe(true);
    const buttonFocus = (await source.evaluate(
      page,
      command({
        op: "focus",
        origin: digest.timeOrigin,
        n: button.n,
        tag: "button",
        label: "로그인",
      }),
    )) as { ok: boolean };
    expect(buttonFocus.ok).toBe(false);

    await page.fill("input", "fos-test-secret-C1");
    await source.evaluate(page, command({ op: "clear", ns: [field.n] }));
    expect(await page.inputValue("input")).toBe("");
  });

  test(`[${source.name}] 아이콘 단추는 옆의 이름을 title보다 먼저 쓰고 그 이름으로 좌표를 찾는다 @both`, async ({
    page,
  }) => {
    await page.setContent(
      '<div><button title="열기"><span style="display:block;width:20px;height:20px"></span></button><p>선택할 앱</p></div>',
    );
    const digest = (await source.evaluate(
      page,
      command({ op: "digest" }),
    )) as Digest;
    const button = digest.elements.find((element) => element.tag === "button")!;
    expect(button.label).toBe("선택할 앱");
    const located = (await source.evaluate(
      page,
      command({
        op: "locate",
        origin: digest.timeOrigin,
        n: button.n,
        tag: "button",
        label: button.label,
      }),
    )) as { ok: boolean };
    expect(located.ok).toBe(true);
  });

  test(`[${source.name}] 칸에 초점을 줄 때 사이트가 초점을 다른 요소로 옮기면 실패와 초점이 간 요소의 태그만 알리고 값은 알리지 않는다 @both`, async ({
    page,
  }) => {
    await page.setContent(
      `<form><input aria-label="아이디" value="fos-test-secret-F1"><button type="button" id="other">닫기</button></form>
      <script>document.querySelector("input").addEventListener("focus", () => document.getElementById("other").focus());</script>`,
    );
    const digest = (await source.evaluate(
      page,
      command({ op: "digest" }),
    )) as Digest;
    const field = digest.elements.find((element) => element.tag === "input")!;

    const focused = (await source.evaluate(
      page,
      command({
        op: "focus",
        origin: digest.timeOrigin,
        n: field.n,
        tag: "input",
        label: "아이디",
      }),
    )) as { ok: boolean; why: string };

    expect(focused.ok).toBe(false);
    expect(focused.why).toBe("active_button");
    expect(JSON.stringify(focused)).not.toContain("fos-test-secret");
  });

  test(`[${source.name}] 이름표 없는 칸 앞에 숨은 요소가 끼어 번호가 밀리면, 같은 번호의 다른 칸에 초점을 주지 않는다 @both`, async ({
    page,
  }) => {
    await page.setContent(
      `<form><input name="user"><input type="password" name="pw"></form>`,
    );
    const digest = (await source.evaluate(
      page,
      command({ op: "digest" }),
    )) as Digest & {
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
    await page.evaluate(() =>
      document.forms[0].prepend(
        Object.assign(document.createElement("input"), { type: "hidden" }),
      ),
    );

    const shifted = (await source.evaluate(page, order(password.n))) as {
      ok: boolean;
    };
    expect(shifted.ok).toBe(false);
    expect(
      await page.evaluate(
        () => document.activeElement?.getAttribute("name") ?? null,
      ),
    ).toBeNull();
    const moved = (await source.evaluate(page, order(password.n + 1))) as {
      ok: boolean;
    };
    expect(moved.ok).toBe(true);
    expect(
      await page.evaluate(() => document.activeElement?.getAttribute("name")),
    ).toBe("pw");
  });

  test(`[${source.name}] 보기 단추가 앞에 있어도 판단이 고른 로그인 단추의 좌표만 돌려준다 @both`, async ({
    page,
  }) => {
    await page.setContent(`<form><input aria-label="아이디"><input type="password" aria-label="비밀번호">
    <button type="button" id="show">보기</button><button id="login">로그인</button></form>`);
    const digest = (await source.evaluate(
      page,
      command({ op: "digest" }),
    )) as Digest;
    const login = digest.elements.find((each) => each.label === "로그인");
    expect(login).toBeDefined();

    const located = (await source.evaluate(
      page,
      command({
        op: "locate",
        origin: digest.timeOrigin,
        n: login?.n,
        tag: "button",
        label: "로그인",
      }),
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

  // 1x1 투명 PNG 다. 그림 크기는 width, height 속성이 정한다
  const DOT = Buffer.from(
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==",
    "base64",
  );

  test(`[${source.name}] 보이는 요소가 200개를 넘으면 문서 끝에 붙은 로그인 창의 칸과 단추를 먼저 담고 번호는 문서 차례 그대로다 @both`, async ({
    page,
  }) => {
    const links = Array.from(
      { length: 300 },
      (_, i) => `<a href="/goods/${i}">상품 ${i}</a>`,
    ).join("");
    await page.route("https://shop.example.com/**", (route) =>
      route.fulfill({
        contentType: "text/html; charset=utf-8",
        body: `<main>${links}</main>
        <div role="dialog" aria-modal="true" style="position:fixed;top:10px;left:10px;background:#fff">
          <input aria-label="아이디"><button type="button">카카오로 로그인</button></div>`,
      }),
    );
    await page.goto("https://shop.example.com/");
    const digest = (await source.evaluate(
      page,
      command({ op: "digest" }),
    )) as Digest;

    expect(digest.elements).toHaveLength(200);
    expect(digest.elements.map((each) => each.label)).toEqual(
      expect.arrayContaining(["아이디", "카카오로 로그인"]),
    );
    const numbers = digest.elements.map((each) => each.n);
    expect(numbers).toEqual([...numbers].sort((a, b) => a - b));
    expect(digest.elements.at(-1)!.label).toBe("카카오로 로그인");
    expect(digest.elements.at(-1)!.n).toBe(301);
  });

  test(`[${source.name}] 링크가 300개인 화면의 레이어 팝업 안 링크 모양 간편 로그인 단추는 조작 대상(읽기 식의 요소 번호)으로 주면 요약에 들고, 기본 200개 안의 대상은 요약을 바꾸지 않는다 @both`, async ({
    page,
  }) => {
    const links = Array.from(
      { length: 300 },
      (_, i) => `<a href="/goods/${i}">상품 ${i}</a>`,
    ).join("");
    await page.route("https://shop.example.com/**", (route) =>
      route.fulfill({
        contentType: "text/html; charset=utf-8",
        body: `<main>${links}</main>
        <div style="position:absolute;top:10px;left:10px;background:#fff"><a href="/oauth/kakao">카카오로 로그인</a></div>`,
      }),
    );
    await page.goto("https://shop.example.com/");
    const plain = (await source.evaluate(
      page,
      command({ op: "digest" }),
    )) as Digest;
    // 읽기 식은 보이는 요소를 1 부터 센다. 링크 300개 뒤의 레이어 링크가 e301 이다
    const targeted = (await source.evaluate(
      page,
      command({ op: "digest", refs: ["e301"] }),
    )) as Digest;
    const inside = (await source.evaluate(
      page,
      command({ op: "digest", refs: ["e1"] }),
    )) as Digest;

    expect(plain.elements.map((each) => each.label)).not.toContain(
      "카카오로 로그인",
    );
    expect(targeted.elements).toHaveLength(200);
    expect(targeted.elements.map((each) => each.label)).toContain(
      "카카오로 로그인",
    );
    expect(inside.elements).toEqual(plain.elements);
  });

  test(`[${source.name}] 그림은 알맞은 크기만 20개까지 담고 data:, blob: 주소를 이름으로 쓰지 않으며, box 는 같은 문서의 같은 그림에만 문서 기준 좌표를 준다 @both`, async ({
    page,
  }) => {
    const small = Array.from(
      { length: 22 },
      (_, i) => `<img src="/img/p${i}.png?v=1" width="80" height="30">`,
    ).join("");
    await page.route("https://login.example.com/**", (route) =>
      route.request().url().endsWith("/login")
        ? route.fulfill({
            contentType: "text/html; charset=utf-8",
            body: `<div style="height:1500px"></div><button>확인</button>
            <img id="data" src="data:image/png;base64,${DOT.toString("base64")}" width="120" height="40">
            <img id="blob" width="120" height="40">
            <img src="/img/huge.png" style="width:3000px;height:3000px"><img src="/img/icon.png" width="16" height="16">${small}`,
          })
        : route.fulfill({ contentType: "image/png", body: DOT }),
    );
    await page.goto("https://login.example.com/login");
    await page.evaluate(async () => {
      const blob = document.getElementById("blob") as HTMLImageElement;
      blob.src = URL.createObjectURL(
        await (await fetch("/img/dot.png")).blob(),
      );
      await blob.decode();
    });
    const digest = (await source.evaluate(
      page,
      command({ op: "digest" }),
    )) as Digest;
    const pictures = digest.elements.filter((each) => each.n >= 100000);

    expect(pictures.map((each) => [each.n, each.tag, each.label])).toEqual([
      [100000, "img", ""],
      [100001, "img", ""],
      ...Array.from({ length: 18 }, (_, i) => [100004 + i, "img", `p${i}.png`]),
    ]);
    expect(JSON.stringify(digest)).not.toMatch(/data:|blob:|base64/);

    const box = (order: Record<string, unknown>) =>
      source.evaluate(
        page,
        command({
          op: "box",
          origin: digest.timeOrigin,
          n: 100000,
          tag: "img",
          label: "",
          ...order,
        }),
      ) as Promise<{
        ok: boolean;
        x: number;
        y: number;
        width: number;
        height: number;
      }>;
    const picture = await box({});
    const placed = await page.evaluate(() => {
      const rect = document.getElementById("data")!.getBoundingClientRect();
      return {
        x: rect.left + window.scrollX,
        y: rect.top + window.scrollY,
        scrolled: window.scrollY,
      };
    });
    expect(picture.ok).toBe(true);
    expect(placed.scrolled).toBeGreaterThan(0);
    expect(picture.x).toBeCloseTo(placed.x, 0);
    expect(picture.y).toBeCloseTo(placed.y, 0);
    expect([picture.width, picture.height]).toEqual([120, 40]);
    expect((await box({ origin: digest.timeOrigin + 1 })).ok).toBe(false);
    expect((await box({ n: 100004 })).ok).toBe(false);
    expect((await box({ n: 100004, label: "p0.png" })).ok).toBe(true);
    const button = digest.elements.find((each) => each.label === "확인");
    expect((await box({ n: button?.n, tag: "button", label: "확인" })).ok).toBe(
      false,
    );
  });

  test(`[${source.name}] 문서 끝에 붙은 사이트 창의 글은 글 덩어리 150개 상한과 상관없이 맨 앞에 dialog 로 담는다 @both`, async ({
    page,
  }) => {
    const filler = Array.from(
      { length: 200 },
      (_, i) => `<p>본문 ${i}</p>`,
    ).join("");
    await page.route("https://login.example.com/**", (route) =>
      route.fulfill({
        contentType: "text/html; charset=utf-8",
        body: `<form><input type="password" aria-label="비밀번호"><button>로그인</button></form>${filler}
        <div role="dialog"><p>데이터 요청에 실패 하였습니다</p><button>확인</button></div>`,
      }),
    );
    await page.goto("https://login.example.com/login");
    const digest = (await source.evaluate(
      page,
      command({ op: "digest" }),
    )) as Digest;

    expect(digest.texts[0]).toMatchObject({
      n: 0,
      text: "데이터 요청에 실패 하였습니다",
      dialog: true,
    });
    expect(
      digest.texts.filter(
        (text) => text.text === "데이터 요청에 실패 하였습니다",
      ),
    ).toHaveLength(1);
    expect(digest.texts.filter((text) => !text.dialog)).toHaveLength(150);
    expect(digest.texts.map((text) => text.n)).toEqual(
      digest.texts.map((_, i) => i),
    );
  });
}
