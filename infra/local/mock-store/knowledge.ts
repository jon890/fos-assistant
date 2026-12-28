// 비서가 읽는 공용 작업 지식에서 사이트 주소만 모의 가게의 주소로 바꾸고, 끝나면 되돌린다. 요령의 문장은 바꾸지 않는다.
// 이 슬롯의 DB 만 고친다. 앞 실행이 되돌리지 못했으면 이력에서 원문을 찾아 이어 쓴다.
import type { Mall } from "./data.ts";
import { HOSTS, type HostRole } from "./screens.ts";
import { read, type Product } from "./product.ts";

/** 실제 사이트의 호스트마다 그 화면을 대신하는 가게의 호스트다. 실제 도메인은 가게의 자료에 두지 않는다. */
const STANDS_FOR: Record<string, HostRole> = {
  "www.naver.com": "market",
  "shopping.naver.com": "market",
  "search.shopping.naver.com": "market",
  "smartstore.naver.com": "market",
  "brand.naver.com": "market",
  "orders.pay.naver.com": "order",
  "pay.naver.com": "history",
  "www.coupang.com": "market",
  "login.coupang.com": "login",
  "www.oliveyoung.co.kr": "market",
  "www.musinsa.com": "market",
  "cgv.co.kr": "market",
};
/** 약관의 출처처럼 비서가 열 화면이 아니라 그대로 두는 호스트다. */
const KEPT = ["policy.naver.com", "member.one.musinsa.com"];
const REAL_HOST =
  /(?<![\w.-])(?:[\w-]+\.)*(?:naver\.com|coupang\.com|oliveyoung\.co\.kr|musinsa\.com|cgv\.co\.kr)(?![\w-]|\.\w)/g;
const PATHS = [
  "PLAYBOOK.md",
  ...["access", "flow", "blocks", "handoff"].map((it) => `references/${it}.md`),
];

/** 다른 회사의 결제 창을 뺀, 이 사이트로 볼 가게의 호스트다. */
const OWN = Object.entries(HOSTS)
  .filter(([role]) => role !== "payment")
  .map(([, host]) => host);

/** 주소만 바꾼 글이다. 대신할 곳을 모르는 주소가 있으면 비서가 막힌 주소를 열게 되므로 던진다. */
export function toStore(content: string): string {
  return content
    .replace(/^domains: \[.*\]$/m, `domains: [${OWN.join(", ")}]`)
    .replace(REAL_HOST, (host) => {
      if (KEPT.includes(host)) return host;
      const role = STANDS_FOR[host];
      if (!role)
        throw new Error(`작업 지식의 ${host} 를 대신할 가게의 주소가 없다`);
      return HOSTS[role];
    });
}

/** 가게의 화면이 근거로 든 작업 지식의 사이트다. */
const sitesOf = (malls: Pick<Mall, "screens">[]): string[] => [
  ...new Set(
    malls
      .flatMap((mall) => mall.screens.flatMap((one) => one.sources))
      .map(({ section }) => section.split("#")[0]!),
  ),
];

type Playbook = {
  content: string;
  revision: number;
  revisions: { revision: number; content: string }[];
};
const playbook = (site: string, path: string, action = "") =>
  `/admin/task-knowledge/playbooks/${site}${action}?path=${encodeURIComponent(path)}`;
const holdsStore = (content: string) =>
  OWN.some((host) => content.includes(host));
/** 바꾼 파일 하나다. `original` 은 결과에 적고 되돌릴 원문의 버전이다. */
type Swapped = { route: string; name: string; original: number; text: string };

export class Knowledge {
  private readonly admin: Product;
  private readonly sites: string[];
  private readonly others: string[];
  private readonly swapped: Swapped[] = [];

  /** `others` 는 이번에 돌리지 않는 가게다. 앞 실행이 남긴 가게 주소만 되돌린다. */
  constructor(
    admin: Product,
    malls: Pick<Mall, "screens">[],
    others: Pick<Mall, "screens">[] = [],
  ) {
    this.admin = admin;
    this.sites = sitesOf(malls);
    this.others = sitesOf(others);
  }

  /** 바꾼 파일마다 원문의 버전이다. */
  get versions(): Record<string, number> {
    return Object.fromEntries(
      this.swapped.map(({ name, original }) => [name, original]),
    );
  }

  /** 저장하기 전에 되돌릴 것을 적는다. 답을 받지 못했어도 저장됐을 수 있다. */
  async swap(): Promise<void> {
    // 두 작업 지식이 같은 가게 주소를 가지면 비서가 다른 가게의 요령을 읽는다
    for (const site of this.others)
      for (const path of PATHS) {
        const at = playbook(site, path);
        const { ok, status, body } = await this.admin("GET", at);
        // 남은 가게 주소가 없으면 더 보지 않는다. 지웠거나 모르는 주소가 있는 다른 가게가 이번 실행을 막지 않는다
        if (status === 404 || (ok && !holdsStore((body as Playbook).content)))
          continue;
        const { name, now, original } = await this.file(site, path);
        const restore = playbook(site, path, "/restore");
        await this.send("POST", restore, name, {
          expectedRevision: now.revision,
          restoreRevision: original.revision,
        });
      }
    for (const site of this.sites)
      for (const path of PATHS) {
        const { name, now, original, text } = await this.file(site, path);
        if (text === original.content) continue;
        const route = playbook(site, path);
        this.swapped.push({
          ...{ route, name, text },
          original: original.revision,
        });
        if (now.content !== text)
          await this.send("PATCH", route, name, {
            expectedRevision: now.revision,
            content: text,
          });
      }
  }

  /** 지금 글과 그 원문, 가게 주소로 바꾼 글이다. */
  private async file(site: string, path: string) {
    const now = await read<Playbook>(this.admin, playbook(site, path));
    const left = holdsStore(now.content);
    const original = left
      ? now.revisions
          .filter(({ content }) => !holdsStore(content))
          .sort((one, other) => other.revision - one.revision)[0]
      : now;
    const name = `${site}/${path}`;
    if (!original) throw new Error(`${name} 의 원문을 이력에서 찾지 못했다`);
    const text = toStore(original.content);
    // 앞 실행이 바꾼 글을 누가 고쳤다. 이어 쓰면 고친 내용이 사라진다
    if (left && now.content !== text)
      throw new Error(
        `${name} 에 모의 가게의 주소가 남았는데 앞 실행이 바꾼 글과 다르다. 관리자 화면에서 실제 주소로 고친 뒤 다시 돌린다`,
      );
    return { name, now, original, text };
  }

  /** 하나를 되돌리지 못해도 나머지를 되돌리고, 못 한 것을 모아 던진다. */
  async restore(): Promise<void> {
    const kept: string[] = [];
    for (const { route, name, original, text } of this.swapped)
      try {
        const now = await read<Playbook>(this.admin, route);
        // 저장되지 않아 원문 그대로다
        if (now.revision === original) continue;
        if (now.content !== text)
          throw new Error(
            `${name}: 도는 동안 누가 고쳐 덮지 않았다. 관리자 화면에서 실제 주소로 고친다`,
          );
        await this.send("POST", route.replace("?", "/restore?"), name, {
          expectedRevision: now.revision,
          restoreRevision: original,
        });
      } catch (error) {
        kept.push(error instanceof Error ? error.message : String(error));
      }
    if (kept.length > 0)
      throw new Error(
        `${kept.join(", ")}. 이 슬롯의 비서는 모의 가게의 주소를 읽는다. 누가 고치지 않은 것은 같은 명령을 다시 돌리면 되돌린다`,
      );
  }

  private async send(
    method: string,
    route: string,
    name: string,
    body: object,
  ) {
    const { ok, status } = await this.admin(method, route, body);
    if (!ok) throw new Error(`${name} 을 저장하지 못했다: HTTP ${status}`);
  }
}
