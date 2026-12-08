import type { Page } from "../../node_modules/@playwright/test/index.js";
import { expect, setSession, test } from "./fixtures.ts";
import { clickAndWaitForResponse } from "./helpers.ts";

// 설정의 「내 프로필」 이 다섯 칸을 저장하고 다시 열어 보이며, 확인 전 칸을 확인하고, 꺼진 사용자에게는 고치지 못한다고 알린다
// (docs/features/memory/user-profile/spec.md 의 REQ1, REQ7, design.md 의 「화면(PR3)」).
// 저장 사례는 실제 Control Plane 을 쓴다. 기억이 없는 새 사용자는 접속 API 한 번으로 프로필이 켜진다.
// 확인 전 칸과 꺼진 사용자는 처음 나누기(모델 실행)를 거쳐야 생기므로 프로필 응답을 route 로 대역한다.

const LIMITS = { name: 20, region: 30, anniversaryName: 15, anniversaries: 10, job: 40, company: 40 };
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
  await expect(section(page, label).getByRole("status")).toHaveText("저장했어요");
}

test("다섯 칸을 저장하고 다시 열면 그 값이 보이며 주소 칸은 없다", async ({
  page,
  context,
  isolatedMember,
}) => {
  await setSession(context, isolatedMember);
  // 기억이 없는 새 사용자는 첫 접속에서 프로필이 켜진다(design.md 의 「켜지는 때」).
  expect((await page.request.post("/api/me/onboarding/visit")).ok()).toBe(true);

  await page.goto("/settings/profile");
  await expect(page.getByRole("heading", { name: "내 프로필", level: 1 })).toBeVisible();

  await section(page, "부를 이름").getByLabel("부를 이름").fill("지수");
  await saveSection(page, "부를 이름");

  await section(page, "말투").getByLabel("높임").selectOption("CASUAL");
  await section(page, "말투").getByLabel("길이").selectOption("SHORT");
  await saveSection(page, "말투");

  await section(page, "지역과 시간대").getByLabel("사는 지역").fill("서울 마포구");
  await section(page, "지역과 시간대").getByLabel("시간대").selectOption("Asia/Seoul");
  await saveSection(page, "지역과 시간대");

  await section(page, "생일과 기념일").getByLabel("생일 달").selectOption("3");
  await section(page, "생일과 기념일").getByLabel("생일 날").selectOption("2");
  await saveSection(page, "생일과 기념일");

  await section(page, "직업과 회사").getByLabel("직업").fill("백엔드 개발자");
  await saveSection(page, "직업과 회사");

  await page.reload();
  await expect(section(page, "부를 이름").getByLabel("부를 이름")).toHaveValue("지수");
  await expect(section(page, "말투").getByLabel("높임")).toHaveValue("CASUAL");
  await expect(section(page, "말투").getByLabel("길이")).toHaveValue("SHORT");
  await expect(section(page, "지역과 시간대").getByLabel("사는 지역")).toHaveValue("서울 마포구");
  await expect(section(page, "지역과 시간대").getByLabel("시간대")).toHaveValue("Asia/Seoul");
  await expect(section(page, "생일과 기념일").getByLabel("생일 달")).toHaveValue("3");
  await expect(section(page, "생일과 기념일").getByLabel("생일 날")).toHaveValue("2");
  await expect(section(page, "직업과 회사").getByLabel("직업")).toHaveValue("백엔드 개발자");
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
  await expect(name.getByRole("alert")).toHaveText("부를 이름은 20자까지 쓸 수 있어요.");

  await page.reload();
  await expect(section(page, "부를 이름").getByLabel("부를 이름")).toHaveValue("");
});

test("기억에서 가져온 확인 전 칸은 표시와 확인 단추를 보이고 확인하면 표시가 사라진다", async ({ page }) => {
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
  await page.route("**/api/me/profile", (route) => route.fulfill({ json: current() }));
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

test("처음 나누기가 끝나지 않은 사용자에게는 값만 보이고 고칠 수 없다고 알린다", async ({ page }) => {
  await page.route("**/api/me/profile", (route) =>
    route.fulfill({
      json: {
        active: false,
        name: EMPTY,
        tone: EMPTY,
        place: EMPTY,
        dates: EMPTY,
        work: EMPTY,
        limits: LIMITS,
      },
    }),
  );
  await page.goto("/settings/profile");

  await expect(page.getByTestId("profile-not-ready")).toBeVisible();
  await expect(page.getByRole("button", { name: "저장" })).toHaveCount(0);
  await expect(section(page, "부를 이름").getByLabel("부를 이름")).toBeDisabled();
});
