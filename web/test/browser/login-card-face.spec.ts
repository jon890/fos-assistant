import type { Locator, Page } from "@playwright/test";
import { expect, test } from "./fixtures.ts";
import { STATE, cardWithLogin, serveState } from "./login-card-fixture.ts";
import { enterLogin, openSheet } from "./login-input.ts";

/*
 * 로그인 카드가 어느 사이트에 값을 넣는지 보이는 표시(파비콘, 공개 이름, 도메인)다. 근거는
 * docs/features/browser/in-chat-login/spec.md 의 REQ33, REQ41, REQ42, DECISION125 와 design.md 의 「로그인 카드의 사이트 표시」 다.
 */

/** 서버가 다시 만들어 보내는 파비콘의 대역이다. 1x1 PNG 다. */
const PNG =
  "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==";
/** 앞머리만 있어 브라우저가 그리지 못하는 PNG 다. */
const BROKEN_PNG = "data:image/png;base64,iVBORw0KGgo=";

const SHOP = {
  ...STATE,
  site: "shop.example",
  siteName: "shop.example",
  publicSiteName: "예시 상점",
  faviconDataUri: PNG,
};
const KAKAO = {
  site: "kakao.com",
  siteName: "카카오",
  publicSiteName: "Kakao",
  name: "카카오",
  faviconDataUri: PNG,
};

const narrow = (page: Page) => (page.viewportSize()?.width ?? 1280) < 1024;
const domainIn = (place: Locator) => place.getByTestId("login-card-domain");

/** 끝까지 보이는지 볼 도메인 줄과, 거기에 카드의 이름까지 더한 것이다. */
const DOMAIN = '[data-testid="login-card-domain"]';
const NAMES = `h3, ${DOMAIN}, span.font-bold`;

/** 파비콘이 실제로 그려졌는지 본다. 그림이 깨졌으면 요소가 있어도 너비가 0 이다. */
async function expectFavicon(place: Locator) {
  const icon = place.getByTestId("site-favicon");
  await expect(icon).toBeVisible();
  await expect
    .poll(() => icon.evaluate((img) => (img as HTMLImageElement).naturalWidth))
    .toBeGreaterThan(0);
}

test("접힌 카드, 펼친 머리, 휴대폰 입력창, 한 줄 카드가 같은 파비콘과 공개 이름, 도메인을 보이고 외부 그림을 부르지 않으며, 보인 도메인의 값만 보낸다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const images: string[] = [];
  const origin = new URL(test.info().project.use.baseURL ?? "http://localhost")
    .origin;
  page.on("request", (request) => {
    const url = request.url();
    if (
      request.resourceType() === "image" &&
      !url.startsWith("data:") &&
      new URL(url).origin !== origin
    )
      images.push(url);
  });
  const working = { ...SHOP, step: "WORKING", fields: [] };
  const { card, posts } = await cardWithLogin(
    page,
    SHOP,
    [{ ...working, working: "credentials" }],
    false,
  );

  await test.step("접힌 카드", async () => {
    const collapsed = card.getByTestId("login-card-open");
    await expect(collapsed).toContainText("예시 상점 로그인하기");
    await expect(domainIn(collapsed)).toHaveText("shop.example");
    await expectFavicon(collapsed);
    await collapsed.click();
  });

  const band = card.getByTestId("login-card-band");
  await test.step("펼친 머리와 로그인 단추", async () => {
    await expect(band.getByRole("heading")).toHaveText("예시 상점 로그인");
    await expect(domainIn(band)).toHaveText("shop.example");
    await expectFavicon(band);
    await expect(band.getByTestId("service-icon")).toHaveCount(0);
    await expect(
      card.getByRole("button", { name: "예시 상점으로 로그인", exact: true }),
    ).toBeVisible();
  });

  if (narrow(page))
    await test.step("휴대폰 입력창", async () => {
      const sheet = await openSheet(page, card, "아이디");
      await expect(sheet.getByRole("heading")).toHaveText("예시 상점 로그인");
      await expect(domainIn(sheet)).toHaveText("shop.example");
      await expectFavicon(sheet);
      await sheet.getByRole("button", { name: "닫기" }).click();
      await expect(sheet).toBeHidden();
    });

  await test.step("제출한 뒤의 한 줄 카드", async () => {
    await enterLogin(
      page,
      card,
      [
        ["아이디", "fos-test-user"],
        ["비밀번호", "fos-test-secret-Fc1"],
      ],
      "예시 상점으로 로그인",
    );
    const line = card.getByTestId("login-card-working");
    await expect(line).toContainText("예시 상점 로그인 정보를 확인했어요");
    await expect(domainIn(line)).toHaveText("shop.example");
    await expectFavicon(line);
    expect(posts).toEqual([
      {
        site: "shop.example",
        username: "fos-test-user",
        password: "fos-test-secret-Fc1",
      },
    ]);
  });
  expect(images).toEqual([]);
});

test("파비콘이 없거나 그리지 못하면 글자 아이콘으로 돌아가고, 그릴 수 있는 그림이 오면 다시 그린다", async ({
  page,
}) => {
  await page.clock.install();
  const broken = { ...SHOP, faviconDataUri: BROKEN_PNG };
  const { card } = await cardWithLogin(page, broken, []);
  const show = await serveState(page, broken);
  const band = card.getByTestId("login-card-band");
  await expect(band.getByTestId("service-icon")).toHaveText("예");
  await expect(band.getByTestId("site-favicon")).toHaveCount(0);

  await show(SHOP);
  await expectFavicon(band);

  await show({ ...SHOP, faviconDataUri: undefined });
  await expect(band.getByTestId("service-icon")).toHaveText("예");

  // 외부 주소가 오면 화면이 부르지 않고 버린다
  await show({ ...SHOP, faviconDataUri: "https://shop.example/icon.png" });
  await expect(band.getByTestId("site-favicon")).toHaveCount(0);
  await expect(band.getByTestId("service-icon")).toHaveText("예");
});

test("제공자 계정 단계로 가면 머리와 입력창, 접힌 줄이 제공자의 표시와 도메인으로 바뀌고 값도 그 도메인으로 가며, 돌아오면 처음 표시로 돌아온다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const kakao = { ...SHOP, provider: KAKAO };
  const { card, posts } = await cardWithLogin(page, SHOP, [
    { ...kakao, step: "WORKING", fields: [], working: "credentials" },
  ]);
  const show = await serveState(page, SHOP);
  const band = card.getByTestId("login-card-band");
  await expect(domainIn(band)).toHaveText("shop.example");

  await show(kakao);
  await expect(band.getByRole("heading")).toHaveText("Kakao 로그인");
  await expect(domainIn(band)).toHaveText("kakao.com");
  await expect(card).not.toContainText("shop.example");
  await expect(band).toHaveCSS("background-color", "rgb(254, 229, 0)");
  await expect(card.getByTestId("login-card-provider")).toHaveText(
    "카카오 계정으로 로그인",
  );
  if (narrow(page)) {
    const sheet = await openSheet(page, card, "아이디");
    await expect(domainIn(sheet)).toHaveText("kakao.com");
    await sheet.getByRole("button", { name: "닫기" }).click();
  }

  await test.step("제공자의 그림이 없으면 원래 사이트의 그림 대신 제공자의 글자 아이콘이다", async () => {
    await show({
      ...SHOP,
      provider: { ...KAKAO, faviconDataUri: undefined },
    });
    await expect(band.getByTestId("site-favicon")).toHaveCount(0);
    await expect(band.getByTestId("service-icon")).toHaveText("K");
  });

  await test.step("원래 사이트로 돌아오면 처음 표시다", async () => {
    await show(SHOP);
    await expect(band.getByRole("heading")).toHaveText("예시 상점 로그인");
    await expect(domainIn(band)).toHaveText("shop.example");
    await expectFavicon(band);
  });

  await test.step("제공자 단계에서 낸 값은 보인 도메인과 함께 가고 접힌 줄도 제공자다", async () => {
    await show(kakao);
    await enterLogin(
      page,
      card,
      [
        ["아이디", "fos-test-user"],
        ["비밀번호", "fos-test-secret-Fc2"],
      ],
      "로그인",
    );
    expect(posts).toEqual([
      expect.objectContaining({ site: await domainText(band, card) }),
    ]);
    const line = card.getByTestId("login-card-working");
    await expect(line).toContainText("Kakao 로그인 정보를 확인했어요");
  });
});

/** 제출 뒤에는 머리 띠가 접힌 줄로 바뀌므로 남아 있는 도메인 글을 읽는다. */
async function domainText(band: Locator, card: Locator) {
  await expect(band).toHaveCount(0);
  return (await domainIn(card).first().textContent()) ?? "";
}

test("이름과 도메인이 같거나 이름이 다른 주소처럼 보이거나 제어 문자가 들어도 카드는 속지 않는 이름과 도메인을 보인다", async ({
  page,
}) => {
  await page.clock.install();
  const { card } = await cardWithLogin(page, SHOP, []);
  const show = await serveState(page, SHOP);
  const band = card.getByTestId("login-card-band");
  const heading = band.getByRole("heading");

  await show({ ...SHOP, publicSiteName: undefined });
  await expect(heading).toHaveText("shop.example 로그인");
  await expect(domainIn(band)).toHaveCount(0);

  await show({ ...SHOP, siteName: "상점", publicSiteName: "kakao.com" });
  await expect(heading).toHaveText("상점 로그인");
  await expect(domainIn(band)).toHaveText("shop.example");
  await expect(card).not.toContainText("kakao.com");

  await show({ ...SHOP, publicSiteName: "예시\u202e\u0007\n  상점" });
  await expect(heading).toHaveText("예시 상점 로그인");
  expect(await heading.textContent()).toBe("예시 상점 로그인");

  await show({ ...SHOP, publicSiteName: "<b>상점</b>" });
  await expect(heading).toHaveText("shop.example 로그인");
  await expect(heading.locator("b")).toHaveCount(0);
});

test("긴 이름과 긴 도메인은 밝은 테마와 어두운 테마, 큰 글자에서도 잘리지 않고 줄을 바꿔 끝까지 보인다 @both", async ({
  page,
}) => {
  await page.clock.install();
  if (narrow(page)) await page.setViewportSize({ width: 360, height: 740 });
  const long = {
    ...SHOP,
    site: `${"long-login-domain-".repeat(3)}end.example`,
    siteName: "상점",
    publicSiteName: "아주긴이름의상점".repeat(8),
  };
  const { card } = await cardWithLogin(page, long, [], false);
  const collapsed = card.getByTestId("login-card-open");
  const band = card.getByTestId("login-card-band");
  const sheet = page.getByTestId("login-sheet");

  const looks = async (place: Locator, name: string, names = NAMES) => {
    for (const dark of [false, true])
      for (const size of ["100%", "200%"])
        await test.step(`${name}, ${dark ? "어두운" : "밝은"} 테마, 글자 ${size}`, async () => {
          await page.evaluate(
            ([on, fontSize]) => {
              const root = document.documentElement;
              root.classList.toggle("dark", on as boolean);
              root.style.fontSize = fontSize as string;
            },
            [dark, size],
          );
          await expect(domainIn(place)).toHaveText(long.site);
          await expect(place).toContainText(long.publicSiteName);
          await expectWhole(place, names);
          await expectFavicon(place);
        });
    await page.evaluate(() => {
      document.documentElement.classList.remove("dark");
      document.documentElement.style.fontSize = "";
    });
  };

  await looks(collapsed, "접힌 카드");
  await collapsed.click();
  await looks(band, "펼친 머리");
  if (narrow(page)) {
    await openSheet(page, card, "아이디");
    const head = sheet.getByTestId("login-sheet-head");
    // 입력창의 이름은 두 줄로 줄이므로 도메인만 끝까지 본다
    await looks(head, "휴대폰 입력창", DOMAIN);
    await test.step("큰 글자에서도 머리가 입력 칸을 화면 밖으로 밀지 않는다", async () => {
      await page.evaluate(() => {
        document.documentElement.style.fontSize = "200%";
      });
      await expect(sheet.locator("form")).toBeInViewport({ ratio: 0.9 });
      await sheet.getByLabel("아이디").focus();
      await expect(sheet.getByLabel("아이디")).toBeInViewport();
    });
  }
});

/**
 * `selector` 로 고른 이름과 도메인의 글줄이 모두 제 자리와 화면 폭 안에 있고 끝줄까지 볼 수 있는지 본다. 넘쳐 잘린 글자가 있으면 어긋난다.
 */
async function expectWhole(place: Locator, selector: string) {
  const cut = await place.evaluate((root, selector) => {
    const names = root.querySelectorAll<HTMLElement>(selector);
    return [...names].flatMap((element) => {
      const lines = () => {
        const range = document.createRange();
        range.selectNodeContents(element);
        return [...range.getClientRects()];
      };
      const frame = root.getBoundingClientRect();
      const left = Math.max(0, frame.left) - 1;
      const right = Math.min(window.innerWidth, frame.right) + 1;
      const wide = lines().some(
        (line) => line.left < left || line.right > right,
      );
      element.scrollIntoView({ block: "end" });
      const box = root.getBoundingClientRect();
      const last = lines().at(-1);
      const hidden = !last || last.bottom > box.bottom + 1;
      return wide || hidden || element.scrollWidth > element.clientWidth + 1
        ? [
            `${element.textContent}: 가로 ${wide}, 아래 ${hidden}, 폭 ${element.scrollWidth}/${element.clientWidth}, 끝 ${last?.bottom}/${box.bottom}`,
          ]
        : [];
    });
  }, selector);
  expect(cut).toEqual([]);
}

/** 글줄이 모두 화면과 스크롤되는 조상의 보이는 자리 안에 있는가. 재는 동안 아무것도 스크롤하지 않는다. */
function linesInView(place: Locator) {
  return place.evaluate((element) => {
    const range = document.createRange();
    range.selectNodeContents(element);
    const lines = [...range.getClientRects()];
    let top = 0;
    let bottom = window.innerHeight;
    for (let box = element.parentElement; box; box = box.parentElement) {
      if (getComputedStyle(box).overflowY === "visible") continue;
      const rect = box.getBoundingClientRect();
      top = Math.max(top, rect.top);
      bottom = Math.min(bottom, rect.bottom);
    }
    return (
      lines.length > 0 &&
      lines.every(
        (line) =>
          line.top >= top - 1 &&
          line.bottom <= bottom + 1 &&
          line.left >= -1 &&
          line.right <= window.innerWidth + 1,
      )
    );
  });
}

for (const [size, pack, fontSize] of [
  ["기본 글자", null, ""],
  ["큰 글자 테마", "large-text", ""],
  ["글자 200%", null, "200%"],
] as const)
  test(`키보드가 올라온 낮은 휴대폰 화면에서도 긴 이름은 두 줄로 줄고 도메인은 스크롤하지 않아도 온전히 보인다 (${size}) @both`, async ({
    page,
  }) => {
    await page.setViewportSize({ width: 360, height: 740 });
    const shop = {
      ...SHOP,
      site: "members.example-shop.com",
      publicSiteName: "아주긴이름의상점".repeat(8),
    };
    const { card } = await cardWithLogin(page, shop, []);
    const sheet = await openSheet(page, card, "비밀번호");
    await page.evaluate(
      ([pack, fontSize]) => {
        const root = document.documentElement;
        if (pack) root.dataset.themePack = pack;
        root.style.fontSize = fontSize ?? "";
      },
      [pack, fontSize],
    );
    await page.setViewportSize({ width: 360, height: 340 });

    const head = sheet.getByTestId("login-sheet-head");
    const domain = domainIn(head);
    await expect(domain).toHaveText(shop.site);
    await expect.poll(() => linesInView(domain)).toBe(true);
    const title = head.getByRole("heading");
    expect(
      await title.evaluate((element) =>
        Math.round(
          element.clientHeight /
            Number.parseFloat(getComputedStyle(element).lineHeight),
        ),
      ),
    ).toBe(2);
    await expect(head.getByRole("button", { name: "닫기" })).toBeInViewport({
      ratio: 1,
    });

    // 비밀번호를 치는 동안에도 치는 칸과 도메인이 함께 보인다
    const password = sheet.getByLabel("비밀번호", { exact: true });
    await password.fill("secret");
    await password.scrollIntoViewIfNeeded();
    expect(await linesInView(domain)).toBe(true);
    // 글자 200% 의 칸은 남은 자리보다 높아 위아래 여백이 조금 가려진다
    await expect(password).toBeInViewport({ ratio: fontSize ? 0.75 : 0.9 });
  });

test("도메인이 곧 이름인 사이트는 낮은 휴대폰 화면에서도 입력창 제목을 줄이지 않는다", async ({
  page,
}) => {
  await page.setViewportSize({ width: 360, height: 740 });
  const site = `${"long-login-domain-".repeat(3)}end.example`;
  const { card } = await cardWithLogin(
    page,
    { ...SHOP, site, siteName: site, publicSiteName: undefined },
    [],
  );
  const sheet = await openSheet(page, card, "아이디");
  await page.setViewportSize({ width: 360, height: 340 });
  const title = sheet.getByTestId("login-sheet-head").getByRole("heading");
  await expect(title).toHaveText(`${site} 로그인`);
  await expect.poll(() => linesInView(title)).toBe(true);
  expect(
    await title.evaluate(
      (element) => element.scrollHeight - element.clientHeight,
    ),
  ).toBeLessThanOrEqual(1);
});
