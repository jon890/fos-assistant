// 작업 지식의 주소를 가게로 바꾸고 되돌리는 것을 제품 대신 버전이 있는 대역으로 본다.
import "../shared/test-slot.ts";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";

import { readData } from "./data.ts";
import { Knowledge, toStore } from "./knowledge.ts";
import type { Product } from "./product.ts";

const PLAYBOOKS = `${import.meta.dirname}/../../../playbook`;
const ROOT = `${PLAYBOOKS}/naver-shopping`;
const ALL = readData().data.malls;
const MALLS = ALL.filter((one) => one.id === "naver-shopping");

type Version = { revision: number; content: string };

/** 제품처럼 확인한 버전이 지금과 같을 때만 저장하고, 앞의 원문을 이력에 남긴다. `refuse` 가 참인 요청은 거절한다. */
function library(
  refuse: (method: string, path: string) => boolean = () => false,
) {
  const files = new Map<string, Version[]>();
  /** 관리자가 지운 파일의 열쇠다. */
  const deleted = new Set<string>();
  const admin: Product = async (method, route, sent) => {
    const url = new URL(route, "http://api");
    const path = url.searchParams.get("path")!;
    const site = /playbooks\/([\w-]+)/.exec(url.pathname)![1]!;
    // 네이버의 것은 파일 이름만으로, 다른 가게의 것은 사이트를 붙여 담는다
    const key = site === "naver-shopping" ? path : `${site}/${path}`;
    if (deleted.has(key)) return { ok: false, status: 404, body: undefined };
    if (!files.has(key))
      files.set(key, [
        {
          revision: 4,
          content: readFileSync(`${PLAYBOOKS}/${site}/${path}`, "utf-8"),
        },
      ]);
    const versions = files.get(key)!;
    const now = versions.at(-1)!;
    if (method === "GET")
      return {
        ...{ ok: true, status: 200 },
        body: { ...now, revisions: versions.slice(0, -1).toReversed() },
      };
    const { expectedRevision, content, restoreRevision } = sent as {
      expectedRevision: number;
      content?: string;
      restoreRevision?: number;
    };
    if (refuse(method, path) || expectedRevision !== now.revision)
      return { ok: false, status: 409, body: undefined };
    const restored = versions.find((one) => one.revision === restoreRevision);
    versions.push({
      revision: now.revision + 1,
      content: content ?? restored!.content,
    });
    return { ok: true, status: 200, body: undefined };
  };
  const text = (path: string) => files.get(path)!.at(-1)!.content;
  return { admin, files, text, deleted };
}

const MAIN = "PLAYBOOK.md";
const FLOW = "references/flow.md";
const original = (path: string) => readFileSync(`${ROOT}/${path}`, "utf-8");

test("사이트 주소만 가게의 주소로 바뀌고 요령의 문장과 약관의 출처는 그대로다", () => {
  const text = toStore(original(MAIN));
  assert.match(
    text,
    /^domains: \[market\.example\.com, login\.example\.com, order\.example\.com, pay\.example\.com\]$/m,
  );
  assert.match(text, /https:\/\/pay\.example\.com\/pc\/history/);
  assert.match(text, /https:\/\/policy\.naver\.com\//);
  const bare = (value: string) =>
    value
      .replace(/^domains: .*$/m, "")
      .replace(/(?:[\w-]+\.)+(?:naver|example)\.com/g, "");
  assert.equal(bare(text), bare(original(MAIN)));
  assert.match(toStore(original(FLOW)), /`order\.example\.com` 의/);
});

test("영화관의 작업 지식은 극장별 예매의 경로를 그대로 두고 주소만 바꾼다", () => {
  const read = (path: string) =>
    toStore(readFileSync(`${ROOT}/../cgv-co-kr/${path}`, "utf-8"));
  assert.match(read(MAIN), /^domains: \[market\.example\.com/m);
  assert.match(
    read("references/access.md"),
    /https:\/\/market\.example\.com\/cnm\/movieBook\/cinema/,
  );
});

test("가게마다의 작업 지식에 대신할 곳을 모르는 주소가 없다", () => {
  // 영화관처럼 가게의 이름과 근거로 든 작업 지식의 이름이 다를 수 있다
  const sources = ALL.flatMap(({ screens }) =>
    screens.flatMap((one) => one.sources),
  );
  const sites = new Set(sources.map(({ section }) => section.split("#")[0]!));
  for (const id of sites)
    for (const path of [
      MAIN,
      ...["access", "flow", "blocks", "handoff"].map(
        (one) => `references/${one}.md`,
      ),
    ])
      toStore(readFileSync(`${PLAYBOOKS}/${id}/${path}`, "utf-8"));
});

test("대신할 곳을 모르는 주소가 있으면 바꾸지 않고 알린다", () => {
  assert.throws(
    () => toStore("https://new.naver.com/ 를 연다"),
    /new\.naver\.com 를 대신할/,
  );
});

test("주소가 있는 파일만 바꾸고 원문의 버전을 알린 뒤, 끝나면 원문으로 되돌린다", async () => {
  const { admin, files, text } = library();
  const knowledge = new Knowledge(admin, MALLS);
  await knowledge.swap();
  assert.deepEqual(knowledge.versions, {
    [`naver-shopping/${MAIN}`]: 4,
    [`naver-shopping/${FLOW}`]: 4,
  });
  assert.equal(text(MAIN), toStore(original(MAIN)));
  await knowledge.restore();
  for (const path of files.keys()) assert.equal(text(path), original(path));
});

test("앞 실행이 되돌리지 못한 것은 이력의 원문으로 되돌린다", async () => {
  const { admin, text } = library();
  await new Knowledge(admin, MALLS).swap();
  const next = new Knowledge(admin, MALLS);
  await next.swap();
  assert.equal(next.versions[`naver-shopping/${MAIN}`], 4);
  await next.restore();
  assert.equal(text(MAIN), original(MAIN));
});

test("앞 실행이 다른 가게에 남긴 주소는 시작할 때 원문으로 되돌린다", async () => {
  const coupang = ALL.filter((one) => one.id === "coupang");
  const rest = ALL.filter((one) => one.id !== "naver-shopping");
  const { admin, text } = library();
  await new Knowledge(admin, coupang).swap();
  const source = readFileSync(`${PLAYBOOKS}/coupang/${MAIN}`, "utf-8");
  assert.notEqual(text(`coupang/${MAIN}`), source);

  const next = new Knowledge(admin, MALLS, rest);
  await next.swap();
  assert.equal(text(`coupang/${MAIN}`), source);
  assert.deepEqual(Object.keys(next.versions), [
    `naver-shopping/${MAIN}`,
    `naver-shopping/${FLOW}`,
  ]);
  await next.restore();
  assert.equal(text(MAIN), original(MAIN));
});

test("돌리지 않는 가게의 요령이 지워졌거나 모르는 주소가 있어도 돈다", async () => {
  const rest = ALL.filter((one) => one.id !== "naver-shopping");
  const { admin, files, text, deleted } = library();
  const unknown = "https://new.coupang.com/ 을 연다";
  files.set(`coupang/${MAIN}`, [{ revision: 4, content: unknown }]);
  deleted.add(`oliveyoung/${MAIN}`);

  const knowledge = new Knowledge(admin, MALLS, rest);
  await knowledge.swap();
  assert.equal(text(`coupang/${MAIN}`), unknown);
  assert.notEqual(text(MAIN), original(MAIN));
  await knowledge.restore();
  assert.equal(text(MAIN), original(MAIN));
});

test("앞 실행이 바꾼 글을 사람이 고쳤으면 덮지 않고 알린다. 실제 주소로 고치면 그 글로 돈다", async () => {
  const { admin, files, text } = library();
  await new Knowledge(admin, MALLS).swap();
  const edited = `${text(MAIN)}\n사람이 더한 요령`;
  files.get(MAIN)!.push({ revision: 9, content: edited });
  await assert.rejects(
    new Knowledge(admin, MALLS).swap(),
    /PLAYBOOK\.md 에 모의 가게의 주소가 남았는데/,
  );
  assert.equal(text(MAIN), edited);

  const fixed = `${original(MAIN)}\n사람이 더한 요령`;
  files.get(MAIN)!.push({ revision: 10, content: fixed });
  const next = new Knowledge(admin, MALLS);
  await next.swap();
  await next.restore();
  assert.equal(text(MAIN), fixed);
});

test("바꾸다가 실패해도 이미 바꾼 파일을 되돌린다", async () => {
  const { admin, text } = library((_method, path) => path === FLOW);
  const knowledge = new Knowledge(admin, MALLS);
  await assert.rejects(knowledge.swap(), /flow\.md 을 저장하지 못했다/);
  assert.notEqual(text(MAIN), original(MAIN));
  await knowledge.restore();
  assert.equal(text(MAIN), original(MAIN));
});

test("하나를 되돌리지 못하거나 도는 동안 누가 고쳤으면 나머지를 되돌리고 알린다", async () => {
  const { admin, files, text } = library(
    (method, path) => method === "POST" && path === MAIN,
  );
  const knowledge = new Knowledge(admin, MALLS);
  await knowledge.swap();
  await assert.rejects(knowledge.restore(), /PLAYBOOK\.md 을 저장하지 못했다/);
  assert.equal(text(FLOW), original(FLOW));

  const other = new Knowledge(library().admin, MALLS);
  await other.swap();
  files.get(MAIN)!.push({ revision: 9, content: "사람이 고친 글" });
  await assert.rejects(knowledge.restore(), /누가 고쳐 덮지 않았다/);
  assert.equal(text(MAIN), "사람이 고친 글");
});
