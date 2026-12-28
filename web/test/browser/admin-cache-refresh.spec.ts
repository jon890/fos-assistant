import type { Route } from "../../node_modules/@playwright/test/index.js";
import { expect, HOME_URL, setSession, test } from "./fixtures.ts";

/**
 * 관리자 「공통 지침」 화면의 「다시 읽기」 를 본다. 다시 읽기의 응답은 바꿔 끼운다. 실제 다시 읽기와 권한은 Control Plane 테스트가 본다.
 */

/** 지난 날짜라 날짜와 시각이 함께 보인다. UTC 01:05 는 한국 시간 10:05 다. */
const REFRESHED_AT = "2026-12-01T01:05:00Z";

function refreshed(kept: string[]) {
  return {
    caches: ["installation-settings", "instructions"].map((name) => ({
      name,
      size: 0,
      refreshedAt: REFRESHED_AT,
    })),
    kept,
  };
}

test("다시 읽기는 결과를 알리고 읽는 동안 다시 누르지 못하며 MEMBER 역할에게는 화면이 열리지 않는다 @both", async ({
  page,
  context,
}) => {
  const button = page.getByRole("button", { name: "다시 읽기" });
  const requests: string[] = [];
  let answer: (route: Route) => Promise<void> = async () => {};
  await page.route("**/api/admin/caches/refresh*", (route) => {
    const request = route.request();
    requests.push(`${request.method()} ${new URL(request.url()).search}`);
    return answer(route);
  });
  await page.goto("/admin/instructions");

  await test.step("읽는 동안 단추가 꺼지고, 모두 읽으면 한국 시간을 알린다", async () => {
    let release = () => {};
    const held = new Promise<void>((resolve) => {
      release = resolve;
    });
    answer = async (route) => {
      await held;
      await route.fulfill({ json: refreshed([]) });
    };
    await expect(
      page.getByText("데이터베이스에서 직접 고친 값을 서버에 바로 반영해요."),
    ).toBeVisible();
    await button.click();
    await expect(button).toBeDisabled();
    release();
    // 목록의 뼈대도 status 라 글로 찾는다.
    await expect(
      page.getByRole("status").filter({ hasText: "다시 읽었어요" }),
    ).toContainText("10:05");
    await expect(button).toBeEnabled();
    // 이름 없이 불러 모두 다시 읽는다.
    expect(requests).toEqual(["POST "]);
  });

  await test.step("다시 읽지 못한 것은 사람이 아는 이름으로, 모르는 이름은 그대로 알린다", async () => {
    answer = (route) =>
      route.fulfill({
        json: refreshed([
          "instructions",
          "installation-settings",
          "playbooks",
          "server-secrets",
          "unknown-name",
        ]),
      });
    await button.click();
    await expect(
      page.getByText(
        "다시 읽지 못해 옛 값을 계속 써요: 지시문, 설치 전체 설정, 공용 작업 지식, 서버 비밀값, unknown-name",
      ),
    ).toBeVisible();
    await expect(page.getByText(/다시 읽었어요/)).toHaveCount(0);
  });

  await test.step("실패하면 까닭을 보이고 다시 누를 수 있다", async () => {
    answer = (route) =>
      route.fulfill({
        status: 500,
        json: { code: "UNKNOWN_FOR_TEST", message: "서버가 읽지 못했어요." },
      });
    await button.click();
    await expect(page.getByText("서버가 읽지 못했어요.")).toBeVisible();
    await expect(button).toBeEnabled();
  });

  await test.step("성공 응답의 본문을 읽지 못해도 단추가 다시 켜지고 까닭을 보인다", async () => {
    answer = (route) =>
      route.fulfill({ contentType: "application/json", body: '{"caches":' });
    await button.click();
    await expect(page.getByText("요청을 처리하지 못했어요.")).toBeVisible();
    await expect(button).toBeEnabled();
  });

  await test.step("MEMBER 역할이 지시문 주소를 열면 홈으로 넘어간다", async () => {
    await setSession(context, {
      email: "member@example.com",
      name: "가족 사용자",
    });
    await page.goto("/admin/instructions");
    await expect(page).toHaveURL(HOME_URL);
    await expect(button).toHaveCount(0);
  });
});
