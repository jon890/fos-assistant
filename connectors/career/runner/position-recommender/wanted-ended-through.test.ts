import { afterEach, expect, test } from "bun:test";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { contextVersion } from "../lib/career-store/context.ts";
import {
  cleanupCareerWorkspaces,
  createCareerWorkspace,
} from "../lib/career-store/test-support.ts";
import { PositionStore } from "../lib/career-store/positions/store.ts";
import { collectLivePostings, parseArgs } from "./collect_live_postings.ts";

/**
 * 어댑터가 쓴 후보풀을 그대로 저장한다.
 * 저장 요청에 식별자 문자열을 직접 넣지 않는다.
 */
const UA = "Mozilla/5.0 (fos-assistant position recommender)";
const PREFERENCES = contextVersion("position-preferences", "- 백엔드 플랫폼");
const originalFetch = globalThis.fetch;
const directories: string[] = [];

afterEach(() => {
  globalThis.fetch = originalFetch;
  cleanupCareerWorkspaces();
  for (const directory of directories.splice(0)) {
    rmSync(directory, { recursive: true, force: true });
  }
});

type Pool = {
  collectionRunId: string;
  candidates: Array<{ id: string; identityHash?: string }>;
  sourceDiagnostics: Array<{
    source: string;
    listComplete?: boolean;
    endedIdentityHashes?: string[];
  }>;
};

function listItem(id: number) {
  return {
    id,
    position: "백엔드 개발자",
    company: { name: "가온상점" },
    category_tag: { text: "서버 개발" },
    address: { location: "가상시" },
  };
}

function detail(status: "active" | "close") {
  return {
    job: {
      status,
      position: "백엔드 개발자",
      company: { name: "가온상점" },
      detail: {
        intro: "가상 상점의 주문 서버를 만듭니다.",
        main_tasks: "주문 API를 만듭니다.",
        requirements: "서버 개발 경험",
        preferred_points: "",
      },
      employee_type_tags: [{ title: "정규직" }],
      skill_tags: [],
      category_tags: [{ title: "백엔드" }],
      due_time: "",
    },
  };
}

function installFetch(phase: "yesterday" | "today"): void {
  globalThis.fetch = (async (input: unknown, init?: RequestInit) => {
    const href = String(input);
    if (new Headers(init?.headers).get("User-Agent") !== UA) {
      throw new Error("User-Agent");
    }
    if (href.includes("/api/v4/jobs/")) {
      const id = Number(href.split("/").pop());
      const status = phase === "today" && id === 2 ? "close" : "active";
      return Response.json(detail(status));
    }
    if (!href.includes("navigation/v1/results")) {
      throw new Error(`unexpected ${href}`);
    }
    if (phase === "yesterday") {
      return Response.json({
        data: [listItem(1), listItem(2)],
        links: { next: null },
      });
    }
    return Response.json({
      data: [listItem(2)],
      links: { next: "more" },
    });
  }) as typeof fetch;
}

function readPool(path: string): Pool {
  const raw = readFileSync(path, "utf8");
  expect(raw).not.toContain("wantedEndedIdentityHashes");
  return JSON.parse(raw) as Pool;
}

function identityOf(candidate: { identityHash?: string }): string {
  if (!candidate.identityHash) throw new Error("후보에 식별자가 없다");
  return candidate.identityHash;
}

async function collect(output: string, wantedLimit: string): Promise<Pool> {
  await collectLivePostings(
    parseArgs([
      "--source",
      "wanted",
      "--output",
      output,
      "--max-wanted",
      wantedLimit,
    ]),
    undefined,
    { getExclusions: async () => [] },
  );
  return readPool(output);
}

test("어제 저장한 원티드 공고 둘 가운데 오늘 상세가 close 인 것만 내리고, 목록에 없는 공고는 둔다", async () => {
  const directory = mkdtempSync(join(tmpdir(), "wanted-ended-through-"));
  directories.push(directory);
  const output = join(directory, "pool.json");
  const { db } = createCareerWorkspace();
  const store = new PositionStore(db);

  installFetch("yesterday");
  const yesterday = await collect(output, "20");
  expect(yesterday.candidates).toHaveLength(2);
  expect(yesterday.sourceDiagnostics[0]).toMatchObject({
    source: "wanted",
    listComplete: true,
  });
  expect(yesterday.sourceDiagnostics[0]?.endedIdentityHashes).toBeUndefined();
  const savedIdentities = yesterday.candidates.map(identityOf);
  await store.saveCollection(
    {
      schemaVersion: 2,
      analysisContractVersion: 1,
      candidateContextVersion: PREFERENCES,
      candidateOrder: yesterday.candidates.map((candidate) => candidate.id),
      pool: yesterday,
    },
    `collection:${yesterday.collectionRunId}`,
  );
  const afterYesterday = await db.queryRaw<
    Array<{ identity_hash: string; lifecycle: string }>
  >`SELECT identity_hash, lifecycle FROM positions ORDER BY identity_hash`;
  expect(afterYesterday).toEqual(
    [...savedIdentities].sort().map((identity_hash) => ({
      identity_hash,
      lifecycle: "active",
    })),
  );

  await new Promise((resolve) => setTimeout(resolve, 5));
  installFetch("today");
  const today = await collect(output, "1");
  expect(today.collectionRunId).not.toBe(yesterday.collectionRunId);
  expect(today.sourceDiagnostics[0]).toMatchObject({
    source: "wanted",
    listComplete: false,
  });
  const ended = today.sourceDiagnostics[0]?.endedIdentityHashes;
  expect(ended).toHaveLength(1);
  const endedHash = ended?.[0];
  if (!endedHash) throw new Error("끝난 공고 식별자가 없다");
  expect(savedIdentities).toContain(endedHash);
  const stayed = savedIdentities.filter((hash) => hash !== endedHash);
  expect(stayed).toHaveLength(1);
  const todayIdentities = today.candidates.map(identityOf);
  expect(todayIdentities).not.toContain(endedHash);
  expect(todayIdentities).not.toContain(stayed[0]);
  await store.saveCollection(
    {
      schemaVersion: 2,
      analysisContractVersion: 1,
      candidateContextVersion: PREFERENCES,
      candidateOrder: today.candidates.map((candidate) => candidate.id),
      pool: today,
    },
    `collection:${today.collectionRunId}`,
  );

  const rows = await db.queryRaw<
    Array<{ identity_hash: string; lifecycle: string }>
  >`SELECT identity_hash, lifecycle FROM positions ORDER BY identity_hash`;
  expect(rows).toEqual(
    [...savedIdentities].sort().map((identity_hash) => ({
      identity_hash,
      lifecycle: identity_hash === endedHash ? "not_seen" : "active",
    })),
  );
});
