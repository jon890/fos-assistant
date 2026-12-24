import type { Page, Route } from "../../node_modules/@playwright/test/index.js";
import { expect, test } from "./fixtures.ts";

// 작업 폴더의 「내 파일로 가져오기」 를 가짜 서버 라우트로 확인한다(스펙 workspace REQ21).
// 가져오기 자체(원본 유지, 같은 바이트, 상한, 형식)는 backend 의 WorkspaceImportTest 가 본다.
// 여기서는 화면이 `importable` 인 줄에만 단추를 그리고, 누른 줄의 경로를 보내고, 답마다 안내를 보이는지 본다.

const MODIFIED_AT = "2026-12-07T03:00:00Z";

function entry(name: string, extra: object = {}) {
  return {
    name,
    kind: "FILE",
    size: 40,
    modifiedAt: MODIFIED_AT,
    readable: true,
    openable: true,
    importable: true,
    ...extra,
  };
}

const ROOT_ENTRIES = [
  entry("reports", { kind: "DIRECTORY", size: null, importable: false }),
  entry("성적.csv"),
  entry("메모.txt"),
  entry("run.sh", { importable: false }),
  entry("비밀.txt", { readable: false, importable: false }),
  entry("바로가기", { kind: "LINK", size: null, importable: false }),
];

/** 가져오기의 답이다. `"abort"` 면 연결을 끊는다. */
type Answer = { status: number; body: unknown } | "abort";

function json(route: Route, body: unknown, status = 200) {
  return route.fulfill({
    status,
    contentType: "application/json",
    body: JSON.stringify(body),
  });
}

/** 화면이 부르는 서버 라우트를 대신 답한다. `answer` 가 가져오기의 답을 정하고, 받은 본문을 `imports` 에 모은다. */
async function fakeRoutes(
  page: Page,
  answer: (path: string) => Answer | Promise<Answer>,
) {
  const imports: unknown[] = [];
  await page.route(
    (url) => url.pathname === "/api/workspace",
    (route) =>
      json(route, {
        available: true,
        deletable: true,
        exists: true,
        runningExecutions: 0,
        agents: [{ code: "writer", name: "글쓰기 도우미", shared: false }],
      }),
  );
  await page.route(
    (url) => url.pathname === "/api/workspace/entries",
    (route) => {
      const path = new URL(route.request().url()).searchParams.get("path");
      return json(route, {
        path: path ?? "",
        entries: path === "reports" ? [entry("1월.csv")] : ROOT_ENTRIES,
        truncated: false,
        nextCursor: null,
      });
    },
  );
  await page.route(
    (url) => url.pathname === "/api/workspace/import",
    async (route) => {
      const body = route.request().postDataJSON() as { path: string };
      imports.push(body);
      const reply = await answer(body.path);
      if (reply === "abort") return route.abort("internetdisconnected");
      return json(route, reply.body, reply.status);
    },
  );
  return imports;
}

function row(page: Page, name: string) {
  return page
    .getByTestId("workspace-entry")
    .filter({ has: page.getByText(name, { exact: true }) });
}

function importButton(page: Page, name: string) {
  return row(page, name).getByRole("button", {
    name: `${name} 내 파일로 가져오기`,
  });
}

function imported(path: string, already = false): Exclude<Answer, "abort"> {
  return {
    status: 200,
    body: {
      id: 41,
      title: path.split("/").at(-1),
      kind: "TABLE",
      byteSize: 40,
      already,
    },
  };
}

const FAILURES: { code: string; status: number; text: string }[] = [
  {
    code: "WORKSPACE_IMPORT_TOO_LARGE",
    status: 413,
    text: "25MB가 넘는 파일은 내 파일로 가져올 수 없어요.",
  },
  {
    code: "ARTIFACT_VAULT_UNSUPPORTED",
    status: 422,
    text: "내 파일로 가져올 수 없는 형식이에요.",
  },
  {
    code: "WORKSPACE_ENTRY_NOT_FOUND",
    status: 404,
    text: "파일을 찾을 수 없어요. 지워졌거나 읽을 수 없는 파일이에요.",
  },
  {
    code: "ARTIFACT_VAULT_FULL",
    status: 409,
    text: "내 파일 용량이 가득 찼어요. 안 쓰는 파일을 지운 뒤 다시 가져와 주세요.",
  },
  {
    code: "ARTIFACT_VAULT_UNAVAILABLE",
    status: 503,
    text: "지금은 가져올 수 없어요. 다른 파일을 가져오는 중이면 끝난 뒤 다시 눌러 주세요.",
  },
];

test("가져오는 동안 다른 줄을 막고 같은 단추를 두 번 눌러도 한 번만 보낸다", async ({
  page,
}) => {
  await test.step("가져오는 동안 다른 줄의 가져오기를 누를 수 없고 끝나면 다시 누를 수 있으며 다른 폴더로 가면 안내가 사라진다", async () => {
    let release: () => void = () => {};
    const held = new Promise<void>((resolve) => {
      release = resolve;
    });
    const imports = await fakeRoutes(page, async (path) => {
      await held;
      return imported(path);
    });
    await page.goto("/files/workspace");

    await importButton(page, "성적.csv").click();
    await expect(importButton(page, "성적.csv")).toHaveText("가져오는 중…");
    await expect(importButton(page, "메모.txt")).toBeDisabled();
    release();
    await expect(page.getByRole("main").getByRole("status")).toContainText(
      "가져왔어요",
    );
    await expect(importButton(page, "메모.txt")).toBeEnabled();
    expect(imports).toHaveLength(1);

    await row(page, "reports").getByRole("link", { name: "reports" }).click();
    await expect(row(page, "1월.csv")).toBeVisible();
    await expect(
      page
        .getByRole("main")
        .getByRole("status")
        .filter({ hasText: "가져왔어요" }),
    ).toHaveCount(0);
  });

  await test.step("같은 단추를 두 번 빠르게 눌러도 가져오기 요청은 한 번만 간다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    let release: () => void = () => {};
    const held = new Promise<void>((resolve) => {
      release = resolve;
    });
    const imports = await fakeRoutes(page, async (path) => {
      await held;
      return imported(path);
    });
    await page.goto("/files/workspace");

    await importButton(page, "성적.csv").dblclick();
    await expect(importButton(page, "성적.csv")).toHaveText("가져오는 중…");
    release();
    await expect(page.getByRole("main").getByRole("status")).toContainText(
      "가져왔어요",
    );
    expect(imports).toHaveLength(1);
  });
});

test("작업 폴더의 파일을 내 파일로 가져오고 거절되거나 끊기면 사용자 말로 안내한다", async ({
  page,
}) => {
  await test.step("가져올 수 있는 줄에만 「내 파일로 가져오기」 가 있고 누르면 그 경로를 보내 가져왔다는 안내와 내 파일 링크가 보인다", async () => {
    const imports = await fakeRoutes(page, (path) => imported(path));
    await page.goto("/files/workspace");

    await expect(importButton(page, "성적.csv")).toBeVisible();
    await expect(importButton(page, "메모.txt")).toBeVisible();
    // 서버가 importable 을 거짓으로 답한 스크립트, 폴더, 읽을 수 없는 파일, 링크에는 단추가 없다.
    for (const name of ["run.sh", "reports", "비밀.txt", "바로가기"])
      await expect(
        row(page, name).getByRole("button", { name: /내 파일로 가져오기/ }),
      ).toHaveCount(0);

    await importButton(page, "성적.csv").click();
    const notice = page
      .getByRole("main")
      .getByRole("status")
      .filter({ hasText: "가져왔어요" });
    await expect(notice).toHaveText(/성적\.csv 파일을 내 파일로 가져왔어요\./);
    await expect(
      notice.getByRole("link", { name: "내 파일에서 보기" }),
    ).toHaveAttribute("href", "/files?item=41");
    expect(imports).toEqual([{ path: "성적.csv" }]);
    // 원본은 작업 폴더에 남으므로 줄도 그대로다.
    await expect(row(page, "성적.csv")).toBeVisible();
  });

  await test.step("하위 폴더의 파일은 폴더 경로를 붙여 보내고 이미 가져온 파일이면 이미 있다는 안내가 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const imports = await fakeRoutes(page, (path) => imported(path, true));
    await page.goto("/files/workspace?path=reports");

    await importButton(page, "1월.csv").click();
    await expect(page.getByRole("main").getByRole("status")).toContainText(
      "1월.csv 파일은 이미 내 파일에 있어요.",
    );
    expect(imports).toEqual([{ path: "reports/1월.csv" }]);
  });

  for (const failure of FAILURES) {
    await test.step(`가져오기가 ${failure.code} 로 거절되면 오류 코드 대신 사용자 말로 안내한다`, async () => {
      await page.unrouteAll({ behavior: "ignoreErrors" });
      await fakeRoutes(page, () => ({
        status: failure.status,
        body: { code: failure.code, message: "서버 원문" },
      }));
      await page.goto("/files/workspace");

      await importButton(page, "성적.csv").click();
      const alert = page.getByRole("main").getByRole("alert");
      await expect(alert).toHaveText(failure.text);
      await expect(alert).not.toContainText(failure.code);
      // 거절된 뒤에도 다시 누를 수 있다.
      await expect(importButton(page, "성적.csv")).toBeEnabled();
    });
  }

  await test.step("연결이 끊기면 가져오지 못했다는 안내가 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeRoutes(page, () => "abort");
    await page.goto("/files/workspace");

    await importButton(page, "성적.csv").click();
    await expect(page.getByRole("main").getByRole("alert")).toHaveText(
      "가져오지 못했어요.",
    );
  });
});
