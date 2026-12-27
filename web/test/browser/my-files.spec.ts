import type {
  Locator,
  Page,
} from "../../node_modules/@playwright/test/index.js";
import { clippedText } from "./clipped-text.ts";
import { expect, test } from "./fixtures.ts";
import { expectJustAboveMenu, fixBrowserTime } from "./helpers.ts";
import { LARGE_TEXT_WAYS } from "./large-text.ts";
import { horizontalOverflow } from "./screens.ts";
import { touchProblems } from "./touch-targets.ts";

// 「내 파일」 화면을 가짜 목록 응답으로 확인한다(스펙 workspace REQ9~REQ18). 목록 API 의 필터링과 쪽 나누기 자체는
// backend 의 ArtifactVaultListTest 가, 줄과 안내가 무엇을 보이는지는 web/test/node/my-files-screen.test.ts 가 본다.
// 여기서는 화면이 인자를 보내고, 눌러서 열고 넘기고 지우는 것과 배치를 본다.

const NOW = new Date("2026-11-20T03:00:00Z");
const GIB = 1024 ** 3;

type Item = {
  id: number;
  path: string;
  byteSize: number;
  fileCount: number;
  vaultedAt: string;
  title: string | null;
  description: string | null;
  kind: "IMAGE" | "DOCUMENT" | "TABLE" | null;
  conversationId: string | null;
  conversationTitle: string | null;
  fromWorkspace?: boolean;
  /** 가짜 목록이 에이전트 조건에 쓰는 값이다. 응답 칸이 아니다 */
  agent?: string;
};

const TRIP = "11111111-1111-4111-8111-111111111111";

function item(id: number, extra: Partial<Item>): Item {
  return {
    id,
    path: `f${id}.txt`,
    byteSize: 1024,
    fileCount: 1,
    vaultedAt: "2026-11-20T02:00:00Z",
    title: null,
    description: null,
    kind: "DOCUMENT",
    conversationId: TRIP,
    conversationTitle: "제주 여행 계획",
    ...extra,
  };
}

/** 사진 한 장이다. 경로가 그림이고 종류가 `IMAGE` 다. */
function photo(id: number, extra: Partial<Item> = {}): Item {
  return item(id, {
    path: `generated/사진${id}.png`,
    kind: "IMAGE",
    title: `사진 ${id}`,
    ...extra,
  });
}

/** 1x1 PNG 다. 사진 칸과 큰 보기가 실제로 그림을 받는다. */
const PNG = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==",
  "base64",
);

const ITEMS: Item[] = [
  item(6, {
    path: "out/가계부.xlsx",
    kind: "TABLE",
    title: "11월 가계부",
    description: "11월 지출을 모은 표",
  }),
  item(5, {
    path: "data.csv",
    kind: "TABLE",
    title: "숙소 목록",
    vaultedAt: "2026-11-17T03:00:00Z",
  }),
  item(4, {
    path: "notes.md",
    title: "회의록",
    vaultedAt: "2026-11-03T03:00:00Z",
    conversationId: null,
    conversationTitle: null,
  }),
  item(3, {
    path: "old.txt",
    title: "지난 메모",
    vaultedAt: "2026-10-10T03:00:00Z",
  }),
];

/** 종류가 없는 옛 보관본이다. 파일 묶음의 「전체」 에만 든다. */
const LEGACY = item(2, {
  path: "옛날/archive.bin",
  kind: null,
  title: "옛 보관본",
  vaultedAt: "2026-10-09T03:00:00Z",
});

/** 서버의 `kind` 조건이다. `FILE` 은 그림이 아닌 모든 보관본이다. */
function kindMatches(kind: string | null, candidate: Item): boolean {
  if (!kind) return true;
  if (kind === "FILE") return candidate.kind !== "IMAGE";
  return candidate.kind === kind;
}

/** 목록 API 의 가짜다. 종류와 낱말, 대화로 필터링하고 `limit` 개씩 나눠 준다. 받은 인자를 모은다. */
async function fakeList(
  page: Page,
  options: {
    items?: Item[];
    limit?: number;
    full?: boolean;
    fail?: () => boolean;
    /** 고를 수 있는 에이전트의 이름이다. 파일이 남은 것만 응답에 든다 */
    agents?: Record<string, string | null>;
    /** 여러 개 지우기에서 지우지 못할 번호다. `"abort"` 면 연결을 끊는다 */
    bulkFail?: number[] | "abort";
  } = {},
) {
  const items = [...(options.items ?? ITEMS)];
  const limit = options.limit ?? 30;
  const requests: URLSearchParams[] = [];
  const deleted: number[] = [];
  await page.route(
    (url) => url.pathname === "/api/artifact-vault",
    async (route) => {
      const params = new URL(route.request().url()).searchParams;
      requests.push(params);
      if (options.fail?.())
        return route.fulfill({
          status: 503,
          json: { code: "ARTIFACT_VAULT_UNAVAILABLE", message: "x" },
        });
      const q = (params.get("q") ?? "").toLowerCase();
      const before = Number(params.get("before") ?? Infinity);
      const matched = items.filter(
        (candidate) =>
          candidate.id < before &&
          kindMatches(params.get("kind"), candidate) &&
          (!params.get("conversation") ||
            candidate.conversationId === params.get("conversation")) &&
          (!params.get("agent") || candidate.agent === params.get("agent")) &&
          (q === "" ||
            [
              candidate.title,
              candidate.description,
              candidate.path,
              candidate.conversationTitle,
            ].some((value) => value?.toLowerCase().includes(q))),
      );
      const page_ = matched.slice(0, limit);
      await route.fulfill({
        status: 200,
        json: {
          items: page_,
          nextCursor: matched.length > page_.length ? page_.at(-1)!.id : null,
          usedBytes: items.reduce(
            (sum, candidate) => sum + candidate.byteSize,
            0,
          ),
          quotaBytes: 5 * GIB,
          full: options.full ?? false,
          agents: Object.entries(options.agents ?? {})
            .filter(([key]) =>
              items.some((candidate) => candidate.agent === key),
            )
            .map(([key, name]) => ({ key, name })),
        },
      });
    },
  );
  await page.route(/\/api\/artifact-vault\/\d+$/, async (route) => {
    const id = Number(
      new URL(route.request().url()).pathname.split("/").at(-1),
    );
    if (route.request().method() === "DELETE") {
      deleted.push(id);
      items.splice(
        items.findIndex((candidate) => candidate.id === id),
        1,
      );
      return route.fulfill({ status: 204 });
    }
    const found = items.find((candidate) => candidate.id === id);
    return found
      ? route.fulfill({ status: 200, json: found })
      : route.fulfill({
          status: 404,
          json: { code: "ARTIFACT_NOT_FOUND", message: "x" },
        });
  });
  const bulk: number[][] = [];
  await page.route(
    (url) => url.pathname === "/api/artifact-vault/bulk-delete",
    async (route) => {
      const ids = (route.request().postDataJSON() as { ids: number[] }).ids;
      bulk.push(ids);
      if (options.bulkFail === "abort")
        return route.abort("internetdisconnected");
      const failed = ids.filter((id) => (options.bulkFail ?? []).includes(id));
      const removed = ids.filter((id) => !failed.includes(id));
      for (const id of removed) {
        const at = items.findIndex((candidate) => candidate.id === id);
        if (at >= 0) items.splice(at, 1);
      }
      return route.fulfill({
        status: 200,
        json: {
          deleted: removed,
          failed,
          usedBytes: items.reduce(
            (sum, candidate) => sum + candidate.byteSize,
            0,
          ),
          quotaBytes: 5 * GIB,
          full: false,
        },
      });
    },
  );
  await page.route(/\/api\/artifact-vault\/\d+\/content/, (route) => {
    const id = Number(
      new URL(route.request().url()).pathname.split("/").at(-2),
    );
    if (items.find((candidate) => candidate.id === id)?.kind === "IMAGE")
      return route.fulfill({
        status: 200,
        contentType: "image/png",
        body: PNG,
      });
    const body = id === 5 ? "이름,값\n쌀,1\n" : "# 회의록\n- 안건";
    return route.fulfill({
      status: 200,
      contentType: "text/plain; charset=UTF-8",
      body,
    });
  });
  return { requests, deleted, bulk };
}

function rows(page: Page) {
  return page.getByTestId("my-file");
}

// ── 사진 앨범과 골라 지우기(스펙 workspace REQ22~REQ26) ──

const MIXED: Item[] = [
  photo(30, { title: "바다" }),
  item(29, { path: "보고서.pdf", title: "여행 보고서" }),
  photo(28, { title: "노을" }),
  photo(27, { title: "숲", conversationId: null, conversationTitle: null }),
  LEGACY,
];

function photos(page: Page) {
  return page.getByTestId("my-files-photo");
}

function viewer(page: Page) {
  return page.getByTestId("photo-viewer");
}

/** 지울지 묻는 창에서 지우고 창이 닫히기를 기다린다. */
async function confirmRemove(page: Page) {
  const dialog = page.getByRole("alertdialog");
  await dialog.getByRole("button", { name: "지우기" }).click();
  await expect(dialog).toHaveCount(0);
}

test("파일의 목록, 필터링, 미리보기와 한 개 또는 여러 개 지우기가 화면과 용량에 반영된다", async ({
  page,
}) => {
  await fixBrowserTime(page, NOW);
  const { requests, deleted, bulk } = await fakeList(page, {
    items: [
      ...[40, 39, 38, 37].map((id) =>
        photo(id, { conversationId: null, conversationTitle: null }),
      ),
      ...ITEMS,
    ],
  });
  await page.goto("/files");
  const search = page.getByRole("searchbox", { name: "내 파일 찾기" });
  const usage = page.getByTestId("my-files-usage");
  const dialog = page.getByRole("alertdialog");

  await test.step("파일은 최근 사진 아래에 날짜 구분 으로 묶여 최신순으로 보인다", async () => {
    await expect(
      page.getByRole("heading", { name: "파일 공간", level: 1 }),
    ).toBeVisible();
    await expect(
      page.getByRole("link", { name: "에이전트 작업 폴더" }),
    ).toHaveAttribute("href", "/files/workspace");
    await expect(
      page.getByTestId("my-files-group").getByRole("heading"),
    ).toHaveText(["오늘", "이번 주", "이번 달", "2026년 10월"]);
    await expect(rows(page)).toHaveCount(4);
    await expect(rows(page).first()).toContainText("11월 가계부");
    await expect(usage).toHaveText("8.0 KB / 5 GB 사용");
  });

  await test.step("대화 이름을 누르면 사진도 파일도 그 대화의 것만 남는다", async () => {
    await rows(page)
      .first()
      .getByRole("button", { name: "제주 여행 계획" })
      .click();
    const filter = page.getByTestId("my-files-conversation-filter");
    await expect(filter).toContainText("「제주 여행 계획」 에서 나온 파일");
    await expect(rows(page)).toHaveCount(3);
    await expect(photos(page)).toHaveCount(0);
    await expect(page.getByText("찾은 사진이 없어요")).toBeVisible();
    expect(requests.at(-1)?.get("conversation")).toBe(TRIP);
    await filter.getByRole("button", { name: "모든 대화의 파일 보기" }).click();
    await expect(rows(page)).toHaveCount(4);
  });

  await test.step("종류와 검색을 함께 고르면 그 조건으로 다시 읽고 전체로 돌아가면 FILE 로 모두 보인다", async () => {
    const kinds = page.getByRole("group", { name: "종류" });
    await kinds.getByRole("button", { name: "표" }).click();
    await expect(rows(page)).toHaveCount(2);
    // 종류는 사진에 적용하지 않는다. 사진 목록을 다시 읽지도 않는다.
    await expect(photos(page)).toHaveCount(4);
    expect(requests.at(-1)?.get("kind")).toBe("TABLE");
    await search.fill("숙소");
    await expect(rows(page)).toHaveCount(1);
    await expect(rows(page)).toContainText("숙소 목록");
    expect(
      requests.slice(-2).map((params) => [params.get("kind"), params.get("q")]),
    ).toEqual([
      ["IMAGE", "숙소"],
      ["TABLE", "숙소"],
    ]);

    await search.fill("없는 낱말");
    await expect(page.getByText("찾은 파일이 없어요")).toBeVisible();
    await search.fill("");
    await kinds.getByRole("button", { name: "전체" }).click();
    await expect(rows(page)).toHaveCount(4);
    expect(requests.some((params) => params.get("kind") === "FILE")).toBe(true);
  });

  await test.step("CSV 줄을 누르면 표로 미리 보인다", async () => {
    await page.getByRole("button", { name: "숙소 목록 미리보기" }).click();
    const preview = page.getByTestId("my-file-preview");
    await expect(preview.getByRole("table")).toContainText("쌀");
    await preview.getByRole("button", { name: "닫기" }).click();
  });

  await test.step("지우기는 확인을 한 번 거치고 줄과 용량을 바꾼다", async () => {
    const remove = page.getByRole("button", { name: "11월 가계부 지우기" });
    await remove.click();
    await expect(dialog).toContainText("11월 가계부를 지울까요?");
    await dialog.getByRole("button", { name: "취소" }).click();
    await expect(rows(page)).toHaveCount(4);
    expect(deleted).toEqual([]);

    await remove.click();
    await confirmRemove(page);
    await expect(rows(page)).toHaveCount(3);
    expect(deleted).toEqual([6]);
    await expect(usage).toHaveText("7.0 KB / 5 GB 사용");
  });

  await test.step("선택으로 사진과 파일을 함께 고르면 열지 않고 체크되며 N개 지우기로 한꺼번에 지우고 모두 지우면 고르기가 끝난다", async () => {
    await page.getByRole("button", { name: "선택" }).click();
    for (const name of ["사진 40", "사진 39", "회의록"])
      await page.getByRole("button", { name: `${name} 고르기` }).click();
    await expect(viewer(page)).toHaveCount(0);
    await expect(page.getByTestId("my-files-check")).toHaveCount(7);
    const bar = page.getByTestId("my-files-selection-bar");
    await bar.getByRole("button", { name: "3개 지우기" }).click();
    await expect(dialog).toContainText("3개를 지울까요?");
    await dialog.getByRole("button", { name: "지우기" }).click();

    await expect(photos(page)).toHaveCount(2);
    await expect(rows(page)).toHaveCount(2);
    expect(bulk).toEqual([[40, 39, 4]]);
    await expect(usage).toHaveText("4.0 KB / 5 GB 사용");
    await expect(bar).toHaveCount(0);
    await expect(page.getByTestId("my-files-check")).toHaveCount(0);
  });
});

test("에이전트를 고르면 사진과 파일이 함께 좁혀지고 검색, 종류와 같이 쓰며 하나뿐이면 보이지 않는다 @both", async ({
  page,
}) => {
  await fixBrowserTime(page, NOW);
  const { requests } = await fakeList(page, {
    agents: { career: "커리어 도우미", ledger: "가계부", "~deleted": null },
    items: [
      photo(20, { title: "증명 사진", agent: "career" }),
      photo(19, { title: "영수증", agent: "ledger" }),
      item(9, { path: "resume.md", title: "이력서", agent: "career" }),
      item(8, {
        path: "apply.csv",
        kind: "TABLE",
        title: "지원 현황",
        agent: "career",
      }),
      item(7, {
        path: "ledger.csv",
        kind: "TABLE",
        title: "11월 지출",
        agent: "ledger",
      }),
      item(6, { title: "예전 비서의 메모", agent: "~deleted" }),
      item(5, { title: "만든 이를 모르는 파일" }),
    ],
  });
  await page.goto("/files");
  const choice = page.getByRole("combobox", { name: "만든 에이전트" });

  await test.step("파일이 있는 에이전트만 고를 수 있고 지운 에이전트는 이름 대신 지운 에이전트로 보인다", async () => {
    await expect(choice.getByRole("option")).toHaveText([
      "모든 에이전트",
      "커리어 도우미",
      "가계부",
      "지운 에이전트",
    ]);
    await expect(rows(page)).toHaveCount(5);
    expect(await horizontalOverflow(page)).toBe(0);
  });

  await test.step("고르면 사진과 파일이 함께 좁혀지고 종류와 낱말을 더 고를 수 있다", async () => {
    await choice.selectOption({ label: "커리어 도우미" });
    await expect(rows(page)).toHaveCount(2);
    await expect(photos(page)).toHaveCount(1);
    expect(requests.at(-1)?.get("agent")).toBe("career");
    await page
      .getByRole("group", { name: "종류" })
      .getByRole("button", { name: "표" })
      .click();
    await expect(rows(page)).toHaveCount(1);
    await expect(rows(page)).toContainText("지원 현황");
    await page.getByRole("searchbox", { name: "내 파일 찾기" }).fill("없음");
    await expect(page.getByText("찾은 파일이 없어요")).toBeVisible();
    await page.getByRole("searchbox", { name: "내 파일 찾기" }).fill("");
    await page
      .getByRole("group", { name: "종류" })
      .getByRole("button", { name: "전체" })
      .click();
  });

  await test.step("고른 에이전트의 마지막 파일을 지우면 전체로 돌아가고 고를 것에서 빠진다", async () => {
    await choice.selectOption({ label: "지운 에이전트" });
    await expect(rows(page)).toHaveCount(1);
    await page.getByRole("button", { name: "예전 비서의 메모 지우기" }).click();
    await confirmRemove(page);
    await expect(rows(page)).toHaveCount(4);
    await expect(choice).toHaveValue("");
    await expect(choice.getByRole("option")).toHaveCount(3);
  });

  await test.step("여러 개를 지워 에이전트가 하나만 남으면 고르기가 사라진다", async () => {
    await page.getByRole("button", { name: "선택", exact: true }).click();
    for (const name of ["영수증", "11월 지출"])
      await page.getByRole("button", { name: `${name} 고르기` }).click();
    await page.getByRole("button", { name: "2개 지우기" }).click();
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "지우기" })
      .click();
    await expect(rows(page)).toHaveCount(3);
    await expect(choice).toHaveCount(0);
  });
});

test("사진 전체와 큰 보기는 좁은 화면과 넓은 화면에 맞게 열리고 닫힌다", async ({
  page,
}) => {
  await page.setViewportSize({ width: 360, height: 760 });
  await fixBrowserTime(page, NOW);
  const { requests } = await fakeList(page, {
    items: [
      photo(40, { title: "첫째" }),
      photo(39, { title: "둘째" }),
      photo(38, { title: "셋째" }),
      photo(37, { title: "넷째" }),
      photo(36, { title: "다섯째", conversationId: null }),
    ],
    limit: 2,
  });
  await page.goto("/files?view=photos");
  // 끝 감지가 다음 쪽을 읽기 전에 사진을 연다. 이어 읽기가 끝나도 같은 차례다.
  await photos(page).first().getByRole("button").click();
  const heading = (name: string) =>
    viewer(page).getByRole("heading", { name, exact: true });

  await test.step("큰 보기는 화면을 채우고 화살표, 앞뒤 단추, 밀기로 넘기며 끝에서 다음 쪽을 읽는다", async () => {
    await expect(heading("첫째")).toBeVisible();
    await expect(viewer(page)).toContainText("제주 여행 계획");
    const image = viewer(page).getByTestId("photo-viewer-image");
    await expect(image).toBeVisible();
    expect((await image.boundingBox())!.width).toBeGreaterThanOrEqual(359);
    await expect(
      viewer(page).getByRole("button", { name: "앞 사진" }),
    ).toHaveCount(0);

    await page.keyboard.press("ArrowRight");
    await expect(heading("둘째")).toBeVisible();
    await viewer(page).getByRole("button", { name: "앞 사진" }).click();
    await expect(heading("첫째")).toBeVisible();

    // 왼쪽으로 밀면 다음 사진이다.
    const stage = (await viewer(page)
      .getByTestId("photo-viewer-stage")
      .boundingBox())!;
    const y = stage.y + stage.height / 2;
    await page.mouse.move(stage.x + 300, y);
    await page.mouse.down();
    await page.mouse.move(stage.x + 120, y, { steps: 4 });
    await page.mouse.up();
    await expect(heading("둘째")).toBeVisible();

    for (const name of ["셋째", "넷째", "다섯째"]) {
      await page.keyboard.press("ArrowRight");
      await expect(heading(name)).toBeVisible();
    }
    expect(requests.some((params) => params.get("before") === "39")).toBe(true);
    await expect(
      viewer(page).getByRole("button", { name: "다음 사진" }),
    ).toHaveCount(0);
    await page.keyboard.press("ArrowRight");
    await expect(heading("다섯째")).toBeVisible();
  });

  await test.step("큰 보기는 Escape, 닫기 단추, 뒤로 가기로 닫히고 사진 전체에 남는다", async () => {
    await page.keyboard.press("Escape");
    await expect(viewer(page)).toHaveCount(0);
    await expect(page).toHaveURL(/\/files\?view=photos$/);

    await photos(page).last().getByRole("button").click();
    await viewer(page).getByRole("button", { name: "닫기" }).click();
    await expect(viewer(page)).toHaveCount(0);

    await photos(page).first().getByRole("button").click();
    await expect(viewer(page)).toBeVisible();
    await page.goBack();
    await expect(viewer(page)).toHaveCount(0);
    await expect(page).toHaveURL(/\/files\?view=photos$/);
    await expect(photos(page)).toHaveCount(5);
  });

  await test.step("사진 전체는 정사각 격자이고, 휴대폰 폭은 한 줄에 세 장, 넓은 화면은 더 많이 놓는다", async () => {
    const boxes = await Promise.all(
      (await photos(page).all()).slice(0, 4).map((cell) => cell.boundingBox()),
    );
    expect(boxes[0]!.y).toBe(boxes[2]!.y);
    expect(boxes[3]!.y).toBeGreaterThan(boxes[0]!.y);
    expect(Math.abs(boxes[0]!.width - boxes[0]!.height)).toBeLessThanOrEqual(1);
    const grid = page.getByTestId("my-files-photo-grid").first();
    await expect(grid).not.toContainText("첫째");
    await expect(grid).not.toContainText("KB");
    expect(
      await page.evaluate(() => document.documentElement.scrollWidth),
    ).toBeLessThanOrEqual(360);

    // 넓은 화면은 한 줄에 세 장보다 많이 놓는다.
    await page.setViewportSize({ width: 1440, height: 900 });
    await expect
      .poll(async () => {
        const first = (await photos(page).first().boundingBox())!;
        const fourth = (await photos(page).nth(3).boundingBox())!;
        return fourth.y - first.y;
      })
      .toBe(0);
  });

  await test.step("나온 대화를 연 뒤 뒤로 가기 한 번이면 사진 전체로 돌아온다", async () => {
    await photos(page).first().getByRole("button").click();
    await viewer(page).getByRole("button", { name: "제주 여행 계획" }).click();
    await expect(page).toHaveURL(new RegExp(`/chat/${TRIP}$`));
    await page.goBack();
    await expect(page).toHaveURL(/\/files\?view=photos$/);
    await expect(viewer(page)).toHaveCount(0);
  });
});

test("파일은 이어 읽은 줄이 겹치지 않고, 단추와 미리보기는 좁은 화면과 넓은 화면에 맞게 열리고 닫힌다", async ({
  page,
}) => {
  await page.setViewportSize({ width: 360, height: 760 });
  await fixBrowserTime(page, NOW);
  const { requests } = await fakeList(page, { limit: 2 });
  await page.goto("/files?view=files");
  const open = page.getByRole("button", { name: "회의록 미리보기" });
  const preview = page.getByTestId("my-file-preview");
  const sheet = page
    .getByRole("dialog")
    .filter({ has: page.getByTestId("my-file-text") });
  const expectWithin = async (width: number) =>
    expect(
      await page.evaluate(() => document.documentElement.scrollWidth),
    ).toBeLessThanOrEqual(width);

  await test.step("목록 끝이 화면 안에 있으면 빠지거나 겹치는 줄 없이 끝까지 이어 읽는다", async () => {
    await expect(rows(page)).toHaveCount(4);
    await expect(page.getByRole("button", { name: "더 보기" })).toHaveCount(0);
    expect(
      await rows(page).locator("span.font-medium").allTextContents(),
    ).toEqual(ITEMS.map((candidate) => candidate.title));
    expect(
      requests
        .filter((params) => params.get("kind") === "FILE")
        .map((params) => params.get("before")),
    ).toEqual([null, "5"]);
  });

  await test.step("휴대폰 폭에서도 찾기와 단추, 미리보기가 화면 안에 있다", async () => {
    const listTop = (await rows(page).first().boundingBox())!.y;
    for (const control of [
      page.getByRole("searchbox", { name: "내 파일 찾기" }),
      page.getByRole("group", { name: "종류" }),
    ]) {
      await expect(control).toBeVisible();
      expect((await control.boundingBox())!.y).toBeLessThan(listTop);
    }
    for (const name of ["11월 가계부 내려받기", "11월 가계부 지우기"]) {
      const box = (await rows(page)
        .first()
        .getByRole(name.endsWith("내려받기") ? "link" : "button", { name })
        .boundingBox())!;
      expect(box.x).toBeGreaterThanOrEqual(0);
      expect(box.x + box.width).toBeLessThanOrEqual(360);
    }
    await expectWithin(360);

    await open.click();
    await expect(sheet.getByTestId("my-file-text")).toHaveText(
      "# 회의록\n- 안건",
    );
    expect((await preview.boundingBox())!.width).toBeGreaterThanOrEqual(359);
    await page.keyboard.press("Escape");
    await expect(sheet).toHaveCount(0);
  });

  await test.step("넓은 화면에서도 미리보기는 목록을 덮는 창이고 Esc 와 바깥 누르기로 닫힌다", async () => {
    await page.setViewportSize({ width: 1440, height: 900 });
    // 내려받기와 지우기가 붙어 있어도 서로의 자리를 받지 않는다.
    expect(await touchProblems(page, '[data-testid="my-file"]')).toEqual([]);

    await open.click();
    await expect(sheet.getByTestId("my-file-text")).toBeVisible();
    const box = (await preview.boundingBox())!;
    // 목록 칸이 좁아지지 않고, 창은 본문 폭보다 넓게 화면을 덮는다.
    expect(box.width).toBeGreaterThan(1000);
    expect(box.x + box.width).toBeLessThanOrEqual(1440);
    await expectWithin(1440);

    await page.keyboard.press("Escape");
    await expect(sheet).toHaveCount(0);
    await expect(open).toBeFocused();

    await open.click();
    await expect(sheet).toBeVisible();
    await page.mouse.click(8, 450);
    await expect(sheet).toHaveCount(0);

    // Safari 는 눌러도 단추에 포커스를 주지 않는다. 포커스를 옮기지 않는 click 으로 열어도 닫은 뒤 그 단추로 돌아온다.
    await page.locator("body").focus();
    await open.dispatchEvent("click");
    await expect(sheet).toBeVisible();
    await sheet.getByRole("button", { name: "닫기" }).click();
    await expect(sheet).toHaveCount(0);
    await expect(open).toBeFocused();
  });
});

test("내 파일은 전에 저장한 주소와 링크가 가리키는 자리를 지키고 빈 목록과 실패를 알린다", async ({
  page,
}) => {
  await fixBrowserTime(page, NOW);
  await test.step("한 화면에 사진과 옛 보관본까지의 파일이 함께 보이고 둘 다 있는 말로 찾으면 묶음마다 결과가 보인다", async () => {
    await fakeList(page, {
      items: [...MIXED, photo(26, { title: "여행 사진" })],
    });
    await page.goto("/files");
    await expect(photos(page)).toHaveCount(4);
    await expect(rows(page)).toHaveCount(2);
    await expect(rows(page).filter({ hasText: "옛 보관본" })).toHaveCount(1);
    await expect(page).toHaveURL(/\/files$/);
    await expect(page.getByRole("tab")).toHaveCount(0);

    const search = page.getByRole("searchbox", { name: "내 파일 찾기" });
    await search.fill("여행 사진");
    await expect(photos(page)).toHaveCount(1);
    await expect(rows(page)).toHaveCount(0);
    await search.fill("여행 보고서");
    await expect(rows(page)).toHaveCount(1);
    await expect(photos(page)).toHaveCount(0);
    await search.fill("여행");
    await expect(photos(page).getByRole("img").last()).toHaveAttribute(
      "alt",
      "여행 사진",
    );
    await expect(rows(page).first()).toContainText("여행 보고서");

    // 「모두 보기」 로 옮겨도 검색어가 남고, 돌아오는 단추와 뒤로 가기가 한 화면을 연다.
    await page.getByRole("button", { name: "모두 보기" }).click();
    await expect(page).toHaveURL(/\/files\?view=photos$/);
    await expect(search).toHaveValue("여행");
    await expect(rows(page)).toHaveCount(0);
    await expect(page.getByRole("group", { name: "종류" })).toHaveCount(0);
    await page.goBack();
    await expect(page).toHaveURL(/\/files$/);
    await expect(rows(page).first()).toContainText("여행 보고서");
  });

  await test.step("링크의 PDF 는 한 화면의 미리보기로 열리고 닫은 뒤 새로 고쳐도 다시 열리지 않는다", async () => {
    await page.goto("/files?item=29");
    const preview = page.getByTestId("my-file-preview");
    await expect(preview).toBeVisible();
    await expect(page).toHaveURL(/\/files$/);
    await preview.getByRole("button", { name: "닫기" }).click();
    await expect(preview).toHaveCount(0);
    await expect(rows(page)).toHaveCount(2);
  });

  await test.step("첫 쪽 밖 사진의 링크는 그 한 장만 앞뒤 없이 크게 보이고 닫으면 최신 사진부터 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    // 한 화면은 두 줄(12장)을 채우면 다음 쪽을 읽지 않는다.
    const many = Array.from({ length: 20 }, (_, index) => photo(100 - index));
    await fakeList(page, { items: many, limit: 12 });
    await page.goto("/files?item=85");

    const linked = viewer(page).getByRole("heading", { name: "사진 85" });
    await expect(linked).toBeVisible();
    await expect(page).toHaveURL(/\/files$/);
    for (const name of ["앞 사진", "다음 사진"])
      await expect(viewer(page).getByRole("button", { name })).toHaveCount(0);
    await page.keyboard.press("ArrowLeft");
    await expect(linked).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(viewer(page)).toHaveCount(0);
    await expect(page).toHaveURL(/\/files$/);
    await expect(photos(page).first().getByRole("img")).toHaveAttribute(
      "alt",
      "사진 100",
    );
  });

  await test.step("빈 목록, 가득 찬 용량, 불러오기 실패가 각각 다른 안내를 보이고 다시 읽기로 읽는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    let failing = true;
    await fakeList(page, { items: [], full: true, fail: () => failing });
    await page.goto("/files?view=files");

    await expect(page.getByTestId("my-files-failure")).toContainText(
      "지금은 보관하거나 열 수 없어요",
    );
    failing = false;
    await page.getByRole("button", { name: "다시 읽기" }).click();
    await expect(page.getByText("아직 내 파일이 없어요")).toBeVisible();
    await expect(page.getByTestId("my-files-full")).toContainText(
      "새 파일이 들어오지 않으니",
    );
    await expect(page.getByText("아직 사진이 없어요")).toBeVisible();
  });
});

test("사진이 많아도 최근 두 줄 아래에 파일이 보이고 큰 보기는 안 보이는 사진까지 넘기며 모두 보기는 날짜별 격자를 연다 @both", async ({
  page,
}) => {
  await fixBrowserTime(page, NOW);
  const old = { vaultedAt: "2026-10-01T03:00:00Z" };
  const { requests } = await fakeList(page, {
    items: [
      ...Array.from({ length: 40 }, (_, index) =>
        photo(100 - index, index < 20 ? {} : old),
      ),
      ...Array.from({ length: 20 }, (_, index) =>
        item(50 - index, { title: `메모 ${50 - index}` }),
      ),
    ],
  });
  const phone = page.viewportSize()!.width < 640;
  if (phone) await page.setViewportSize({ width: 360, height: 780 });
  const shown = photos(page).filter({ visible: true });
  const heading = (name: string) =>
    viewer(page).getByRole("heading", { name, exact: true });

  await test.step("사진은 두 줄만 보이고 이어 읽지 않으며 파일은 그 아래에 있다", async () => {
    await page.goto("/files");
    await expect(shown).toHaveCount(phone ? 6 : 12);
    const tops = new Set(
      await shown.evaluateAll((cells) =>
        cells.map((cell) => Math.round(cell.getBoundingClientRect().top)),
      ),
    );
    expect(tops.size).toBe(2);
    const last = (await shown.last().boundingBox())!;
    const first = (await rows(page).first().boundingBox())!;
    expect(first.y).toBeGreaterThan(last.y + last.height);
    // 모두 보기를 누르지 않고 파일 끝까지 내려간다.
    await rows(page).last().scrollIntoViewIfNeeded();
    await expect(rows(page).last()).toContainText("메모 31");
    expect(await horizontalOverflow(page)).toBe(0);
    expect(requests.map((params) => params.get("before"))).toEqual([
      null,
      null,
    ]);
  });

  await test.step("보이는 마지막 사진에서 넘기면 화면에 없던 다음 사진이 보인다", async () => {
    const name = phone ? "사진 95" : "사진 89";
    await page.getByRole("button", { name: `${name} 크게 보기` }).click();
    await expect(heading(name)).toBeVisible();
    await page.keyboard.press("ArrowRight");
    await expect(heading(phone ? "사진 94" : "사진 88")).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(viewer(page)).toHaveCount(0);
    await expect(page).toHaveURL(/\/files$/);
  });

  await test.step("모두 보기는 날짜별 격자를 끝까지 이어 읽고, 돌아오면 머리가 보인다", async () => {
    await page.getByRole("button", { name: "모두 보기" }).click();
    await expect(
      page.getByTestId("my-files-group").getByRole("heading"),
    ).toHaveText(["오늘", "2026년 10월"]);
    await expect(rows(page)).toHaveCount(0);
    await photos(page).last().scrollIntoViewIfNeeded();
    await expect(photos(page)).toHaveCount(40);
    await photos(page).last().scrollIntoViewIfNeeded();
    await page.goBack();
    await expect(shown).toHaveCount(phone ? 6 : 12);
    await expect(page.getByTestId("my-files-usage")).toBeInViewport();
  });

  await test.step("전에 저장한 사진 주소는 날짜별 격자를, 파일 주소는 파일 묶음을 바로 보인다", async () => {
    await page.goto("/files?view=photos");
    await expect(page.getByTestId("my-files-group").first()).toBeVisible();
    await page.getByRole("button", { name: "사진과 파일" }).click();
    await expect(page).toHaveURL(/\/files$/);
    await expect(rows(page).first()).toBeVisible();

    await page.goto("/files?view=files");
    await expect(rows(page).first()).toBeInViewport();
    await expect(
      page.getByRole("heading", { name: "파일", exact: true, level: 2 }),
    ).toBeInViewport();
  });
});

test("큰 보기에서 지우지 못한 까닭은 확인 창에 보이고, 지우면 다음 사진이나 앞 사진으로 넘어가며 다 지우면 닫힌다", async ({
  page,
}) => {
  await fixBrowserTime(page, NOW);
  const { deleted } = await fakeList(page, {
    items: [
      photo(40, { title: "첫째" }),
      photo(39, { title: "둘째" }),
      photo(38, { title: "셋째" }),
    ],
  });
  let failure: "server" | "network" | null = "server";
  let hold: Promise<void> | null = null;
  await page.route(/\/api\/artifact-vault\/\d+$/, async (route) => {
    if (route.request().method() !== "DELETE") return route.fallback();
    await hold;
    if (failure === "network") return route.abort("internetdisconnected");
    if (failure === "server")
      return route.fulfill({
        status: 503,
        json: { code: "ARTIFACT_VAULT_UNAVAILABLE", message: "x" },
      });
    return route.fallback();
  });
  await page.goto("/files?view=photos");
  await photos(page).first().getByRole("button").click();
  const remove = viewer(page).getByRole("button", { name: "지우기" });
  const heading = (name: string) => viewer(page).getByRole("heading", { name });
  const dialog = page.getByRole("alertdialog");
  const confirm = dialog.getByRole("button", { name: "지우기" });
  // 창 뒤의 화면은 aria-hidden 이라 역할로 찾히지 않는다. 숨은 것까지 세어 옛 안내가 남지 않았는지 본다.
  const behind = page
    .getByTestId("my-files")
    .getByRole("alert", { includeHidden: true });

  await test.step("서버 오류", async () => {
    await remove.click();
    await confirm.click();
    await expect(dialog.getByRole("alert")).toBeVisible();
    await expect(behind).toHaveCount(0);
  });

  await test.step("다시 누르면 앞 안내를 비우고, 연결 실패도 창 안에 보인다", async () => {
    failure = "network";
    const canRespond = Promise.withResolvers<void>();
    hold = canRespond.promise;
    await confirm.click();
    await expect(dialog.getByRole("alert")).toHaveCount(0);
    canRespond.resolve();
    await expect(dialog.getByRole("alert")).toHaveText(
      "지우지 못했어요. 다시 시도해 주세요.",
    );
  });

  await test.step("취소하고 다시 열면 앞 안내가 없다", async () => {
    await dialog.getByRole("button", { name: "취소" }).click();
    await expect(dialog).toHaveCount(0);
    await remove.click();
    await expect(dialog).toBeVisible();
    await expect(dialog.getByRole("alert")).toHaveCount(0);
  });

  await test.step("성공하면 창이 닫히고 옛 안내 없이 다음 사진으로 넘어간다", async () => {
    failure = null;
    await confirmRemove(page);
    await expect(heading("둘째")).toBeVisible();
    await expect(photos(page)).toHaveCount(2);
    await expect(behind).toHaveCount(0);
    expect(deleted).toEqual([40]);
  });

  await test.step("마지막 사진을 지우면 앞 사진으로 넘어가고 남은 사진이 없으면 닫힌다", async () => {
    await page.keyboard.press("ArrowRight");
    await expect(heading("셋째")).toBeVisible();
    await remove.click();
    await confirmRemove(page);
    await expect(heading("둘째")).toBeVisible();
    await remove.click();
    await confirmRemove(page);
    await expect(viewer(page)).toHaveCount(0);
    expect(deleted).toEqual([40, 38, 39]);
    await expect(page.getByText("아직 사진이 없어요")).toBeVisible();
  });
});

test("한꺼번에 지우기는 상한과 못 지운 것을 알리고, 보는 조건을 바꾸면 고른 것이 빈다", async ({
  page,
}) => {
  await fixBrowserTime(page, NOW);
  const bar = page.getByTestId("my-files-selection-bar");
  const notice = page.getByTestId("my-files-selection-notice");
  const pick = (name: string) =>
    page.getByRole("button", { name: `${name} 고르기`, exact: true });

  await test.step("120장이 든 날짜 구분의 모두 고르기는 100장만 고르고 다 고른 구분은 모두 풀기가 된다", async () => {
    const october = { vaultedAt: "2026-10-01T03:00:00Z" };
    const options: Parameters<typeof fakeList>[1] = {
      items: [
        ...Array.from({ length: 120 }, (_, index) => photo(1000 - index)),
        photo(10, october),
        photo(9, october),
      ],
      limit: 200,
      bulkFail: [996, 995],
    };
    await fakeList(page, options);
    await page.goto("/files?view=photos");
    await expect(photos(page)).toHaveCount(122);

    await page.getByRole("button", { name: "선택" }).click();
    const today = page.getByRole("region", { name: "오늘" });
    await today.getByRole("button", { name: "모두 고르기" }).click();
    await expect(
      page.getByRole("button", { name: "100개 지우기" }),
    ).toBeVisible();
    await expect(notice).toHaveText("한 번에 100개까지 지울 수 있어요");
    await pick("사진 10").click();
    await expect(pick("사진 10")).toHaveAttribute("aria-pressed", "false");
    await expect(
      today.getByRole("button", { name: "모두 고르기" }),
    ).toBeVisible();

    // 자리를 비운 뒤 다른 구분을 모두 고르면 그 구분은 모두 풀기가 된다.
    for (const id of [1000, 999, 998]) await pick(`사진 ${id}`).click();
    const old = page.getByRole("region", { name: "2026년 10월" });
    await old.getByRole("button", { name: "모두 고르기" }).click();
    await old.getByRole("button", { name: "모두 풀기" }).click();
    const removeMany = page.getByRole("button", { name: "97개 지우기" });
    await expect(removeMany).toBeVisible();

    // 휴대폰에서 목록이 화면보다 길면 고르기 줄은 떠 있는 메뉴 바로 위에 붙는다.
    await page.setViewportSize({ width: 360, height: 780 });
    await expectJustAboveMenu(page, bar);
    await page.setViewportSize({ width: 1280, height: 900 });

    await test.step("일부만 지워지면 못 지운 것이 체크된 채 남는다", async () => {
      await removeMany.click();
      await confirmRemove(page);
      await expect(photos(page)).toHaveCount(27);
      await expect(notice).toHaveText(
        "2개는 지우지 못했어요. 다시 지워 주세요",
      );
      await expect(pick("사진 996")).toHaveAttribute("aria-pressed", "true");
    });

    await test.step("연결이 끊겨 결과를 받지 못하면 고른 것이 모두 남아 다시 지우라고 안내한다", async () => {
      options.bulkFail = "abort";
      const again = page.getByRole("button", { name: "2개 지우기" });
      await again.click();
      await page
        .getByRole("alertdialog")
        .getByRole("button", { name: "지우기" })
        .click();
      await expect(notice).toHaveText("지우지 못했어요. 다시 지워 주세요");
      await expect(photos(page)).toHaveCount(27);
      await expect(again).toBeVisible();
    });
  });

  await test.step("고르는 중에 검색, 대화 필터, 종류, 사진 전체로 바꾸면 고른 것이 비고 뒤로 가기는 고르기만 끝낸다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeList(page, { items: [...MIXED, ...ITEMS] });
    await page.goto("/files?view=files");
    const search = page.getByRole("searchbox", { name: "내 파일 찾기" });
    const kinds = page.getByRole("group", { name: "종류" });
    const pickFirst = async () => {
      await rows(page)
        .first()
        .getByRole("button", { name: /고르기$/ })
        .click();
      await expect(bar).toContainText("1개 골랐어요");
    };
    await page.getByRole("button", { name: "선택" }).click();

    await pickFirst();
    await kinds.getByRole("button", { name: "표" }).click();
    await expect(bar).toContainText("0개 골랐어요");

    await pickFirst();
    await search.fill("숙소");
    await expect(bar).toContainText("0개 골랐어요");
    await search.fill("");
    await kinds.getByRole("button", { name: "전체" }).click();
    // 비운 검색어는 잠시 뒤에 반영되고 그때 고른 것이 빈다. 목록이 돌아온 뒤에 고른다.
    await expect(rows(page)).toHaveCount(6);

    await pickFirst();
    await rows(page).first().getByTestId("my-file-conversation").click();
    await expect(
      page.getByTestId("my-files-conversation-filter"),
    ).toBeVisible();
    await expect(bar).toContainText("0개 골랐어요");
    await page.getByRole("button", { name: "모든 대화의 파일 보기" }).click();
    await expect(rows(page)).toHaveCount(6);

    await pickFirst();
    await page.getByRole("button", { name: "모두 보기" }).click();
    await expect(page).toHaveURL(/\/files\?view=photos$/);
    await expect(bar).toContainText("0개 골랐어요");
    await pick("바다").click();
    await expect(bar).toContainText("1개 골랐어요");

    await page.goBack();
    await expect(bar).toHaveCount(0);
    await expect(page).toHaveURL(/\/files\?view=photos$/);
    await expect(page.getByRole("button", { name: "선택" })).toBeVisible();
    // 한 번 더 누르면 고르던 한 화면으로 돌아간다.
    await page.goBack();
    await expect(page).toHaveURL(/\/files\?view=files$/);
    await expect(rows(page)).toHaveCount(6);
    await expect(bar).toHaveCount(0);
  });

  await test.step("「사진과 파일」 은 고르기를 끝내며 돌아가고 오가도 이력이 쌓이지 않는다", async () => {
    const showAll = page.getByRole("button", { name: "모두 보기" });
    const back = page.getByRole("button", { name: "사진과 파일" });
    const select = page.getByRole("button", { name: "선택", exact: true });
    const historyLength = () => page.evaluate(() => window.history.length);

    await page.goto("/files");
    await showAll.click();
    await expect(page).toHaveURL(/view=photos$/);
    const length = await historyLength();
    await back.click();
    await expect(page).toHaveURL(/\/files$/);
    await showAll.click();
    await expect(page).toHaveURL(/view=photos$/);
    expect(await historyLength()).toBe(length);

    // 고르는 중에 옮겨 와도 한 번에 돌아간다.
    await back.click();
    await expect(page).toHaveURL(/\/files$/);
    await select.click();
    await showAll.click();
    await expect(page).toHaveURL(/view=photos$/);
    await pick("바다").click();
    await back.click();
    await expect(page).toHaveURL(/\/files$/);
    await expect(bar).toHaveCount(0);
    await expect(rows(page)).toHaveCount(6);

    // 닫은 고르기의 칸에 앞으로 가기로 돌아와도 뒤로 가기 한 번이 한 화면을 연다.
    await select.click();
    await expect(bar).toBeVisible();
    await page.goBack();
    await expect(bar).toHaveCount(0);
    await page.goForward();
    await showAll.click();
    await expect(page).toHaveURL(/view=photos$/);
    await page.goBack();
    await expect(page).toHaveURL(/\/files$/);
    await expect(rows(page)).toHaveCount(6);

    // 사진 전체에서 닫은 고르기의 칸에 돌아와도 단추 한 번이 한 화면을 연다.
    await showAll.click();
    await expect(page).toHaveURL(/view=photos$/);
    await select.click();
    await expect(bar).toBeVisible();
    await page.goBack();
    await expect(bar).toHaveCount(0);
    await page.goForward();
    await back.click();
    await expect(page).toHaveURL(/\/files$/);
    await expect(rows(page)).toHaveCount(6);

    // 저장한 주소로 바로 들어와 고르는 중이면 지금 칸이 한 화면이 된다.
    await page.goto("/files?view=photos");
    await expect(photos(page)).toHaveCount(3);
    const direct = await historyLength();
    await select.click();
    await pick("바다").click();
    await back.click();
    await expect(page).toHaveURL(/\/files$/);
    await expect(rows(page)).toHaveCount(6);
    await expect(bar).toHaveCount(0);
    // 고르기가 넣었던 칸 하나만 앞에 남는다.
    expect(await historyLength()).toBe(direct + 1);
  });
});

/**
 * 요소마다 좌우 끝과, 가운데를 눌렀을 때 막는 것을 한 번에 잰다. 막는 것이 없으면 `blocked` 가 null 이다.
 * 요소마다 누르기를 흉내 내면 매번 멈추기를 기다려 수십 개를 재는 데 몇 초가 든다.
 */
function pressable(controls: Locator) {
  return controls.evaluateAll((nodes) =>
    nodes.map((node) => {
      node.scrollIntoView({ block: "center", behavior: "instant" });
      const { left, right, top, bottom } = node.getBoundingClientRect();
      const hit = document.elementFromPoint(
        (left + right) / 2,
        (top + bottom) / 2,
      );
      const blocked = node.matches(":disabled")
        ? "꺼져 있다"
        : hit !== null && node.contains(hit)
          ? null
          : `${node.textContent} 을 ${hit?.outerHTML.slice(0, 120) ?? "창 밖이라"} 가 막는다`;
      return { left, right, blocked };
    }),
  );
}

test("글자를 200% 로 키운 좁은 폭에서 목록과 고르는 중의 이름, 단추가 화면 안에 모두 보이고 눌린다", async ({
  page,
}) => {
  await page.setViewportSize({ width: 320, height: 800 });
  await fixBrowserTime(page, NOW);
  const spaced = "매주 월요일 아침에 지난주 메일과 일정을 모아 정리한 표";
  const unbroken = "WeeklyReportSummaryForEveryMondayMorning";
  await fakeList(page, {
    items: [spaced, unbroken, "회의록"]
      .map((title, index) =>
        item(9 - index, {
          title,
          description: "지난주에 온 메일과 일정을 한 줄로 길게 설명한 글",
          conversationTitle: "제주 여행 계획과 숙소 비교",
          // 긴 날짜 구분의 머리도 함께 본다.
          ...(index === 2 ? { vaultedAt: "2026-10-10T03:00:00Z" } : {}),
        }),
      )
      .concat(photo(6)),
  });
  await page.goto("/files?view=files");
  await expect(rows(page)).toHaveCount(3);

  await test.step("보통 글자의 360px 에서 한 줄에 드는 이름은 단추가 옆에 남는다", async () => {
    await page.setViewportSize({ width: 360, height: 800 });
    const name = (await page
      .getByRole("button", { name: "회의록 미리보기" })
      .boundingBox())!;
    const remove = (await page
      .getByRole("button", { name: "회의록 지우기" })
      .boundingBox())!;
    expect(remove.x).toBeGreaterThanOrEqual(name.x + name.width);
    expect(remove.y).toBeLessThan(name.y + name.height);
    // 용량 옆의 「선택」 도 같은 줄이다.
    const usage = (await page.getByTestId("my-files-usage").boundingBox())!;
    const choose = (await page
      .getByRole("button", { name: "선택", exact: true })
      .boundingBox())!;
    expect(choose.x).toBeGreaterThanOrEqual(usage.x + usage.width);
    expect(choose.y).toBeLessThan(usage.y + usage.height);
    await page.setViewportSize({ width: 320, height: 800 });
  });

  /** 화면이 가로로 밀리지 않고, 잘린 글 없이 `controls` 가 모두 창 안에서 눌리는지 본다. */
  const expectInside = async (width: number, controls: Locator[]) => {
    expect(await horizontalOverflow(page)).toBe(0);
    // 설명과 나온 대화의 제목은 한 줄 말줄임으로 둔다.
    expect(
      (await clippedText(page, '[data-testid="my-files"]')).filter(
        (problem) => !/"(지난주에 온|제주 여행)/.test(problem),
      ),
    ).toEqual([]);
    for (const control of controls) {
      await expect(control).toHaveCount(1);
      for (const { left, right, blocked } of await pressable(control)) {
        expect(left).toBeGreaterThanOrEqual(0);
        expect(right).toBeLessThanOrEqual(width);
        expect(blocked).toBeNull();
      }
    }
    // 다음 줄로 내려간 단추의 넓힌 자리가 위의 단추를 덮지 않는다.
    expect(await touchProblems(page, '[data-testid="my-files"]')).toEqual([]);
  };
  /** 줄 안의 단추가 그 줄을 벗어나지 않는지 본다. 넓힌 자리는 줄을 품은 `expectInside` 가 함께 쟀다. */
  const expectInsideRows = async () => {
    for (const row of await rows(page).all()) {
      const box = (await row.boundingBox())!;
      const controls = await pressable(row.locator("a, button"));
      expect(controls.length).toBeGreaterThan(0);
      for (const { left, right, blocked } of controls) {
        expect(left).toBeGreaterThanOrEqual(box.x);
        expect(right).toBeLessThanOrEqual(box.x + box.width);
        expect(blocked).toBeNull();
      }
    }
  };
  const showAll = page.getByRole("button", { name: "모두 보기" });
  const kinds = page.getByRole("group", { name: "종류" }).getByRole("button");
  const select = page.getByRole("button", { name: "선택", exact: true });
  const cancel = page.getByRole("button", { name: "취소", exact: true });
  const bar = page.getByTestId("my-files-selection-bar");

  await page.locator("html").evaluate(LARGE_TEXT_WAYS["글자 200%"]);
  for (const width of [320, 360, 390]) {
    await page.setViewportSize({ width, height: 800 });
    await test.step(`${width}px 의 목록`, async () => {
      await expectInside(width, [showAll, select, ...(await kinds.all())]);
      await expectInsideRows();
    });

    await test.step(`${width}px 의 고르는 중`, async () => {
      await select.click();
      for (const label of ["오늘", "2026년 10월"])
        await page
          .getByRole("region", { name: label })
          .getByRole("button", { name: "모두 고르기" })
          .click();
      await expect(bar).toContainText("3개 골랐어요");
      await expectInside(width, [
        showAll,
        cancel,
        ...(await page.getByRole("button", { name: "모두 풀기" }).all()),
        bar.getByText("3개 골랐어요"),
        bar.getByRole("button", { name: "3개 지우기" }),
      ]);
      await expectInsideRows();
      await cancel.click();
      await expect(bar).toHaveCount(0);
    });
  }
});
