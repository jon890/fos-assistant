import type { Page } from "../../node_modules/@playwright/test/index.js";
import { expect, test } from "./fixtures.ts";
import { expectJustAboveMenu, fixBrowserTime } from "./helpers.ts";
import { touchProblems } from "./touch-targets.ts";

// 「내 파일」 화면을 가짜 목록 응답으로 확인한다(스펙 workspace REQ9~REQ18). 목록 API 의 필터링과 쪽 나누기 자체는
// backend 의 ArtifactVaultListTest 가 본다. 여기서는 화면이 인자를 보내고 응답을 그리는지 본다.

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

/** 종류가 없는 옛 보관본이다. 파일 탭의 「전체」 에만 든다. */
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

test("파일 탭의 목록, 필터링, 미리보기와 한 개 또는 여러 개 지우기가 화면과 용량에 반영된다 @both", async ({
  page,
}, testInfo) => {
  await test.step("파일 탭은 내 파일을 날짜 구분 아래 최신순으로 보이고, 대화 이름을 누르면 그 대화의 파일만 남는다", async () => {
    await fixBrowserTime(page, NOW);
    const { requests } = await fakeList(page);
    await page.goto("/files?view=files");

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
    await expect(rows(page).first()).toContainText("11월 지출을 모은 표");
    await expect(rows(page).first()).toContainText("제주 여행 계획");
    await expect(
      rows(page).first().getByRole("img", { name: "표" }),
    ).toBeVisible();
    await expect(page.getByTestId("my-files-usage")).toHaveText(
      "4.0 KB / 5 GB 사용",
    );
    await test.step("대화 이름으로 필터링하고 지운 대화는 누를 수 없다", async () => {
      const deletedRow = rows(page).filter({ hasText: "회의록" });
      await expect(deletedRow.getByTestId("my-file-conversation")).toHaveText(
        "지운 대화",
      );
      await expect(
        deletedRow.getByRole("button", { name: "지운 대화" }),
      ).toHaveCount(0);

      await rows(page)
        .first()
        .getByRole("button", { name: "제주 여행 계획" })
        .click();
      const filter = page.getByTestId("my-files-conversation-filter");
      await expect(filter).toContainText("「제주 여행 계획」 에서 나온 파일");
      await expect(
        filter.getByRole("link", { name: "대화 열기" }),
      ).toHaveAttribute("href", `/chat/${TRIP}`);
      await expect(rows(page)).toHaveCount(3);
      expect(requests.at(-1)?.get("conversation")).toBe(TRIP);

      await filter
        .getByRole("button", { name: "모든 대화의 파일 보기" })
        .click();
      await expect(rows(page)).toHaveCount(4);
    });
  });

  await test.step("줄을 누르면 형식마다 미리보기가 열리고, 지우기는 확인을 거쳐 줄과 용량을 바꾼다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fixBrowserTime(page, NOW);
    const { deleted } = await fakeList(page);
    await page.goto("/files?view=files");

    await rows(page)
      .filter({ hasText: "숙소 목록" })
      .getByRole("button", { name: "숙소 목록 미리보기" })
      .click();
    const preview = page.getByTestId("my-file-preview");
    await expect(preview.getByRole("table")).toContainText("쌀");

    await preview.getByRole("button", { name: "닫기" }).click();
    await rows(page)
      .filter({ hasText: "회의록" })
      .getByRole("button", { name: "회의록 미리보기" })
      .click();
    await expect(preview.getByTestId("my-file-text")).toHaveText(
      "# 회의록\n- 안건",
    );

    await preview.getByRole("button", { name: "닫기" }).click();
    await rows(page)
      .first()
      .getByRole("button", { name: "11월 가계부 미리보기" })
      .click();
    await expect(preview).toContainText("미리보기가 없어요");
    await expect(
      preview.getByRole("link", { name: "내려받기" }),
    ).toHaveAttribute("href", "/api/artifact-vault/6/content?download=1");
    await preview.getByRole("button", { name: "닫기" }).click();
    await test.step("지우기는 확인을 한 번 거치고 줄과 용량을 바꾼다", async () => {
      await rows(page)
        .first()
        .getByRole("button", { name: "11월 가계부 지우기" })
        .click();
      const dialog = page.getByRole("alertdialog");
      await expect(dialog).toContainText("11월 가계부를 지울까요?");
      await dialog.getByRole("button", { name: "취소" }).click();
      await expect(rows(page)).toHaveCount(4);
      expect(deleted).toEqual([]);

      await rows(page)
        .first()
        .getByRole("button", { name: "11월 가계부 지우기" })
        .click();
      await dialog.getByRole("button", { name: "지우기" }).click();
      await expect(dialog).toHaveCount(0);
      await expect(rows(page)).toHaveCount(3);
      expect(deleted).toEqual([6]);
      await expect(page.getByTestId("my-files-usage")).toHaveText(
        "3.0 KB / 5 GB 사용",
      );
    });
  });

  await test.step("선택으로 사진을 고르면 열지 않고 체크되며 N개 지우기로 한꺼번에 지우고 모두 지우면 고르기가 끝난다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fixBrowserTime(page, NOW);
    const { bulk } = await fakeList(page, {
      items: [photo(40), photo(39), photo(38), photo(37)],
    });
    await page.goto("/files?view=photos");

    await page.getByRole("button", { name: "선택" }).click();
    for (const id of [40, 39, 38])
      await page.getByRole("button", { name: `사진 ${id} 고르기` }).click();
    await expect(viewer(page)).toHaveCount(0);
    await expect(page.getByTestId("my-files-check")).toHaveCount(4);
    const bar = page.getByTestId("my-files-selection-bar");
    await bar.getByRole("button", { name: "3개 지우기" }).click();
    const dialog = page.getByRole("alertdialog");
    await expect(dialog).toContainText("3개를 지울까요?");
    await dialog.getByRole("button", { name: "지우기" }).click();

    await expect(photos(page)).toHaveCount(1);
    expect(bulk).toEqual([[40, 39, 38]]);
    await expect(page.getByTestId("my-files-usage")).toHaveText(
      "1.0 KB / 5 GB 사용",
    );
    await expect(bar).toHaveCount(0);
    await expect(page.getByTestId("my-files-check")).toHaveCount(0);
  });

  await test.step("파일 탭의 종류와 검색을 함께 고르면 그 조건으로 다시 읽고 전체로 돌아가면 FILE 로 모두 보인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fixBrowserTime(page, NOW);
    const { requests } = await fakeList(page);
    await page.goto("/files?view=files");
    await expect(rows(page)).toHaveCount(4);

    await page
      .getByRole("group", { name: "종류" })
      .getByRole("button", { name: "표" })
      .click();
    await expect(rows(page)).toHaveCount(2);
    await page.getByRole("searchbox", { name: "내 파일 찾기" }).fill("숙소");
    await expect(rows(page)).toHaveCount(1);
    await expect(rows(page)).toContainText("숙소 목록");
    expect(requests.at(-1)?.get("kind")).toBe("TABLE");
    expect(requests.at(-1)?.get("q")).toBe("숙소");

    await page
      .getByRole("searchbox", { name: "내 파일 찾기" })
      .fill("없는 낱말");
    await expect(page.getByText("찾은 파일이 없어요")).toBeVisible();
    await page.getByRole("searchbox", { name: "내 파일 찾기" }).fill("");
    await page
      .getByRole("group", { name: "종류" })
      .getByRole("button", { name: "전체" })
      .click();
    await expect(rows(page)).toHaveCount(4);
    expect(requests.at(-1)?.get("kind")).toBe("FILE");
    // 「그림」 은 사진 탭이 대신하므로 종류 고르기에 없다.
    await expect(
      page.getByRole("group", { name: "종류" }).getByRole("button"),
    ).toHaveText(["전체", "문서", "표"]);
  });

  await test.step("작업 폴더에서 가져온 파일은 줄과 큰 사진 보기의 대화 자리에 누를 수 없는 「작업 폴더에서 가져옴」 이 보인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fixBrowserTime(page, NOW);
    const imported = {
      conversationId: null,
      conversationTitle: null,
      fromWorkspace: true,
    };
    await fakeList(page, {
      items: [
        item(9, {
          path: "out/성적.csv",
          kind: "TABLE",
          title: "성적.csv",
          ...imported,
        }),
        photo(8, imported),
        ...ITEMS,
      ],
    });
    await page.goto("/files?view=files");

    const importedRow = rows(page).filter({ hasText: "성적.csv" });
    await expect(importedRow.getByTestId("my-file-conversation")).toHaveText(
      "작업 폴더에서 가져옴",
    );
    await expect(
      importedRow.getByRole("button", { name: "작업 폴더에서 가져옴" }),
    ).toHaveCount(0);
    // 대화를 지운 파일은 그대로 「지운 대화」 다.
    await expect(
      rows(page)
        .filter({ hasText: "회의록" })
        .getByTestId("my-file-conversation"),
    ).toHaveText("지운 대화");

    await page.goto("/files?item=8");
    const big = viewer(page);
    await expect(big.getByTestId("photo-viewer-conversation")).toHaveText(
      "작업 폴더에서 가져옴",
    );
    await expect(
      big.getByRole("button", { name: "작업 폴더에서 가져옴" }),
    ).toHaveCount(0);
  });
});

test("사진 탭과 큰 보기, 미리보기는 좁은 화면과 넓은 화면에 맞게 열리고 닫힌다", async ({
  page,
}) => {
  await test.step("큰 보기는 닫기 단추와 뒤로 가기로 닫히고, 나온 대화를 열었다 돌아와도 사진 탭에 남는다", async () => {
    await fixBrowserTime(page, NOW);
    await fakeList(page, { items: MIXED });
    await page.goto("/files?view=photos");

    await photos(page)
      .filter({ has: page.getByRole("img", { name: "숲" }) })
      .getByRole("button")
      .click();
    await expect(
      viewer(page).getByTestId("photo-viewer-conversation"),
    ).toHaveText("지운 대화");
    await expect(
      viewer(page).getByRole("button", { name: "지운 대화" }),
    ).toHaveCount(0);
    await viewer(page).getByRole("button", { name: "닫기" }).click();
    await expect(viewer(page)).toHaveCount(0);

    await photos(page).first().getByRole("button").click();
    await expect(viewer(page)).toBeVisible();
    await page.goBack();
    await expect(viewer(page)).toHaveCount(0);
    await expect(page).toHaveURL(/\/files\?view=photos$/);
    await expect(photos(page)).toHaveCount(3);
    await test.step("나온 대화를 연 뒤 뒤로 가기 한 번이면 사진 탭으로 돌아온다", async () => {
      await photos(page).first().getByRole("button").click();
      await viewer(page)
        .getByRole("button", { name: "제주 여행 계획" })
        .click();
      await expect(page).toHaveURL(new RegExp(`/chat/${TRIP}$`));
      await page.goBack();
      await expect(page).toHaveURL(/\/files\?view=photos$/);
      await expect(viewer(page)).toHaveCount(0);
    });
  });

  await test.step("사진 탭은 날짜 구분 아래 정사각 격자이고, 휴대폰 폭은 한 줄에 세 장, 넓은 화면은 더 많이 놓는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.setViewportSize({ width: 360, height: 760 });
    await fixBrowserTime(page, NOW);
    const many = Array.from({ length: 8 }, (_, index) => photo(100 - index));
    await fakeList(page, { items: many, limit: 4 });
    await page.goto("/files?view=photos");

    await expect(photos(page)).toHaveCount(8);
    const boxes = await Promise.all(
      (await photos(page).all()).slice(0, 4).map((cell) => cell.boundingBox()),
    );
    expect(boxes[0]!.y).toBe(boxes[2]!.y);
    expect(boxes[3]!.y).toBeGreaterThan(boxes[0]!.y);
    expect(Math.abs(boxes[0]!.width - boxes[0]!.height)).toBeLessThanOrEqual(1);
    await expect(
      page.getByTestId("my-files-photo-grid").first(),
    ).not.toContainText("사진 100");
    await expect(
      page.getByTestId("my-files-photo-grid").first(),
    ).not.toContainText("KB");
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

  await test.step("사진을 누르면 화면을 채운 큰 보기가 열리고 화살표, 앞뒤 단추, 밀기로 넘기며 끝에서 다음 쪽을 읽는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.setViewportSize({ width: 360, height: 760 });
    await fixBrowserTime(page, NOW);
    const many = [
      photo(40, { title: "첫째" }),
      photo(39, { title: "둘째" }),
      photo(38, { title: "셋째" }),
    ];
    const { requests } = await fakeList(page, { items: many, limit: 2 });
    await page.goto("/files?view=photos");
    // 끝 감지가 다음 쪽을 읽기 전에 사진을 연다. 이어 읽기가 끝나도 같은 차례다.
    await photos(page).first().getByRole("button").click();

    await expect(viewer(page)).toBeVisible();
    await expect(
      viewer(page).getByRole("heading", { name: "첫째" }),
    ).toBeVisible();
    await expect(viewer(page)).toContainText("제주 여행 계획");
    const image = (await viewer(page)
      .getByTestId("photo-viewer-image")
      .boundingBox())!;
    expect(image.width).toBeGreaterThanOrEqual(359);
    await expect(
      viewer(page).getByRole("button", { name: "앞 사진" }),
    ).toHaveCount(0);

    await page.keyboard.press("ArrowRight");
    await expect(
      viewer(page).getByRole("heading", { name: "둘째" }),
    ).toBeVisible();
    await viewer(page).getByRole("button", { name: "앞 사진" }).click();
    await expect(
      viewer(page).getByRole("heading", { name: "첫째" }),
    ).toBeVisible();

    // 왼쪽으로 밀면 다음 사진이다.
    const stage = (await viewer(page)
      .getByTestId("photo-viewer-stage")
      .boundingBox())!;
    const y = stage.y + stage.height / 2;
    await page.mouse.move(stage.x + 300, y);
    await page.mouse.down();
    await page.mouse.move(stage.x + 120, y, { steps: 4 });
    await page.mouse.up();
    await expect(
      viewer(page).getByRole("heading", { name: "둘째" }),
    ).toBeVisible();

    await page.keyboard.press("ArrowRight");
    await expect(
      viewer(page).getByRole("heading", { name: "셋째" }),
    ).toBeVisible();
    expect(requests.some((params) => params.get("before") === "39")).toBe(true);
    await expect(
      viewer(page).getByRole("button", { name: "다음 사진" }),
    ).toHaveCount(0);
    await page.keyboard.press("ArrowRight");
    await expect(
      viewer(page).getByRole("heading", { name: "셋째" }),
    ).toBeVisible();

    await page.keyboard.press("Escape");
    await expect(viewer(page)).toHaveCount(0);
    await expect(page).toHaveURL(/\/files\?view=photos$/);
  });

  await test.step("휴대폰 폭에서도 찾기와 단추, 미리보기가 화면 안에 있고, 넓은 화면의 미리보기는 목록을 덮는 창이다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.setViewportSize({ width: 360, height: 760 });
    await fixBrowserTime(page, NOW);
    await fakeList(page);
    await page.goto("/files?view=files");

    const search = page.getByRole("searchbox", { name: "내 파일 찾기" });
    const kinds = page.getByRole("group", { name: "종류" });
    await expect(search).toBeVisible();
    await expect(kinds).toBeVisible();
    const listTop = (await rows(page).first().boundingBox())!.y;
    expect((await search.boundingBox())!.y).toBeLessThan(listTop);
    expect((await kinds.boundingBox())!.y).toBeLessThan(listTop);
    for (const name of ["11월 가계부 내려받기", "11월 가계부 지우기"]) {
      const box = (await rows(page)
        .first()
        .getByRole(name.endsWith("내려받기") ? "link" : "button", { name })
        .boundingBox())!;
      expect(box.x).toBeGreaterThanOrEqual(0);
      expect(box.x + box.width).toBeLessThanOrEqual(360);
    }
    expect(
      await page.evaluate(() => document.documentElement.scrollWidth),
    ).toBeLessThanOrEqual(360);

    await rows(page)
      .filter({ hasText: "회의록" })
      .getByRole("button", { name: "회의록 미리보기" })
      .click();
    const sheet = page
      .getByRole("dialog")
      .filter({ has: page.getByTestId("my-file-text") });
    await expect(sheet.getByTestId("my-file-text")).toBeVisible();
    const sheetBox = (await page.getByTestId("my-file-preview").boundingBox())!;
    expect(sheetBox.width).toBeGreaterThanOrEqual(359);
    await page.keyboard.press("Escape");
    await expect(sheet).toHaveCount(0);
    await test.step("넓은 화면에서도 미리보기는 목록을 덮는 창이고 Esc 와 바깥 누르기로 닫힌다", async () => {
      await page.setViewportSize({ width: 1440, height: 900 });

      const open = rows(page)
        .filter({ hasText: "회의록" })
        .getByRole("button", { name: "회의록 미리보기" });
      await open.click();
      await expect(sheet.getByTestId("my-file-text")).toBeVisible();
      const box = (await page.getByTestId("my-file-preview").boundingBox())!;
      // 목록 칸이 좁아지지 않고, 창은 본문 폭보다 넓게 화면을 덮는다.
      expect(box.width).toBeGreaterThan(1000);
      expect(box.x + box.width).toBeLessThanOrEqual(1440);
      expect(
        await page.evaluate(() => document.documentElement.scrollWidth),
      ).toBeLessThanOrEqual(1440);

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
});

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

test("내 파일은 마지막 탭과 링크가 가리키는 자리를 지키고 이어 읽으며 빈 목록과 실패를 알린다", async ({
  page,
}) => {
  await test.step("처음 열면 사진 탭이고 파일 탭은 옛 보관본까지 보이며 다시 열면 마지막 탭과 검색어 공유가 지켜진다", async () => {
    await fixBrowserTime(page, NOW);
    const { requests } = await fakeList(page, { items: MIXED });
    await page.goto("/files");

    await expect(page).toHaveURL(/\/files\?view=photos$/);
    await expect(page.getByRole("tab", { name: "사진" })).toHaveAttribute(
      "aria-selected",
      "true",
    );
    await expect(photos(page)).toHaveCount(3);
    // 탭을 정하기 전에 다른 조건의 목록 요청이 나가지 않는다.
    expect(requests.map((params) => params.get("kind"))).toEqual(["IMAGE"]);
    await expect(page.getByRole("group", { name: "종류" })).toHaveCount(0);

    await page.getByRole("searchbox", { name: "내 파일 찾기" }).fill("보고서");
    await page.getByRole("tab", { name: "파일" }).click();
    await expect(page).toHaveURL(/view=files/);
    await expect(
      page.getByRole("searchbox", { name: "내 파일 찾기" }),
    ).toHaveValue("보고서");
    await expect(rows(page)).toHaveCount(1);
    await expect(rows(page)).toContainText("여행 보고서");
    await page.getByRole("searchbox", { name: "내 파일 찾기" }).fill("");
    await expect(rows(page)).toHaveCount(2);
    await expect(rows(page).filter({ hasText: "옛 보관본" })).toHaveCount(1);
    expect(requests.at(-1)?.get("kind")).toBe("FILE");

    await page.goto("/files");
    await expect(page).toHaveURL(/\/files\?view=files$/);
    await expect(rows(page)).toHaveCount(2);
  });

  await test.step("링크로 들어오면 그림은 사진 탭의 큰 보기, PDF 는 파일 탭의 미리보기로 열리고 그 탭을 기억하지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    // 앞 단계가 기억시킨 마지막 탭을 지워 처음 여는 상태로 만든다
    await page.evaluate(() => localStorage.clear());
    await fixBrowserTime(page, NOW);
    await fakeList(page, { items: MIXED });
    await page.goto("/files?view=photos");
    await page.getByRole("tab", { name: "사진" }).click();

    await page.goto("/files?item=29");
    await expect(page.getByTestId("my-file-preview")).toBeVisible();
    await expect(page).toHaveURL(/\/files\?view=files$/);
    await page
      .getByTestId("my-file-preview")
      .getByRole("button", { name: "닫기" })
      .click();
    await expect(page.getByRole("tab", { name: "파일" })).toHaveAttribute(
      "aria-selected",
      "true",
    );

    await page.goto("/files?item=28");
    await expect(
      viewer(page).getByRole("heading", { name: "노을" }),
    ).toBeVisible();
    await expect(page).toHaveURL(/\/files\?view=photos$/);
    // 읽은 목록에 있는 사진이라 그 자리에서 앞뒤로 넘긴다.
    await expect(
      viewer(page).getByRole("button", { name: "앞 사진" }),
    ).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(viewer(page)).toHaveCount(0);
    await expect(page).toHaveURL(/\/files\?view=photos$/);

    // 링크로 연 파일 탭을 마지막 탭으로 적지 않았다.
    await page.goto("/files");
    await expect(page).toHaveURL(/\/files\?view=photos$/);
  });

  await test.step("파일이 많으면 아래로 내려가며 빠지거나 겹치는 줄 없이 이어서 읽는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fixBrowserTime(page, NOW);
    const many = Array.from({ length: 7 }, (_, index) =>
      item(100 - index, { title: `파일 ${100 - index}` }),
    );
    const { requests } = await fakeList(page, { items: many, limit: 3 });
    await page.goto("/files?view=files");

    // 목록 끝이 화면 안에 있으면 끝까지 이어 읽는다.
    await expect(rows(page)).toHaveCount(7);
    await expect(page.getByRole("button", { name: "더 보기" })).toHaveCount(0);
    const titles = await rows(page)
      .locator("span.font-medium")
      .allTextContents();
    expect(titles).toEqual(many.map((candidate) => candidate.title));
    expect(requests.map((params) => params.get("before"))).toEqual([
      null,
      "98",
      "95",
    ]);
    // 내려받기와 지우기가 붙어 있어도 서로의 자리를 받지 않는다.
    expect(await touchProblems(page, '[data-testid="my-file"]')).toEqual([]);
  });

  await test.step("빈 목록, 가득 찬 용량, 불러오기 실패가 각각 다른 안내를 보이고 다시 읽기로 읽는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fixBrowserTime(page, NOW);
    let failing = true;
    await fakeList(page, { items: [], full: true, fail: () => failing });
    await page.goto("/files?view=files");

    await expect(page.getByTestId("my-files-failure")).toContainText(
      "지금은 보관하거나 열 수 없어요",
    );
    failing = false;
    await page.getByRole("button", { name: "다시 읽기" }).click();
    await expect(page.getByText("아직 내 파일이 없어요")).toBeVisible();
    await expect(
      page.getByText("대화에서 에이전트가 만든 파일이 여기 모여요.", {
        exact: false,
      }),
    ).toBeVisible();
    await expect(page.getByTestId("my-files-full")).toContainText(
      "새 파일이 들어오지 않으니",
    );
    await page.getByRole("tab", { name: "사진" }).click();
    await expect(page.getByText("아직 사진이 없어요")).toBeVisible();
  });

  await test.step("첫 쪽 밖 사진의 링크는 그 한 장만 앞뒤 없이 보이고 닫으면 최신 사진부터 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fixBrowserTime(page, NOW);
    const many = Array.from({ length: 6 }, (_, index) => photo(100 - index));
    await fakeList(page, { items: many, limit: 2 });
    await page.setViewportSize({ width: 360, height: 300 });
    await page.goto("/files?item=95");

    await expect(
      viewer(page).getByRole("heading", { name: "사진 95" }),
    ).toBeVisible();
    await expect(
      viewer(page).getByRole("button", { name: "앞 사진" }),
    ).toHaveCount(0);
    await expect(
      viewer(page).getByRole("button", { name: "다음 사진" }),
    ).toHaveCount(0);
    await page.keyboard.press("ArrowLeft");
    await expect(
      viewer(page).getByRole("heading", { name: "사진 95" }),
    ).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(viewer(page)).toHaveCount(0);
    await expect(photos(page).first().getByRole("img")).toHaveAttribute(
      "alt",
      "사진 100",
    );
  });
});

test("사진과 파일을 지우거나 고를 때 실패와 상한, 고른 것이 비는 때를 알린다", async ({
  page,
}) => {
  await test.step("큰 보기에서 지우면 목록에서 빠지고 다음 사진, 마지막이면 앞 사진, 남은 사진이 없으면 닫힌다", async () => {
    await fixBrowserTime(page, NOW);
    const { deleted } = await fakeList(page, {
      items: [
        photo(40, { title: "첫째" }),
        photo(39, { title: "둘째" }),
        photo(38, { title: "셋째" }),
      ],
    });
    await page.goto("/files?view=photos");

    async function remove() {
      await viewer(page).getByRole("button", { name: "지우기" }).click();
      await page
        .getByRole("alertdialog")
        .getByRole("button", { name: "지우기" })
        .click();
      await expect(page.getByRole("alertdialog")).toHaveCount(0);
    }

    await photos(page).first().getByRole("button").click();
    await remove();
    await expect(
      viewer(page).getByRole("heading", { name: "둘째" }),
    ).toBeVisible();
    await expect(photos(page)).toHaveCount(2);
    await page.keyboard.press("ArrowRight");
    await expect(
      viewer(page).getByRole("heading", { name: "셋째" }),
    ).toBeVisible();
    await remove();
    await expect(
      viewer(page).getByRole("heading", { name: "둘째" }),
    ).toBeVisible();
    await remove();
    await expect(viewer(page)).toHaveCount(0);
    expect(deleted).toEqual([40, 38, 39]);
    await expect(page.getByText("아직 사진이 없어요")).toBeVisible();
  });

  await test.step("지우지 못한 까닭은 확인 창 안에 보이고, 다시 누르거나 창을 닫으면 사라진다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fixBrowserTime(page, NOW);
    const { deleted } = await fakeList(page, {
      items: [photo(40, { title: "첫째" }), photo(39, { title: "둘째" })],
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
    await viewer(page).getByRole("button", { name: "지우기" }).click();
    const dialog = page.getByRole("alertdialog");
    const confirm = dialog.getByRole("button", { name: "지우기" });
    // 창 뒤의 화면은 aria-hidden 이라 역할로 찾히지 않는다. 숨은 것까지 세어 옛 안내가 남지 않았는지 본다.
    const behind = page
      .getByTestId("my-files")
      .getByRole("alert", { includeHidden: true });

    await test.step("서버 오류", async () => {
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
      await viewer(page).getByRole("button", { name: "지우기" }).click();
      await expect(dialog).toBeVisible();
      await expect(dialog.getByRole("alert")).toHaveCount(0);
    });

    await test.step("성공하면 창이 닫히고 옛 안내가 목록에 남지 않는다", async () => {
      failure = null;
      await confirm.click();
      await expect(dialog).toHaveCount(0);
      await expect(photos(page)).toHaveCount(1);
      await expect(behind).toHaveCount(0);
      expect(deleted).toEqual([40]);
    });
  });

  await test.step("일부만 지워지면 못 지운 것이 체크된 채 남고, 연결이 끊기면 고른 것이 모두 남아 다시 지우라고 안내한다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fixBrowserTime(page, NOW);
    const options: Parameters<typeof fakeList>[1] = {
      items: [photo(40), photo(39), photo(38), photo(37), photo(36)],
      bulkFail: [38, 36],
    };
    await fakeList(page, options);
    await page.goto("/files?view=photos");

    await page.getByRole("button", { name: "선택" }).click();
    await page.getByRole("button", { name: "모두 고르기" }).click();
    await page.getByRole("button", { name: "5개 지우기" }).click();
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "지우기" })
      .click();
    await expect(photos(page)).toHaveCount(2);
    await expect(page.getByTestId("my-files-selection-notice")).toHaveText(
      "2개는 지우지 못했어요. 다시 지워 주세요",
    );
    await expect(
      page.getByRole("button", { name: "사진 38 고르기" }),
    ).toHaveAttribute("aria-pressed", "true");
    await expect(
      page.getByRole("button", { name: "2개 지우기" }),
    ).toBeVisible();

    // 연결이 끊겨 결과를 받지 못하면 고른 것이 모두 남는다.
    options.bulkFail = "abort";
    await page.getByRole("button", { name: "2개 지우기" }).click();
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "지우기" })
      .click();
    await expect(page.getByTestId("my-files-selection-notice")).toHaveText(
      "지우지 못했어요. 다시 지워 주세요",
    );
    await expect(photos(page)).toHaveCount(2);
    await expect(
      page.getByRole("button", { name: "2개 지우기" }),
    ).toBeVisible();
  });

  await test.step("120장이 든 날짜 구분의 모두 고르기는 100장만 고르고 상한 안내를 보이며 다 고른 구분은 모두 풀기가 된다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fixBrowserTime(page, NOW);
    const many = Array.from({ length: 120 }, (_, index) => photo(1000 - index));
    const few = [
      photo(10, { vaultedAt: "2026-10-01T03:00:00Z" }),
      photo(9, { vaultedAt: "2026-10-01T03:00:00Z" }),
    ];
    await fakeList(page, { items: [...many, ...few], limit: 200 });
    await page.goto("/files?view=photos");
    await expect(photos(page)).toHaveCount(122);

    await page.getByRole("button", { name: "선택" }).click();
    const today = page.getByRole("region", { name: "오늘" });
    await today.getByRole("button", { name: "모두 고르기" }).click();
    await expect(
      page.getByRole("button", { name: "100개 지우기" }),
    ).toBeVisible();
    await expect(page.getByTestId("my-files-selection-notice")).toHaveText(
      "한 번에 100개까지 지울 수 있어요",
    );
    await page.getByRole("button", { name: "사진 10 고르기" }).click();
    await expect(
      page.getByRole("button", { name: "사진 10 고르기" }),
    ).toHaveAttribute("aria-pressed", "false");
    await expect(
      today.getByRole("button", { name: "모두 고르기" }),
    ).toBeVisible();

    // 자리를 비운 뒤 다른 구분을 모두 고르면 그 구분은 모두 풀기가 된다.
    for (const id of [1000, 999, 998])
      await page.getByRole("button", { name: `사진 ${id} 고르기` }).click();
    const october = page.getByRole("region", { name: "2026년 10월" });
    await october.getByRole("button", { name: "모두 고르기" }).click();
    await expect(
      october.getByRole("button", { name: "모두 풀기" }),
    ).toBeVisible();
    await october.getByRole("button", { name: "모두 풀기" }).click();
    await expect(
      page.getByRole("button", { name: "97개 지우기" }),
    ).toBeVisible();

    // 휴대폰에서 목록이 화면보다 길면 고르기 줄은 떠 있는 메뉴 바로 위에 붙는다.
    await page.setViewportSize({ width: 360, height: 780 });
    await expectJustAboveMenu(page, page.getByTestId("my-files-selection-bar"));
  });

  await test.step("고르는 중에 탭, 검색, 대화 필터, 종류를 바꾸면 고른 것이 비고 줄의 단추는 숨으며 뒤로 가기는 고르기만 끝낸다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fixBrowserTime(page, NOW);
    await fakeList(page, { items: [...MIXED, ...ITEMS] });
    await page.goto("/files?view=files");

    await page.getByRole("button", { name: "선택" }).click();
    await expect(
      rows(page)
        .first()
        .getByRole("button", { name: /지우기$/ }),
    ).toHaveCount(0);
    await expect(
      rows(page)
        .first()
        .getByRole("link", { name: /내려받기$/ }),
    ).toHaveCount(0);
    const bar = page.getByTestId("my-files-selection-bar");

    await rows(page)
      .first()
      .getByRole("button", { name: /고르기$/ })
      .click();
    await expect(bar).toContainText("1개 골랐어요");
    await page
      .getByRole("group", { name: "종류" })
      .getByRole("button", { name: "표" })
      .click();
    await expect(bar).toContainText("0개 골랐어요");

    await rows(page)
      .first()
      .getByRole("button", { name: /고르기$/ })
      .click();
    await page.getByRole("searchbox", { name: "내 파일 찾기" }).fill("숙소");
    await expect(bar).toContainText("0개 골랐어요");
    await page.getByRole("searchbox", { name: "내 파일 찾기" }).fill("");
    await page
      .getByRole("group", { name: "종류" })
      .getByRole("button", { name: "전체" })
      .click();

    await rows(page)
      .first()
      .getByRole("button", { name: /고르기$/ })
      .click();
    await rows(page).first().getByTestId("my-file-conversation").click();
    await expect(
      page.getByTestId("my-files-conversation-filter"),
    ).toBeVisible();
    await expect(bar).toContainText("0개 골랐어요");
    await page.getByRole("button", { name: "모든 대화의 파일 보기" }).click();

    await rows(page)
      .first()
      .getByRole("button", { name: /고르기$/ })
      .click();
    await page.getByRole("tab", { name: "사진" }).click();
    await expect(bar).toContainText("0개 골랐어요");
    await page.getByRole("button", { name: "바다 고르기" }).click();
    await expect(bar).toContainText("1개 골랐어요");

    await page.goBack();
    await expect(bar).toHaveCount(0);
    await expect(page).toHaveURL(/\/files\?view=photos$/);
    await expect(page.getByRole("button", { name: "선택" })).toBeVisible();
  });
});
