import { shoot } from "./warm-screenshot.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";
import { expect, setSession, test } from "./fixtures.ts";
import { clickAndWaitForResponse, expectCorner } from "./helpers.ts";

// 설정의 「내 프로필」 이 다섯 칸을 저장하고 다시 열어 보이며, 확인 전 칸을 확인하고, 꺼진 사용자에게는 고치지 못한다고 알린다
// (docs/features/memory/user-profile/spec.md 의 REQ1, REQ7, design.md 의 「화면(PR3)」).
// 저장 사례는 실제 Control Plane 을 쓴다. 기억이 없는 새 사용자는 접속 API 한 번으로 프로필이 켜진다.
// 확인 전 칸은 처음 나누기(모델 실행)를 거쳐야 생기므로 프로필 응답을 route 로 대역한다.

const LIMITS = {
  name: 20,
  region: 30,
  anniversaryName: 15,
  anniversaries: 10,
  job: 40,
  company: 40,
};
const EMPTY = { value: null, state: "EMPTY" };

function section(page: Page, label: string) {
  return page.getByRole("region", { name: label });
}

async function saveSection(page: Page, label: string) {
  await clickAndWaitForResponse(
    page,
    section(page, label).getByRole("button", { name: "저장" }),
    "PATCH",
    /^\/api\/me\/profile$/,
  );
  await expect(section(page, label).getByRole("status")).toHaveText(
    "저장했어요",
  );
}

test("설정 폼의 입력칸과 선택 상자는 높이가 같고 기본 단추는 넓은 화면에서만 낮으며 키보드 초점 선은 바깥으로 떨어진다 @both", async ({
  page,
  context,
  isolatedMember,
}, testInfo) => {
  await setSession(context, isolatedMember);
  expect((await page.request.post("/api/me/onboarding/visit")).ok()).toBe(true);
  await page.goto("/settings/profile");
  const name = section(page, "부를 이름").getByLabel("부를 이름");
  const select = section(page, "말투").getByLabel("높임");
  const save = section(page, "부를 이름").getByRole("button", { name: "저장" });
  await name.fill("지수");
  await page.keyboard.press("Tab");
  // 손가락으로 누르는 폭의 단추는 입력칸과 같고, 넓은 화면은 36px 이다(ui-redesign 스펙 REQ2).
  const saveHeight = testInfo.project.name === "mobile" ? "44px" : "36px";
  for (const [field, height] of [
    [name, "44px"],
    [select, "44px"],
    [save, saveHeight],
  ] as const) {
    await field.focus();
    await expect(field).toHaveCSS("height", height);
    await expectCorner(field, "top-left", "md");
    await expect(field).toHaveCSS("outline-style", "solid");
    await expect(field).toHaveCSS("outline-width", "2px");
    await expect(field).toHaveCSS("outline-offset", "2px");
  }
  await name.focus();
  await shoot(page, testInfo, "settings-profile");
});

test("다섯 칸을 저장하고 다시 열면 그 값이 보이며 주소 칸은 없다", async ({
  page,
  context,
  isolatedMember,
}) => {
  await setSession(context, isolatedMember);
  // 기억이 없는 새 사용자는 첫 접속에서 프로필이 켜진다(design.md 의 「켜지는 때」).
  expect((await page.request.post("/api/me/onboarding/visit")).ok()).toBe(true);

  await page.goto("/settings/profile");
  await expect(
    page.getByRole("heading", { name: "내 프로필", level: 1 }),
  ).toBeVisible();

  await section(page, "부를 이름").getByLabel("부를 이름").fill("지수");
  await saveSection(page, "부를 이름");

  await section(page, "말투").getByLabel("높임").selectOption("CASUAL");
  await section(page, "말투").getByLabel("길이").selectOption("SHORT");
  await saveSection(page, "말투");

  await section(page, "지역과 시간대")
    .getByLabel("사는 지역")
    .fill("서울 마포구");
  await section(page, "지역과 시간대")
    .getByLabel("시간대")
    .selectOption("Asia/Seoul");
  await saveSection(page, "지역과 시간대");

  await section(page, "생일과 기념일").getByLabel("생일 달").selectOption("3");
  await section(page, "생일과 기념일").getByLabel("생일 날").selectOption("2");
  await saveSection(page, "생일과 기념일");

  await section(page, "직업과 회사").getByLabel("직업").fill("백엔드 개발자");
  await saveSection(page, "직업과 회사");

  await page.reload();
  await expect(section(page, "부를 이름").getByLabel("부를 이름")).toHaveValue(
    "지수",
  );
  await expect(section(page, "말투").getByLabel("높임")).toHaveValue("CASUAL");
  await expect(section(page, "말투").getByLabel("길이")).toHaveValue("SHORT");
  await expect(
    section(page, "지역과 시간대").getByLabel("사는 지역"),
  ).toHaveValue("서울 마포구");
  await expect(section(page, "지역과 시간대").getByLabel("시간대")).toHaveValue(
    "Asia/Seoul",
  );
  await expect(
    section(page, "생일과 기념일").getByLabel("생일 달"),
  ).toHaveValue("3");
  await expect(
    section(page, "생일과 기념일").getByLabel("생일 날"),
  ).toHaveValue("2");
  await expect(section(page, "직업과 회사").getByLabel("직업")).toHaveValue(
    "백엔드 개발자",
  );
  // 지역은 시와 구까지만 담는다. 도로명과 번지를 넣는 칸이 없다(스펙 DECISION1).
  await expect(page.getByLabel(/주소|도로명|번지/)).toHaveCount(0);
});

test("상한을 넘는 부를 이름은 까닭을 보이며 거절되고 저장된 값은 그대로다", async ({
  page,
  context,
  isolatedMember,
}) => {
  await setSession(context, isolatedMember);
  expect((await page.request.post("/api/me/onboarding/visit")).ok()).toBe(true);
  await page.goto("/settings/profile");

  const name = section(page, "부를 이름");
  await name.getByLabel("부를 이름").fill("가".repeat(21));
  const rejected = page.waitForResponse(
    (response) =>
      response.request().method() === "PATCH" &&
      new URL(response.url()).pathname === "/api/me/profile",
  );
  await name.getByRole("button", { name: "저장" }).click();
  expect((await rejected).status()).toBe(400);
  await expect(name.getByRole("alert")).toHaveText(
    "부를 이름은 20자까지 쓸 수 있어요.",
  );

  await page.reload();
  await expect(section(page, "부를 이름").getByLabel("부를 이름")).toHaveValue(
    "",
  );
});

test("기억에서 가져온 확인 전 칸은 표시와 확인 단추를 보이고 확인하면 표시가 사라진다 @both", async ({
  page,
}) => {
  let state = "PENDING";
  const confirmed: string[] = [];
  const current = () => ({
    active: true,
    name: { value: "지수", state },
    tone: EMPTY,
    place: EMPTY,
    dates: EMPTY,
    work: EMPTY,
    limits: LIMITS,
  });
  await page.route("**/api/me/profile", (route) =>
    route.fulfill({ json: current() }),
  );
  await page.route("**/api/me/profile/*/confirm", (route) => {
    confirmed.push(new URL(route.request().url()).pathname);
    state = "CONFIRMED";
    return route.fulfill({ json: current() });
  });

  // 기억 화면 표시를 누르면 오는 주소다. 그 칸으로 스크롤해 강조한다.
  await page.goto("/settings/profile?confirm=name");
  const name = section(page, "부를 이름");
  await expect(name.getByText("기억에서 가져온 값, 확인 전")).toBeVisible();
  await expect(name).toHaveAttribute("data-focused", "true");
  await expect(name).toBeInViewport();
  await expect(name.getByLabel("부를 이름")).toHaveValue("지수");

  await clickAndWaitForResponse(
    page,
    name.getByRole("button", { name: "확인" }),
    "POST",
    /^\/api\/me\/profile\/name\/confirm$/,
  );
  await expect(name.getByText("기억에서 가져온 값, 확인 전")).toHaveCount(0);
  expect(confirmed).toEqual(["/api/me/profile/name/confirm"]);
});

test("처음 나누기가 끝나지 않은 사용자에게는 값만 보이고 고칠 수 없다고 알린다", async ({
  page,
  context,
  isolatedMember,
}) => {
  await setSession(context, isolatedMember);
  // 첫 접속 전에 기억이 있으면 처음 나누기를 기다려 프로필이 꺼진 채다. 테스트 서버는 하루 정리 실행기가 꺼져 있어
  // 지금 운영처럼 계속 꺼진 사용자가 된다(design.md 의 「켜지는 때(PR1, PR2)」).
  const memory = await page.request.post("/api/memories", {
    data: {
      scope: "USER",
      title: "매운 음식",
      content: "나는 매운 음식을 못 먹어",
      alwaysInject: false,
    },
  });
  expect(memory.ok()).toBe(true);
  const visit = await page.request.post("/api/me/onboarding/visit");
  expect(await visit.json()).toMatchObject({
    active: false,
    autoOpen: false,
    banner: false,
  });
  const write = await page.request.patch("/api/me/profile", {
    data: { name: "지수" },
  });
  expect(write.status()).toBe(409);

  await page.goto("/settings/profile");
  await expect(page.getByTestId("profile-not-ready")).toBeVisible();
  await expect(page.getByRole("button", { name: "저장" })).toHaveCount(0);
  await expect(
    section(page, "부를 이름").getByLabel("부를 이름"),
  ).toBeDisabled();
});

test("화면을 연 뒤 다른 곳에서 기념일이 더해졌으면 옛 화면 값으로 덮어쓰지 않고 바뀐 값을 불러온다", async ({
  page,
  context,
  isolatedMember,
}) => {
  await setSession(context, isolatedMember);
  expect((await page.request.post("/api/me/onboarding/visit")).ok()).toBe(true);
  await page.goto("/settings/profile");
  const dates = section(page, "생일과 기념일");
  await expect(dates.getByLabel("생일 달")).toHaveValue("");

  // 화면을 연 사이 비서가 대화로 결혼기념일을 더한 것과 같다.
  const elsewhere = await page.request.patch("/api/me/profile", {
    data: {
      dates: {
        birthday: null,
        anniversaries: [{ name: "결혼기념일", month: 5, day: 20, year: null }],
      },
    },
  });
  expect(elsewhere.ok()).toBe(true);

  await dates.getByLabel("생일 달").selectOption("3");
  await dates.getByLabel("생일 날").selectOption("2");
  // 화면은 본 값(빈 칸)을 expected 로 함께 보내고, 서버가 사용자 줄을 잠근 뒤 비교해 거절한다.
  const rejected = page.waitForResponse(
    (response) =>
      response.request().method() === "PATCH" &&
      new URL(response.url()).pathname === "/api/me/profile",
  );
  await dates.getByRole("button", { name: "저장" }).click();
  const response = await rejected;
  expect(response.status()).toBe(409);
  expect(response.request().postDataJSON()).toMatchObject({
    expected: { dates: null },
  });
  expect(await response.json()).toMatchObject({
    code: "PROFILE_FIELD_CHANGED",
  });
  await expect(dates.getByRole("alert")).toContainText(
    "그사이 이 칸이 다른 곳에서 바뀌었어요",
  );
  await expect(dates.getByLabel("기념일 1 이름")).toHaveValue("결혼기념일");

  const saved = (await (await page.request.get("/api/me/profile")).json()) as {
    dates: { value: { anniversaries: { name: string }[] } };
  };
  expect(saved.dates.value.anniversaries.map((item) => item.name)).toEqual([
    "결혼기념일",
  ]);
});

test.describe("처음부터 내 프로필 주소로 들어온 새 사용자", () => {
  test.use({ realOnboarding: true });

  test("접속이 프로필을 켠 뒤 다시 읽어 고칠 수 있는 화면을 보인다", async ({
    page,
    context,
    isolatedMember,
  }) => {
    await setSession(context, isolatedMember);
    // 접속 호출보다 프로필 읽기가 먼저 끝나 꺼져 보이더라도 접속이 끝난 뒤 다시 읽는다.
    await page.goto("/settings/profile");
    const onboarding = page.getByTestId("onboarding-dialog");
    await expect(onboarding).toBeVisible();
    await onboarding
      .getByRole("button", { name: "프로필 채우기 닫기" })
      .click();
    await expect(onboarding).toHaveCount(0);
    await expect(
      section(page, "부를 이름").getByLabel("부를 이름"),
    ).toBeEnabled();
    await expect(page.getByTestId("profile-not-ready")).toHaveCount(0);
  });
});

test("본인 정보 카드는 이름과 휴대폰 뒤 네 자리, 인증 앱만 보이고 적은 칸만 고치며, 끄고 지울 수 있다 @both", async ({
  page,
  context,
  isolatedMember,
}, testInfo) => {
  await setSession(context, isolatedMember);
  await page.goto("/settings/profile");
  const card = section(page, "본인 정보");
  await expect(card).toContainText("아직 저장한 본인 정보가 없어요");

  await test.step("직접 넣으면 보이는 칸만 나오고 생년월일은 저장됐다는 것만 보인다", async () => {
    await card.getByRole("button", { name: "직접 넣기" }).click();
    await card.getByLabel("이름").fill("김합성");
    await card.getByLabel("생년월일").fill("19990102");
    await card.getByLabel("휴대폰 번호").fill("010-0000-5678");
    await card.getByLabel("통신사").selectOption("SKT_MVNO");
    await card.getByLabel("인증 앱").fill("가짜톡");
    await clickAndWaitForResponse(
      page,
      card.getByRole("button", { name: "저장" }),
      "PATCH",
      /^\/api\/me\/identity$/,
    );
    await expect(card.getByRole("status")).toHaveText("저장했어요");
    await expect(card).toContainText("김합성");
    await expect(card).toContainText("뒤 네 자리 5678");
    await expect(card).toContainText("가짜톡");
    await expect(card).toContainText("생년월일, 통신사");
    await expect(card).not.toContainText("19990102");
    // 아직 쓴 적이 없으면 값이 없는 줄은 이름표까지 보이지 않는다(ui-redesign 스펙 REQ10).
    await expect(card).not.toContainText("마지막으로 쓴 때");
    // 손가락으로 누르는 폭은 44px, 넓은 화면은 36px 이다.
    const edit = card.getByRole("button", { name: "고치기" });
    expect((await edit.boundingBox())!.height).toBe(
      testInfo.project.name === "mobile" ? 44 : 36,
    );
  });

  await test.step("성별을 골라 저장하면 다시 열어도 저장됐다는 것만 보이고, 비워 두고 다른 칸을 고쳐도 남는다", async () => {
    await card.getByRole("button", { name: "고치기" }).click();
    await card.getByLabel("성별").selectOption({ label: "여" });
    await clickAndWaitForResponse(
      page,
      card.getByRole("button", { name: "저장" }),
      "PATCH",
      /^\/api\/me\/identity$/,
    );
    await expect(card).toContainText("생년월일, 성별, 통신사");
    await page.reload();
    await expect(card).toContainText("생년월일, 성별, 통신사");
    await card.getByRole("button", { name: "고치기" }).click();
    await expect(card.getByLabel("성별")).toHaveValue("");
    await card.getByLabel("인증 앱").fill("가짜패스");
    await card.getByRole("button", { name: "저장" }).click();
    await expect(card).toContainText("가짜패스");
    await expect(card).toContainText("생년월일, 성별, 통신사");
  });

  await test.step("틀린 번호는 까닭을 보이고 저장한 값을 바꾸지 않으며, 맞게 고치면 그 칸만 바뀐다", async () => {
    await card.getByRole("button", { name: "고치기" }).click();
    await card.getByLabel("휴대폰 번호").fill("123");
    await card.getByRole("button", { name: "저장" }).click();
    await expect(card.getByRole("alert")).toContainText("휴대폰 번호는 01로");
    await expect(card).toContainText("뒤 네 자리 5678");
    await card.getByLabel("휴대폰 번호").fill("01000001234");
    await card.getByRole("button", { name: "저장" }).click();
    await expect(card).toContainText("뒤 네 자리 1234");
    await expect(card).toContainText("김합성");
  });

  await test.step("끈 스위치는 다시 열어도 꺼져 있고, 지우면 값이 사라진다", async () => {
    await clickAndWaitForResponse(
      page,
      card.getByRole("switch", { name: "본인 정보 저장과 자동 요청" }),
      "PUT",
      /^\/api\/me\/identity\/enabled$/,
    );
    await page.reload();
    await expect(
      card.getByRole("switch", { name: "본인 정보 저장과 자동 요청" }),
    ).not.toBeChecked();
    await card.getByRole("button", { name: "지우기" }).click();
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "지우기" })
      .click();
    await expect(card).toContainText("아직 저장한 본인 정보가 없어요");
  });
});

test("저장한 계좌 카드는 실제 서버에 더하고 고치고 지우며, 번호는 누른 때만 보이고 가로로 넘치지 않는다 @both", async ({
  page,
  context,
  isolatedMember,
}) => {
  await setSession(context, isolatedMember);
  await page.goto("/settings/profile");
  const card = section(page, "저장한 계좌");
  await expect(card).toContainText("아직 저장한 계좌가 없어요");

  await test.step("더하면 뒤 네 자리만 보이고 다시 열어도 있다", async () => {
    await card.getByRole("button", { name: "계좌 더하기" }).click();
    await card.getByLabel("누구 계좌인가요").selectOption("FAMILY");
    await card.getByLabel("은행").fill("가짜은행");
    await card.getByLabel("별명").fill("지수 가짜");
    await card.getByLabel("예금주(선택)").fill("김합성");
    await card.getByLabel("계좌번호", { exact: true }).fill("110-000-004821");
    await clickAndWaitForResponse(
      page,
      card.getByRole("button", { name: "저장" }),
      "POST",
      /^\/api\/me\/accounts$/,
    );
    await expect(card.getByRole("status")).toHaveText("저장했어요");
    await page.reload();
    await expect(card.getByRole("list", { name: "가족 계좌" })).toContainText(
      "가짜은행 · 뒤 네 자리 4821 · 예금주 김합성",
    );
    await expect(card).not.toContainText("110000004821");
  });

  await test.step("누르면 저장한 번호가 보이고 화면이 넘치지 않는다", async () => {
    await card.getByRole("button", { name: "지수 가짜 번호 보기" }).click();
    await expect(card.getByText("110000004821", { exact: true })).toBeVisible();
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    ).toBe(true);
  });

  await test.step("이름표에 번호를 적으면 까닭을 보이고, 고치면 바뀌며, 지우면 없어진다", async () => {
    await card.getByRole("button", { name: "지수 가짜 고치기" }).click();
    await card.getByLabel("별명").fill("110000004821");
    await card.getByRole("button", { name: "저장" }).click();
    await expect(card.getByRole("alert")).toContainText(
      "번호는 번호 칸에만 적어 주세요",
    );
    await card.getByLabel("별명").fill("생활비");
    await card.getByRole("button", { name: "저장" }).click();
    await expect(card.getByRole("status")).toHaveText("저장했어요");
    await card.getByRole("button", { name: "생활비 지우기" }).click();
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "지우기" })
      .click();
    await expect(card).toContainText("아직 저장한 계좌가 없어요");
  });
});
