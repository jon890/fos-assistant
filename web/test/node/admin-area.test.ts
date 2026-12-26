import assert from "node:assert/strict";
import { existsSync } from "node:fs";
import { join } from "node:path";
import test, { type TestContext } from "node:test";
import { createElement, type ComponentType, type ReactElement } from "react";
import radix from "../../node_modules/radix-ui/dist/index.js";
import { renderToStaticMarkup } from "../../node_modules/react-dom/server.js";
import { loadScreenModule } from "./avatar-sheet.ts";

/**
 * 관리자 메뉴의 줄과 탭, 주소마다 여는 화면과 역할의 문을 실제 부품으로 그려 본다(docs/features/admin/admin-area/README.md).
 * 주소의 표는 서버를 띄우지 않고 여기서 모두 보고, 눌러서 옮기는 것과 서랍은 admin-area.spec.ts 가 대표 하나로 본다.
 */

const SRC = join(import.meta.dirname, "../../src");

class Redirected extends Error {
  readonly to: string;
  constructor(to: string) {
    super(`${to} 로 넘긴다`);
    this.to = to;
  }
}

let pathname = "/admin";
let role: string | null = "ADMIN";
let email: string | null = "admin@example.com";
/** 화면이 Control Plane 에 물은 주소다. */
const requested: string[] = [];

/** 화면이 요청에서 읽는 것만 바꾼다. 실제 부품이 갖는 줄, 탭, 제목과 판정은 그대로다. */
const STUBS = {
  "next/navigation": {
    usePathname: () => pathname,
    useRouter: () => ({ push() {}, replace() {}, refresh() {} }),
    useSearchParams: () => new URLSearchParams(),
    redirect: (to: string) => {
      throw new Redirected(to);
    },
    unstable_rethrow: (error: unknown) => {
      if (error instanceof Redirected) throw error;
    },
    notFound: () => {
      throw new Error("없는 화면이다");
    },
  },
  // 화면 전환은 Next.js 가 묶은 React 에만 있다. 메뉴와는 관계가 없어 내용만 그린다.
  "./screen-transition": {
    ScreenTransition: ({ children }: { children?: unknown }) => children,
  },
  "@/auth": { auth: async () => (email === null ? null : { user: { email } }) },
  "@/lib/control-plane": {
    // 사용량의 집계는 읽지 못한 것으로 두어 제목과 안내만 그리게 한다. 나머지는 빈 목록이다.
    // 역할도 `/api/v1/me` 의 답으로만 정해 읽기와 판정은 실제 `lib/me.ts` 가 한다.
    callContract: async (_method: string, path: string) => {
      requested.push(path);
      if (path === "/api/v1/me")
        return role === null
          ? { ok: false, status: 500, message: "읽지 못했어요." }
          : { ok: true, status: 200, data: { id: 1, role } };
      // Control Plane 은 관리자 조회를 MEMBER 에게 403 으로 거절한다.
      if (role === "MEMBER" && path.startsWith("/api/v1/admin/"))
        return { ok: false, status: 403, message: "권한이 없어요." };
      return path.startsWith("/api/v1/usage/") && !path.endsWith("/page")
        ? { ok: false, status: 500, message: "읽지 못했어요." }
        : { ok: true, status: 200, data: [] };
    },
  },
};

type Place = { row: string; tab?: string; path: string };

/** 관리자 기능마다 메뉴에서 여는 자리와 전부터 쓰던 주소, 그 화면의 제목이다. */
const PLACES: readonly (Place & { heading: string })[] = [
  { row: "요약", path: "/admin", heading: "요약" },
  { row: "품질", tab: "막힌 곳", path: "/admin/quality", heading: "막힌 곳" },
  {
    row: "품질",
    tab: "실행 기록",
    path: "/admin/quality/runs",
    heading: "실행 기록",
  },
  {
    row: "품질",
    tab: "문항",
    path: "/admin/quality/questions",
    heading: "문항",
  },
  {
    row: "품질",
    tab: "배포 뒤 확인",
    path: "/admin/quality/deploy-checks",
    heading: "배포 뒤 확인",
  },
  {
    row: "품질",
    tab: "운영 지표",
    path: "/admin/quality/operations",
    heading: "운영 지표",
  },
  { row: "비용", path: "/admin/usage", heading: "사용량과 비용" },
  {
    row: "비서",
    tab: "에이전트",
    path: "/admin/agents",
    heading: "에이전트 등록",
  },
  { row: "비서", tab: "모델", path: "/admin/models", heading: "모델" },
  {
    row: "비서",
    tab: "도구",
    path: "/admin/tools",
    heading: "화면에 보일 도구",
  },
  {
    row: "비서",
    tab: "작업 지식",
    path: "/admin/task-knowledge",
    heading: "작업 지식",
  },
  {
    row: "비서",
    tab: "공통 지침",
    path: "/admin/instructions",
    heading: "공통 지침",
  },
  {
    row: "사용자와 자원",
    tab: "사용자",
    path: "/admin/people",
    heading: "사용자 관리",
  },
  {
    row: "사용자와 자원",
    tab: "브라우저",
    path: "/admin/browsers",
    heading: "브라우저",
  },
  {
    row: "사용자와 자원",
    tab: "파일 공간",
    path: "/admin/workspaces",
    heading: "파일 공간",
  },
  {
    row: "사용자와 자원",
    tab: "외부 서비스 연결",
    path: "/admin/connections",
    heading: "외부 서비스 연결",
  },
  {
    row: "사용자와 자원",
    tab: "서버 비밀값",
    path: "/admin/secrets",
    heading: "서버 비밀값",
  },
];

/** 상세 주소도 목록의 자리가 골라진다. */
const DETAILS: readonly Place[] = [
  { row: "비서", tab: "에이전트", path: "/admin/agents/browser" },
  { row: "비서", tab: "공통 지침", path: "/admin/instructions/base" },
  { row: "비용", path: "/admin/executions/980" },
  { row: "품질", tab: "실행 기록", path: "/admin/quality/runs/1" },
  { row: "품질", tab: "실행 기록", path: "/admin/quality/conversations/1" },
  { row: "품질", tab: "실행 기록", path: "/admin/quality/executions/1" },
  {
    row: "품질",
    tab: "배포 뒤 확인",
    path: "/admin/quality/deploy-checks/executions/1",
  },
];

function signedIn(
  t: TestContext,
  as: { role: string | null; email?: string | null },
) {
  role = as.role;
  email = as.email === undefined ? "admin@example.com" : as.email;
  t.after(() => {
    role = "ADMIN";
    email = "admin@example.com";
  });
}

type Link = { href: string; label: string; current: boolean };

/** 이름이 이것인 메뉴의 링크를 그린 순서대로 읽는다. 메뉴가 없으면 null 이다. */
function links(html: string, name: string): Link[] | null {
  const nav = html
    .split("<nav ")
    .slice(1)
    .find((part) => part.startsWith(`aria-label="${name}"`))
    ?.split("</nav>")[0];
  if (nav === undefined) return null;
  return [...nav.matchAll(/<a ([^>]*)>(.*?)<\/a>/g)].map(([, tag, body]) => ({
    href: /href="([^"]*)"/.exec(tag)![1],
    label: body.replace(/<[^>]*>/g, ""),
    current: tag.includes('aria-current="page"'),
  }));
}

const { AdminShell } = loadScreenModule<{
  AdminShell: ComponentType<{ ready: boolean; children?: unknown }>;
}>(join(SRC, "components/shell/admin-shell.tsx"), STUBS);

function shell(path: string): string {
  pathname = path;
  return renderToStaticMarkup(
    createElement(
      radix.Tooltip.Provider,
      null,
      createElement(AdminShell, { ready: true }),
    ),
  );
}

/** 주소의 page 를 부르고, 그것이 돌려준 서버 부품까지 그린다. */
async function page(path: string): Promise<string> {
  const file = join(SRC, "app", path, "page.tsx");
  assert.ok(existsSync(file), `${path} 의 화면이 없다`);
  const module = loadScreenModule<{
    default: (props: unknown) => ReactElement | Promise<ReactElement>;
  }>(file, STUBS);
  let element = await module.default({
    params: Promise.resolve({}),
    searchParams: Promise.resolve({}),
  });
  while (
    typeof element.type === "function" &&
    element.type.constructor.name === "AsyncFunction"
  )
    element = await (
      element.type as unknown as (props: unknown) => Promise<ReactElement>
    )(element.props);
  return renderToStaticMarkup(element);
}

for (const { row, tab, path } of [...PLACES, ...DETAILS])
  test(`${path} 는 「${row}」 줄${tab ? `과 「${tab}」 탭` : ""} 하나씩만 고른다`, () => {
    const html = shell(path);
    const chosen = (name: string) =>
      links(html, name)
        ?.filter((link) => link.current)
        .map((link) => link.label);
    assert.deepEqual(chosen("관리자 메뉴"), [row]);
    assert.deepEqual(
      chosen(`${row} 탭`),
      tab === undefined ? undefined : [tab],
    );
  });

test("메뉴의 다섯 줄은 첫 화면을, 탭은 전부터 쓰던 주소를 연다", () => {
  const rows = links(shell("/admin"), "관리자 메뉴")!;
  const names = [...new Set(PLACES.map(({ row }) => row))];
  assert.deepEqual(
    rows.map(({ label, href }) => [label, href]),
    names.map((name) => [name, PLACES.find(({ row }) => row === name)!.path]),
  );
  for (const { label, href } of rows)
    assert.deepEqual(
      links(shell(href), `${label} 탭`)?.map((tab) => [tab.label, tab.href]) ??
        [],
      PLACES.filter(({ row, tab }) => row === label && tab).map(
        ({ tab, path }) => [tab, path],
      ),
      label,
    );
});

for (const { path, heading } of PLACES)
  test(`${path} 는 「${heading}」 화면을 연다`, async (t) => {
    signedIn(t, { role: "ADMIN" });
    const headings = [
      ...(await page(path)).matchAll(/<h[1-6][^>]*>(.*?)<\/h[1-6]>/g),
    ].map(([, body]) => body.replace(/<[^>]*>/g, ""));
    assert.ok(headings.includes(heading), `제목: ${headings.join(", ")}`);
  });

for (const { path } of PLACES)
  test(`${path} 는 MEMBER 역할에게 서버에서 읽은 자료를 보이지 않고 홈으로 넘긴다`, async (t) => {
    signedIn(t, { role: "MEMBER" });
    requested.length = 0;
    const to = await page(path).then(
      () => null,
      (error: unknown) => {
        if (error instanceof Redirected) return error.to;
        throw error;
      },
    );
    // 역할을 먼저 확인하거나 Control Plane 의 403 을 받아 홈으로 넘긴다. 넘기지 않는 화면은 서버에서 아무것도 읽지 않는다.
    assert.equal(to, requested.length === 0 ? null : "/");
    assert.deepEqual(
      requested.filter(
        (path) => path !== "/api/v1/me" && !path.startsWith("/api/v1/admin/"),
      ),
      [],
    );
  });

const { default: AdminLayout } = loadScreenModule<{
  default: (props: { children: unknown }) => Promise<unknown>;
}>(join(SRC, "app/admin/layout.tsx"), STUBS);

test("관리자 영역의 문은 ADMIN 역할만 들이고 MEMBER 는 홈으로, 로그인하지 않았으면 로그인 화면으로 넘긴다", async (t) => {
  signedIn(t, { role: "ADMIN" });
  assert.equal(await AdminLayout({ children: "화면" }), "화면");
  signedIn(t, { role: "MEMBER" });
  await assert.rejects(AdminLayout({ children: "화면" }), { to: "/" });
  // 역할을 읽지 못했으면 넘기지도 들이지도 않는다.
  signedIn(t, { role: null });
  assert.notEqual(await AdminLayout({ children: "화면" }), "화면");
  signedIn(t, { role: "ADMIN", email: null });
  await assert.rejects(AdminLayout({ children: "화면" }), { to: "/signin" });
});
