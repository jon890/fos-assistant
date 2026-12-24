import { expect, test } from "./fixtures.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";

// 설정 「아침 브리핑」 의 웹 서비스 줄이다(docs/features/proactive/briefing-personalization/spec.md 의 REQ5, REQ7).
// `/api/briefing` 과 웹 서비스 API, 저장한 로그인 목록은 route 로 대역한다.
// 주소 검사, 다른 사용자의 저장한 로그인 거절, 「로그인 필요」 를 붙이고 지우는 때는 Control Plane 통합 테스트가 본다.
// 사이트 이름과 주소는 예시 도메인만 쓴다.

type WebService = {
  id: string;
  name: string;
  url: string;
  read: string;
  enabled: boolean;
  loginRequired: boolean;
};

type Setting = {
  enabled: boolean;
  time: string;
  nextFireAt: string | null;
  instruction: string | null;
  connectors: Array<{
    connectorId: string;
    title: string;
    lineSummary: string | null;
    enabled: boolean;
    instruction: string | null;
  }> | null;
  webServices: WebService[] | null;
};

const LOGIN = {
  site: "example.com",
  siteName: "가족 캘린더",
  kind: "LOGIN",
  username: "fam***",
  savedAt: "2026-12-01T00:00:00Z",
  lastUsedAt: null,
  status: "OK",
  enabled: true,
  history: [],
  method: null,
  identity: null,
};

const SIMPLE_AUTH = { ...LOGIN, site: "example.org", kind: "SIMPLE_AUTH" };

function baseSetting(webServices: WebService[] | null): Setting {
  return {
    enabled: true,
    time: "07:00",
    nextFireAt: "2026-12-12T22:00:00Z",
    instruction: null,
    connectors: [
      {
        connectorId: "mail",
        title: "메일",
        lineSummary: null,
        enabled: true,
        instruction: "",
      },
    ],
    webServices,
  };
}

const CALENDAR: WebService = {
  id: "w0000000a",
  name: "가족 캘린더",
  url: "https://calendar.example.com/home",
  read: "오늘과 내일 일정",
  enabled: true,
  loginRequired: false,
};

/** 웹 서비스 API 를 대역한다. 받은 요청을 순서대로 남기고, 지금 목록을 돌려준다. */
async function fakeBriefing(
  page: Page,
  { web, logins }: { web: WebService[] | null; logins: object[] },
) {
  const requests: Array<{ method: string; path: string; body: unknown }> = [];
  let current = baseSetting(web);
  let next = 1;
  await page.route("**/api/browser/saved-logins", (route: Route) =>
    route.fulfill({ json: { available: true, items: logins, deleted: [] } }),
  );
  await page.route("**/api/briefing", (route: Route) =>
    route.fulfill({ json: current }),
  );
  await page.route("**/api/briefing/web-services", async (route: Route) => {
    const body = route.request().postDataJSON() as {
      site?: string;
      url?: string | null;
      read: string;
    };
    requests.push({ method: "POST", path: "", body });
    const url = body.url ?? `https://${body.site}/`;
    const added: WebService = {
      id: `w${String(next++).padStart(8, "0")}`,
      name: body.site ? "가족 캘린더" : new URL(url).hostname,
      url,
      read: body.read.trim(),
      enabled: true,
      loginRequired: false,
    };
    current = {
      ...current,
      webServices: [...(current.webServices ?? []), added],
    };
    await route.fulfill({ json: current });
  });
  await page.route("**/api/briefing/web-services/*", async (route: Route) => {
    const method = route.request().method();
    const id = new URL(route.request().url()).pathname.split("/").at(-1) ?? "";
    const body = method === "PATCH" ? route.request().postDataJSON() : null;
    requests.push({ method, path: id, body });
    const rows = current.webServices ?? [];
    current = {
      ...current,
      webServices:
        method === "DELETE"
          ? rows.filter((row) => row.id !== id)
          : rows.map((row) =>
              row.id === id
                ? { ...row, ...(body as Partial<WebService>) }
                : row,
            ),
    };
    await route.fulfill({ json: current });
  });
  return requests;
}

function webRow(page: Page, name: string) {
  return page
    .getByRole("listitem")
    .filter({ has: page.getByText(name, { exact: true }) });
}

test("웹 서비스를 저장한 로그인이나 주소로 더하고 지우며 읽지 못한 목록과 로그인 필요를 알린다", async ({
  page,
}) => {
  await test.step("저장한 로그인을 골라 읽을 것을 쓰고 더하면 목록에 켜진 「웹」 줄이 생긴다", async () => {
    const requests = await fakeBriefing(page, {
      web: [],
      logins: [LOGIN, SIMPLE_AUTH],
    });

    await page.goto("/settings/briefing");
    await page.getByRole("button", { name: "웹 서비스 더하기" }).click();
    const choice = page.getByLabel("저장한 로그인에서 고르기");
    await expect(choice).toHaveValue("example.com");
    await expect(choice.locator("option")).toHaveText([
      "가족 캘린더 (example.com)",
      "주소 적기",
    ]);
    const add = page.getByRole("button", { name: "더하기", exact: true });
    await expect(add).toBeDisabled();
    await page.getByLabel("브리핑에서 읽을 것").fill("   ");
    await expect(add).toBeDisabled();
    await page.getByLabel("브리핑에서 읽을 것").fill("오늘과 내일 일정");
    await add.click();

    const row = webRow(page, "가족 캘린더");
    await expect(row.getByText("웹", { exact: true })).toBeVisible();
    await expect(row.getByText("example.com", { exact: true })).toBeVisible();
    await expect(
      page.getByRole("switch", { name: "가족 캘린더", exact: true }),
    ).toBeChecked();
    await expect(page.getByLabel("가족 캘린더 읽을 것")).toHaveValue(
      "오늘과 내일 일정",
    );
    await expect(page.getByLabel("브리핑에서 읽을 것")).toHaveCount(0);
    expect(requests).toEqual([
      {
        method: "POST",
        path: "",
        body: { site: "example.com", url: null, read: "오늘과 내일 일정" },
      },
    ]);
  });

  await test.step("저장한 로그인이 없으면 주소를 적어 더하고, 주소가 거절되면 까닭과 할 일을 알린다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const requests = await fakeBriefing(page, { web: [], logins: [] });
    let rejected = false;
    await page.route("**/api/briefing/web-services", async (route) => {
      if (rejected) return route.fallback();
      rejected = true;
      await route.fulfill({
        status: 400,
        json: { code: "BRIEFING_WEB_NOT_HTTPS", message: "not https" },
      });
    });

    await page.goto("/settings/briefing");
    await page.getByRole("button", { name: "웹 서비스 더하기" }).click();
    await expect(page.getByLabel("저장한 로그인에서 고르기")).toHaveCount(0);
    await expect(
      page.getByText("저장한 로그인이 없으면 주소를 적어요.", { exact: false }),
    ).toBeVisible();
    const add = page.getByRole("button", { name: "더하기", exact: true });
    await page.getByLabel("브리핑에서 읽을 것").fill("이번 주 공지");
    await expect(add).toBeDisabled();
    await page.getByLabel("주소").fill("http://notice.example.net/board");
    await add.click();
    await expect(
      page.getByText("https:// 로 시작하는 주소를 적어 주세요."),
    ).toBeVisible();
    await expect(page.getByLabel("주소")).toHaveValue(
      "http://notice.example.net/board",
    );

    await page.getByLabel("주소").fill("https://notice.example.net/board");
    await add.click();
    await expect(
      webRow(page, "notice.example.net").getByText("웹", { exact: true }),
    ).toBeVisible();
    expect(requests).toEqual([
      {
        method: "POST",
        path: "",
        body: { url: "https://notice.example.net/board", read: "이번 주 공지" },
      },
    ]);
  });

  await test.step("저장한 로그인을 고른 뒤 주소 적기로 바꾸면 주소만으로 더한다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const requests = await fakeBriefing(page, { web: [], logins: [LOGIN] });

    await page.goto("/settings/briefing");
    await page.getByRole("button", { name: "웹 서비스 더하기" }).click();
    await expect(page.getByLabel("바로 열 주소(비우면 첫 화면)")).toBeVisible();
    await page.getByLabel("저장한 로그인에서 고르기").selectOption("주소 적기");
    await page.getByLabel("주소").fill("https://board.example.net/");
    await page.getByLabel("브리핑에서 읽을 것").fill("새 글");
    await page.getByRole("button", { name: "더하기", exact: true }).click();

    await expect(webRow(page, "board.example.net")).toBeVisible();
    expect(requests[0]?.body).toEqual({
      url: "https://board.example.net/",
      read: "새 글",
    });
  });

  await test.step("지우기를 확인하면 그 줄이 목록에서 빠지고, 취소하면 남는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const requests = await fakeBriefing(page, { web: [CALENDAR], logins: [] });

    await page.goto("/settings/briefing");
    await page.getByRole("button", { name: "가족 캘린더 지우기" }).click();
    const dialog = page.getByRole("alertdialog");
    await expect(dialog).toContainText("저장한 로그인은 그대로 남아요.");
    await dialog.getByRole("button", { name: "취소" }).click();
    await expect(webRow(page, "가족 캘린더")).toBeVisible();
    expect(requests).toEqual([]);

    await page.getByRole("button", { name: "가족 캘린더 지우기" }).click();
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "지우기" })
      .click();
    await expect(page.getByLabel("가족 캘린더 읽을 것")).toHaveCount(0);
    await expect(page.getByRole("alertdialog")).toHaveCount(0);
    expect(requests).toEqual([
      { method: "DELETE", path: "w0000000a", body: null },
    ]);
    await expect(page.getByRole("switch", { name: "메일" })).toBeVisible();
  });

  await test.step("이미 지운 웹 서비스를 지우면 안내 없이 그 줄만 목록에서 빠진다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeBriefing(page, { web: [CALENDAR], logins: [] });
    await page.route("**/api/briefing/web-services/*", (route) =>
      route.fulfill({
        status: 404,
        json: { code: "BRIEFING_WEB_SERVICE_NOT_FOUND", message: "gone" },
      }),
    );

    await page.goto("/settings/briefing");
    await page.getByRole("button", { name: "가족 캘린더 지우기" }).click();
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "지우기" })
      .click();
    await expect(page.getByLabel("가족 캘린더 읽을 것")).toHaveCount(0);
    await expect(
      page.getByText("이미 지운 웹 서비스예요", { exact: false }),
    ).toHaveCount(0);
    await expect(page.getByRole("switch", { name: "메일" })).toBeVisible();
  });

  await test.step("마지막 읽기에서 로그인이 풀린 줄에만 「로그인 필요」 가 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeBriefing(page, {
      web: [
        CALENDAR,
        {
          ...CALENDAR,
          id: "w0000000b",
          name: "관리비",
          url: "https://bill.example.net/",
          loginRequired: true,
        },
      ],
      logins: [],
    });

    await page.goto("/settings/briefing");
    const bill = webRow(page, "관리비");
    await expect(bill.getByText("로그인 필요", { exact: true })).toBeVisible();
    await expect(
      bill.getByText("지난 브리핑에서 로그인이 풀려 읽지 못했어요.", {
        exact: false,
      }),
    ).toBeVisible();
    await expect(
      webRow(page, "가족 캘린더").getByText("로그인 필요", { exact: true }),
    ).toHaveCount(0);
  });

  await test.step("웹 서비스 목록을 읽지 못했으면 안내만 보이고 더하기를 열지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeBriefing(page, { web: null, logins: [] });

    await page.goto("/settings/briefing");
    await expect(
      page.getByText("웹 서비스 목록을 읽지 못했어요"),
    ).toBeVisible();
    await expect(
      page.getByRole("button", { name: "웹 서비스 더하기" }),
    ).toHaveCount(0);
    await expect(page.getByRole("switch", { name: "메일" })).toBeVisible();
  });
});

test("웹 서비스 줄의 읽을 것과 스위치는 저장한 값대로 남고 늦은 응답과 실패에도 되돌아가지 않는다 @both", async ({
  page,
}) => {
  await test.step("읽을 것을 고쳐 저장하고, 비우면 저장이 막힌다", async () => {
    const requests = await fakeBriefing(page, { web: [CALENDAR], logins: [] });

    await page.goto("/settings/briefing");
    const field = page.getByLabel("가족 캘린더 읽을 것");
    const save = page.getByRole("button", { name: "읽을 것 저장" });
    await expect(field).toHaveValue("오늘과 내일 일정");
    await expect(save).toBeDisabled();
    await field.fill("");
    await expect(save).toBeDisabled();
    await expect(
      webRow(page, "가족 캘린더").getByText(
        "브리핑에서 읽을 것을 적어 주세요.",
      ),
    ).toBeVisible();
    await field.fill("이번 주 일정과 새로 생긴 일정");
    await save.click();

    await expect(page.getByRole("main").getByRole("status")).toHaveText(
      "저장했어요",
    );
    expect(requests).toEqual([
      {
        method: "PATCH",
        path: "w0000000a",
        body: { read: "이번 주 일정과 새로 생긴 일정" },
      },
    ]);
    await page.reload();
    await expect(page.getByLabel("가족 캘린더 읽을 것")).toHaveValue(
      "이번 주 일정과 새로 생긴 일정",
    );
  });

  await test.step("스위치를 끄면 꺼짐으로 저장되고 다시 열어도 줄이 꺼진 채 남는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const requests = await fakeBriefing(page, { web: [CALENDAR], logins: [] });

    await page.goto("/settings/briefing");
    const toggle = page.getByRole("switch", {
      name: "가족 캘린더",
      exact: true,
    });
    await expect(toggle).toBeChecked();
    await toggle.click();
    await expect(toggle).toBeEnabled();
    await expect(toggle).not.toBeChecked();
    expect(requests).toEqual([
      { method: "PATCH", path: "w0000000a", body: { enabled: false } },
    ]);

    await page.reload();
    await expect(
      page.getByRole("switch", { name: "가족 캘린더", exact: true }),
    ).not.toBeChecked();
  });

  await test.step("저장이 실패하면 안내가 보이고 스위치와 쓰던 글이 그대로 남는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeBriefing(page, { web: [CALENDAR], logins: [LOGIN] });
    await page.route("**/api/briefing/web-services/*", (route) =>
      route.fulfill({
        status: 500,
        json: { code: "INTERNAL_ERROR", message: "boom" },
      }),
    );
    await page.route("**/api/briefing/web-services", (route) =>
      route.fulfill({
        status: 409,
        json: { code: "BRIEFING_ITEMS_UNREADABLE", message: "unreadable" },
      }),
    );

    await page.goto("/settings/briefing");
    const toggle = page.getByRole("switch", {
      name: "가족 캘린더",
      exact: true,
    });
    await toggle.click();
    await expect(
      page.getByText(
        "웹 서비스를 저장하지 못했어요. 잠시 뒤 다시 시도해 주세요.",
      ),
    ).toBeVisible();
    await expect(toggle).toBeChecked();

    await page.getByLabel("가족 캘린더 읽을 것").fill("내일 일정만");
    await page.getByRole("button", { name: "읽을 것 저장" }).click();
    await expect(page.getByLabel("가족 캘린더 읽을 것")).toHaveValue(
      "내일 일정만",
    );

    await page.getByRole("button", { name: "웹 서비스 더하기" }).click();
    await page.getByLabel("브리핑에서 읽을 것").fill("이번 달 일정");
    await page.getByRole("button", { name: "더하기", exact: true }).click();
    await expect(
      page.getByText(
        "저장된 웹 서비스를 읽지 못해 저장하지 못했어요. 잠시 뒤 다시 시도해 주세요.",
      ),
    ).toBeVisible();
    await expect(page.getByLabel("브리핑에서 읽을 것")).toHaveValue(
      "이번 달 일정",
    );
  });

  await test.step("스위치 저장이 끝나기 전에 더하기 응답이 와도 바꾼 스위치 값이 그대로다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeBriefing(page, { web: [CALENDAR], logins: [] });
    const toggleCanRespond = Promise.withResolvers<void>();
    await page.route("**/api/briefing/web-services/*", async (route) => {
      await toggleCanRespond.promise;
      await route.fallback();
    });

    await page.goto("/settings/briefing");
    const toggle = page.getByRole("switch", {
      name: "가족 캘린더",
      exact: true,
    });
    await toggle.click();
    await expect(toggle).toBeDisabled();
    await expect(toggle).not.toBeChecked();

    await page.getByRole("button", { name: "웹 서비스 더하기" }).click();
    await page.getByLabel("주소").fill("https://board.example.net/");
    await page.getByLabel("브리핑에서 읽을 것").fill("새 글");
    await page.getByRole("button", { name: "더하기", exact: true }).click();
    await expect(webRow(page, "board.example.net")).toBeVisible();
    await expect(toggle).not.toBeChecked();

    toggleCanRespond.resolve();
    await expect(toggle).toBeEnabled();
    await expect(toggle).not.toBeChecked();
  });

  await test.step("더하기 응답이 스위치 저장보다 늦게 와도 저장을 마친 스위치 값이 되돌아가지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeBriefing(page, { web: [CALENDAR], logins: [] });
    const addCanRespond = Promise.withResolvers<void>();
    await page.route("**/api/briefing/web-services", async (route) => {
      // 응답 본문은 스위치를 끄기 전의 목록(켜짐)으로 지금 만들고, 전달만 스위치 저장 뒤로 미룬다.
      const stale = {
        ...baseSetting([
          CALENDAR,
          {
            id: "w00000009",
            name: "board.example.net",
            url: "https://board.example.net/",
            read: "새 글",
            enabled: true,
            loginRequired: false,
          },
        ]),
      };
      await addCanRespond.promise;
      await route.fulfill({ json: stale });
    });

    await page.goto("/settings/briefing");
    const toggle = page.getByRole("switch", {
      name: "가족 캘린더",
      exact: true,
    });
    await page.getByRole("button", { name: "웹 서비스 더하기" }).click();
    await page.getByLabel("주소").fill("https://board.example.net/");
    await page.getByLabel("브리핑에서 읽을 것").fill("새 글");
    await page.getByRole("button", { name: "더하기", exact: true }).click();
    await expect(page.getByRole("button", { name: "취소" })).toBeDisabled();

    await toggle.click();
    await expect(toggle).toBeEnabled();
    await expect(toggle).not.toBeChecked();
    addCanRespond.resolve();

    await expect(webRow(page, "board.example.net")).toBeVisible();
    await expect(toggle).not.toBeChecked();
  });
});
