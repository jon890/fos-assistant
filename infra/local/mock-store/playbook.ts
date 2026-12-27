// 비서가 읽는 작업 지식의 원문에서 사이트 주소만 모의 가게의 주소로 바꾸고, 끝나면 되돌린다. 요령의 문장은 바꾸지 않는다.
import { existsSync, readFileSync, rmSync, writeFileSync } from "node:fs";

import { HOSTS, type HostRole } from "./screens.ts";

/** 제품의 API 를 한 사용자로 부른다. 거절(4XX)은 `ok` 로 알리고, 답이 없으면 던진다. */
export type Product = (
  method: string,
  route: string,
  body?: unknown,
  timeoutMs?: number,
) => Promise<{ ok: boolean; status: number; body: unknown }>;
/** 가게마다 바꿀 사이트와, 그 원문에 나오는 주소다. 여기 없는 주소(약관)는 그대로 둔다. */
const SITES: Record<string, { site: string; hosts: Record<string, HostRole> }> =
  {
    "naver-shopping": {
      site: "naver-shopping",
      hosts: {
        "www.naver.com": "market",
        "shopping.naver.com": "market",
        "search.shopping.naver.com": "market",
        "smartstore.naver.com": "market",
        "brand.naver.com": "market",
        "orders.pay.naver.com": "order",
        "pay.naver.com": "history",
      },
    },
  };

const ROUTE = "/admin/task-knowledge/playbooks";
const fileRoute = (site: string, path: string) =>
  `${ROUTE}/${site}?path=${encodeURIComponent(path)}`;

type Source = { path: string; content: string; revision: number };
type Swapped = Source & { site: string; swapped: string };

/**
 * 주소만 바꾼다. 여러 주소가 하나로 모이는 `domains` 줄은 겹친 것을 뺀다.
 * 원래는 주문서가 결제 주소의 아래라 함께 찾아졌다. 가게에서는 따로라 그 줄에 더한다.
 */
export function withStoreHosts(content: string, mall: string): string {
  let text = content;
  for (const [host, role] of Object.entries(SITES[mall]!.hosts))
    text = text.replace(
      new RegExp(`(?<![\\w.-])${host.replaceAll(".", "\\.")}(?![\\w-])`, "g"),
      HOSTS[role],
    );
  return text.replace(/^domains: \[(.*)\]$/m, (_line, all: string) => {
    const hosts = new Set([
      ...all.split(",").map((one) => one.trim()),
      ...Object.values(SITES[mall]!.hosts).map((role) => HOSTS[role]),
    ]);
    return `domains: [${[...hosts].join(", ")}]`;
  });
}

async function ask<T>(admin: Product, ...request: Parameters<Product>) {
  const { ok, status, body } = await admin(...request);
  if (!ok) throw new Error(`작업 지식을 읽거나 쓰지 못했다: HTTP ${status}`);
  return body as T;
}

/**
 * 원문을 `saved` 에 먼저 적고 바꾼다. 실행기가 되돌리지 못하고 죽어도 다음 실행이 그 파일로 되돌린다.
 * 결과에 적을 파일마다의 원문 버전을 돌려준다.
 */
export async function swapPlaybook(
  admin: Product,
  mall: string,
  saved: string,
): Promise<Record<string, number>> {
  const known = SITES[mall];
  if (!known) throw new Error(`작업 지식의 사이트를 모르는 가게다: ${mall}`);
  const { site } = known;
  const listed = await ask<{ site: string; paths: string[] }[]>(
    admin,
    "GET",
    ROUTE,
  );
  const paths = listed.find((one) => one.site === site)?.paths;
  if (!paths) throw new Error(`작업 지식에 ${site} 가 없다`);
  const sources: Source[] = [];
  for (const path of paths)
    sources.push(await ask<Source>(admin, "GET", fileRoute(site, path)));
  const changed: Swapped[] = sources
    .map(({ path, content, revision }) => ({
      ...{ site, path, content, revision },
      swapped: withStoreHosts(content, mall),
    }))
    .filter((one) => one.swapped !== one.content);
  writeFileSync(saved, JSON.stringify(changed));
  for (const { path, revision, swapped } of changed)
    await ask(admin, "PATCH", fileRoute(site, path), {
      expectedRevision: revision,
      content: swapped,
    });
  return Object.fromEntries(sources.map((one) => [one.path, one.revision]));
}

/** 바꾼 파일을 원문으로 되돌린다. 그 사이 다른 사람이 고친 파일은 건드리지 않고 알린다. */
export async function restorePlaybook(
  admin: Product,
  saved: string,
): Promise<void> {
  if (!existsSync(saved)) return;
  const edited: string[] = [];
  for (const one of JSON.parse(readFileSync(saved, "utf-8")) as Swapped[]) {
    const route = fileRoute(one.site, one.path);
    const now = await ask<Source>(admin, "GET", route);
    if (now.content === one.swapped)
      await ask(admin, "PATCH", route, {
        expectedRevision: now.revision,
        content: one.content,
      });
    else if (now.content !== one.content) edited.push(one.path);
  }
  if (edited.length > 0)
    throw new Error(
      `돌리는 동안 고쳐진 작업 지식은 되돌리지 않았다: ${edited.join(", ")}. 원문은 ${saved} 에 있다`,
    );
  rmSync(saved);
}
