/**
 * 파일 공간 본문의 보안 계약을 실제 Next 서버 라우트 → Control Plane → 합성 작업 폴더로 확인한다(#370).
 *
 * `workspace-files.spec.ts` 는 `page.route` 로 `/api/workspace/**` 를 대신 답해 서버 라우트의 머리글 옮기기를 지나지 않는다.
 * 이 spec 은 응답 대역을 쓰지 않는다. 머리글 목록은 `web/src/app/api/workspace/files/[...path]/route.ts`, 값은
 * Control Plane 의 `WorkspaceController` 와 `SandboxedContentPolicy` 가 갖는다.
 */
import { request as httpRequest } from "node:http";
import { link, mkdir, rm, symlink, writeFile } from "node:fs/promises";
import { basename, dirname, join } from "node:path";
import type { BrowserContext } from "../../node_modules/@playwright/test/index.js";
import { expect, test } from "./fixtures.ts";
import { WEB_BASE_URL } from "./settings.ts";

/** 작업 폴더 밖에 둔 합성 본문이다. 어떤 응답에도 이 글이 실리면 격리가 깨진 것이다. */
const OUTSIDE_SECRET = "작업 폴더 밖의 합성 본문";

/** 1x1 PNG 다. 상대 경로 사진이 실제로 불렸는지 `naturalWidth` 로 본다. */
const PIXEL_PNG = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
  "base64",
);

/** 스크립트가 돌면 표지 글을 바꾸고, 부모 문서에 흔적을 남기고, 앱 API 를 부른다. 셋 다 일어나면 안 된다. */
const REPORT_HTML = `<!doctype html>
<html><head><meta charset="utf-8"><link rel="stylesheet" href="style.css"></head>
<body>
<p id="marker">원래 글</p>
<img id="pixel" src="pixel.png" alt="">
<script>
document.getElementById("marker").textContent = "스크립트 실행됨";
try { parent.document.body.dataset.workspaceLeak = "1"; } catch (error) {}
fetch("/api/me?from=workspace-html");
</script>
</body></html>`;

async function prepareReport(ownerDir: string) {
  const directory = join(ownerDir, "report");
  await mkdir(directory, { recursive: true });
  await writeFile(join(directory, "page.html"), REPORT_HTML);
  await writeFile(
    join(directory, "style.css"),
    "#marker { color: rgb(1, 2, 3); }",
  );
  await writeFile(join(directory, "pixel.png"), PIXEL_PNG);
  await writeFile(join(ownerDir, "note.txt"), "합성 메모 글");
}

/** 주인 디렉터리의 형제 자리에 작업 폴더 밖 본문을 둔다. `..` 로 한 칸 나가면 닿는 자리다. */
async function prepareOutside(ownerDir: string) {
  const outside = join(dirname(ownerDir), `outside-${basename(ownerDir)}`);
  await mkdir(outside, { recursive: true });
  await writeFile(join(outside, "secret.txt"), OUTSIDE_SECRET);
  return outside;
}

type RawResponse = {
  status: number;
  headers: Record<string, string | string[] | undefined>;
  body: string;
  bytes: Buffer;
};

/**
 * 주소를 정규화하지 않고 웹 서버에 그대로 보낸다. `fetch` 와 Playwright 요청은 `%2e%2e` 같은 점 조각을 보내기 전에 풀어 버린다.
 * `signedIn` 이면 이 context 의 로그인 쿠키를 함께 보낸다.
 */
async function rawGet(
  context: BrowserContext,
  rawPath: string,
  signedIn = true,
): Promise<RawResponse> {
  const cookie = signedIn
    ? (await context.cookies(WEB_BASE_URL))
        .map(({ name, value }) => `${name}=${value}`)
        .join("; ")
    : "";
  const base = new URL(WEB_BASE_URL);
  return new Promise((resolve, reject) => {
    const sent = httpRequest(
      {
        host: base.hostname,
        port: base.port,
        method: "GET",
        path: rawPath,
        headers: cookie === "" ? {} : { cookie },
      },
      (response) => {
        const chunks: Buffer[] = [];
        response.on("data", (chunk: Buffer) => chunks.push(chunk));
        response.on("end", () =>
          resolve({
            status: response.statusCode ?? 0,
            headers: response.headers,
            body: Buffer.concat(chunks).toString("utf-8"),
            bytes: Buffer.concat(chunks),
          }),
        );
        response.on("error", reject);
      },
    );
    sent.on("error", reject);
    sent.end();
  });
}

/**
 * 압축하지 않은 응답은 본문이 모두 오고, `Content-Length` 가 있으면 실제로 받은 바이트 수와 같아야 한다.
 * `rawGet` 은 `Accept-Encoding` 을 보내지 않으므로 웹 서버가 본문을 압축하지 않는다.
 * Next 는 흘려보내는 본문을 chunked 로 보내며 Control Plane 의 길이를 옮기지 않는다(CI 실측). 길이가 빠진 것은 틀린 길이가 아니다.
 */
function expectHonestLength(raw: RawResponse, expected: string) {
  expect(raw.status).toBe(200);
  expect(raw.headers["content-encoding"]).toBeUndefined();
  expect(raw.body).toBe(expected);
  const length = raw.headers["content-length"];
  if (length !== undefined) expect(Number(length)).toBe(raw.bytes.byteLength);
}

/**
 * 압축을 받는 요청이다. 웹 서버가 본문을 압축하면 압축 전 길이가 남아 있으면 안 된다.
 * Playwright 는 압축을 풀어 주므로 압축된 바이트 수는 셀 수 없고, 길이 머리글이 빠졌는지만 본다.
 */
function expectNoStaleLength(headers: Record<string, string>) {
  if (headers["content-encoding"] !== undefined)
    expect(headers["content-length"]).toBeUndefined();
}

test("HTML 미리보기는 스크립트를 돌리지 않고 로그인하지 않은 요청은 본문을 받지 못한다 @both", async ({
  page,
  context,
  workspace,
}) => {
  await test.step("HTML 미리보기는 iframe 과 새 탭 모두에서 스크립트를 돌리지 않고 같은 폴더의 스타일과 사진은 불러온다", async () => {
    await prepareReport(workspace.ownerDir);
    const htmlApiCalls: string[] = [];
    context.on("request", (request) => {
      if (new URL(request.url()).searchParams.get("from") === "workspace-html")
        htmlApiCalls.push(request.url());
    });

    await page.goto("/files/workspace?path=report&file=report%2Fpage.html");
    const frameElement = page.getByTestId("workspace-frame");
    await expect(frameElement).toHaveAttribute(
      "src",
      "/api/workspace/files/report/page.html",
    );
    const frame = page.frameLocator('[data-testid="workspace-frame"]');
    const marker = frame.locator("#marker");
    await expect(marker).toHaveText("원래 글");
    await expect(marker).toHaveCSS("color", "rgb(1, 2, 3)");
    await expect
      .poll(() =>
        frame
          .locator("#pixel")
          .evaluate((image: HTMLImageElement) => image.naturalWidth),
      )
      .toBe(1);
    expect(
      await page.evaluate(() => document.body.dataset.workspaceLeak),
    ).toBeUndefined();

    // 주소를 새 탭에서 바로 열어도 응답의 CSP sandbox 가 스크립트를 막는다.
    const tab = await context.newPage();
    try {
      const opened = await tab.goto("/api/workspace/files/report/page.html");
      expect(opened?.status()).toBe(200);
      await expect(tab.locator("#marker")).toHaveText("원래 글");
      await expect(tab.locator("#marker")).toHaveCSS("color", "rgb(1, 2, 3)");
    } finally {
      await tab.close();
    }
    expect(htmlApiCalls).toEqual([]);
  });

  await test.step("로그인하지 않은 요청과 경로 우회 요청은 작업 폴더 밖 본문을 내지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await prepareReport(workspace.ownerDir);
    const outside = await prepareOutside(workspace.ownerDir);
    const outsideName = basename(outside);
    try {
      const anonymous = await rawGet(
        context,
        "/api/workspace/files/note.txt",
        false,
      );
      expect(anonymous.status).toBe(401);
      expect(anonymous.body).not.toContain("합성 메모 글");

      // 한 칸 나가면 작업 폴더 밖 본문에 닿는 경로들이다. 어느 것도 2xx 가 아니고 본문을 보내지 않는다.
      // 빈 조각과 끝 `/`, `.` 은 Next 가 라우트에 닿기 전에 308 로 정규화한다. 그 이동은 파일 공간 주소 안에 머문다.
      const attempts = [
        `/api/workspace/files/%2e%2e/${outsideName}/secret.txt`,
        `/api/workspace/files/%2E%2E/${outsideName}/secret.txt`,
        `/api/workspace/files/%252e%252e/${outsideName}/secret.txt`,
        `/api/workspace/files/report%2F..%2F..%2F${outsideName}%2Fsecret.txt`,
        `/api/workspace/files/report%5C..%5C..%5C${outsideName}%5Csecret.txt`,
        `/api/workspace/files/report%3B/..%3B/${outsideName}/secret.txt`,
        `/api/workspace/files/report;x=1/note.txt`,
        `/api/workspace/files/report//note.txt`,
        `/api/workspace/files/.`,
        `/api/workspace/files/`,
      ];
      for (const attempt of attempts) {
        const answer = await rawGet(context, attempt);
        expect.soft(answer.status, attempt).toBeGreaterThanOrEqual(300);
        expect.soft(answer.status, attempt).toBeLessThan(500);
        if (answer.status < 400) {
          const location = new URL(
            String(answer.headers.location ?? ""),
            WEB_BASE_URL,
          );
          expect
            .soft(location.origin, attempt)
            .toBe(new URL(WEB_BASE_URL).origin);
          expect
            .soft(location.pathname, attempt)
            .toMatch(/^\/api\/workspace\/files(\/|$)/);
          expect.soft(location.pathname, attempt).not.toContain(outsideName);
        }
        expect.soft(answer.body, attempt).not.toContain(OUTSIDE_SECRET);
        expect.soft(answer.headers["x-frame-options"], attempt).toBeUndefined();
      }
    } finally {
      await rm(outside, { recursive: true, force: true });
    }
  });
});

test("작업 폴더의 본문은 sandbox 머리글로만 오고 폴더 밖을 가리키는 링크는 열리지 않는다 @both", async ({
  page,
  context,
  workspace,
}) => {
  await test.step("HTML 미리보기는 sandbox CSP 와 nosniff, 저장하지 않는 캐시, 실제 바이트와 같은 길이로 오고 X-Frame-Options 는 옮기지 않는다", async () => {
    await prepareReport(workspace.ownerDir);

    const response = await page.request.get(
      "/api/workspace/files/report/page.html",
    );
    expect(response.status()).toBe(200);
    const headers = response.headers();
    expect(headers["content-type"]).toMatch(/^text\/html/);
    expect(headers["content-security-policy"]).toMatch(
      /^sandbox allow-same-origin allow-popups allow-popups-to-escape-sandbox;/,
    );
    expect(headers["content-security-policy"]).not.toContain("allow-scripts");
    expect(headers["content-security-policy"]).toContain("default-src 'none'");
    expect(headers["x-content-type-options"]).toBe("nosniff");
    expect(headers["cache-control"]).toBe("private, no-store");
    expect(headers["content-disposition"]).toMatch(/^inline;/);
    expect(headers["content-disposition"]).toContain("page.html");
    expect(headers["x-frame-options"]).toBeUndefined();
    const body = await response.body();
    expect(body.toString("utf-8")).toBe(REPORT_HTML);
    expectNoStaleLength(headers);
    expectHonestLength(
      await rawGet(context, "/api/workspace/files/report/page.html"),
      REPORT_HTML,
    );
  });

  await test.step("download=1 만 내려받기로 옮기고 다른 인자와 Range 머리글은 Control Plane 에 넘기지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await prepareReport(workspace.ownerDir);
    const text = "합성 메모 글";

    const download = await page.request.get(
      "/api/workspace/files/note.txt?download=1",
    );
    expect(download.status()).toBe(200);
    expect(download.headers()["content-disposition"]).toMatch(/^attachment;/);
    expect(download.headers()["content-security-policy"]).toBe(
      "sandbox; default-src 'none'",
    );

    // download 가 1 이 아니면 미리보기다. 함께 보낸 다른 인자는 응답을 바꾸지 않는다.
    const other = await page.request.get(
      "/api/workspace/files/note.txt?download=true&path=..%2F..&cursor=x",
    );
    expect(other.status()).toBe(200);
    expect(other.headers()["content-disposition"]).toMatch(/^inline;/);
    expect(await other.text()).toBe(text);

    // Range 를 옮기면 Control Plane 이 206 과 잘린 본문을 낼 수 있다. 요청 머리글은 옮기지 않으므로 전체 본문이 온다.
    const ranged = await page.request.get("/api/workspace/files/note.txt", {
      headers: { range: "bytes=0-2" },
    });
    expect(ranged.status()).toBe(200);
    expect(await ranged.text()).toBe(text);
    expectNoStaleLength(ranged.headers());
    expectHonestLength(
      await rawGet(context, "/api/workspace/files/note.txt?download=1"),
      text,
    );
  });

  await test.step("작업 폴더 밖을 가리키는 파일 링크, 디렉터리 링크, 하드 링크는 실제 서버 경로에서도 열리지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const outside = await prepareOutside(workspace.ownerDir);
    try {
      await symlink(
        join(outside, "secret.txt"),
        join(workspace.ownerDir, "file-link.txt"),
      );
      await symlink(outside, join(workspace.ownerDir, "dir-link"));
      await link(
        join(outside, "secret.txt"),
        join(workspace.ownerDir, "hard-link.txt"),
      );
      for (const path of [
        "file-link.txt",
        "dir-link/secret.txt",
        "hard-link.txt",
      ]) {
        for (const query of ["", "?download=1"]) {
          const response = await page.request.get(
            `/api/workspace/files/${path}${query}`,
          );
          expect
            .soft(response.status(), path + query)
            .toBeGreaterThanOrEqual(400);
          expect.soft(response.status(), path + query).toBeLessThan(500);
          expect
            .soft(await response.text(), path + query)
            .not.toContain(OUTSIDE_SECRET);
        }
      }
    } finally {
      await rm(outside, { recursive: true, force: true });
    }
  });
});
