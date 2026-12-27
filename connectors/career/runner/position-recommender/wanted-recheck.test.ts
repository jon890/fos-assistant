import { afterEach, expect, test } from "bun:test";
import { readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import type { CareerDatabase } from "../lib/career-store/database.ts";
import {
  cleanupCareerWorkspaces,
  createCareerWorkspace,
} from "../lib/career-store/test-support.ts";
import type { WantedRecheckVerdicts } from "./live-postings/adapters/wanted.ts";
import { recheckStoredWanted } from "./wanted-recheck.ts";

afterEach(cleanupCareerWorkspaces);

const DAY_ONE = new Date("2026-09-17T00:00:00.000Z");
const DAY_ONE_LATER = new Date("2026-09-17T10:00:00.000Z");
const DAY_TWO = new Date("2026-09-17T15:00:00.000Z");

async function insertWanted(
  db: CareerDatabase,
  identity: string,
  seenAt: string,
) {
  await db.executeRaw`
    INSERT INTO positions (
      position_id, source_key, identity_hash, normalized_url, company_key, company_name,
      title, lifecycle, first_seen_at, last_seen_at
    ) VALUES (
      ${crypto.randomUUID()}, 'wanted', ${identity}, ${`https://www.wanted.co.kr/wd/0`},
      'gaon', '가온상점', '백엔드 개발자', 'active', ${seenAt}, ${seenAt}
    )
  `;
}

function writePool(root: string, listedIdentityHashes: string[]): string {
  const poolPath = join(root, "postings.json");
  writeFileSync(
    poolPath,
    `${JSON.stringify({
      sourceDiagnostics: [
        {
          source: "wanted",
          listComplete: false,
          message: "wanted diagnostics: listed=1",
        },
      ],
      wantedListedIdentityHashes: listedIdentityHashes,
    })}\n`,
  );
  return poolPath;
}

async function rows(db: CareerDatabase) {
  return db.queryRaw<
    Array<{
      identity_hash: string;
      lifecycle: string;
      last_seen_at: string;
      detail_asked_at: string | null;
      title: string;
    }>
  >`
    SELECT identity_hash, lifecycle, last_seen_at, detail_asked_at, title
    FROM positions
    ORDER BY identity_hash
  `;
}

test("목록에 없는 공고는 close 면 내리고 active 는 확인 시각만 고친다. 모름과 실패도 물어본 시각은 남긴다", async () => {
  const { root, db } = createCareerWorkspace();
  await insertWanted(db, "wanted:1", "2026-01-01T00:00:01.000Z");
  await insertWanted(db, "wanted:2", "2026-01-01T00:00:02.000Z");
  await insertWanted(db, "wanted:3", "2026-01-01T00:00:03.000Z");
  await insertWanted(db, "wanted:4", "2026-01-01T00:00:04.000Z");
  const poolPath = writePool(root, ["wanted:99"]);
  const called: number[][] = [];
  const counts = await recheckStoredWanted({
    poolPath,
    db,
    now: DAY_ONE,
    recheck: async (pids) => {
      called.push(pids);
      return {
        active: pids.filter((pid) => pid === 1),
        ended: pids.filter((pid) => pid === 2),
        unknown: pids.filter((pid) => pid === 3),
        notFound: [],
        failed: pids.filter((pid) => pid === 4),
        unchecked: [],
      };
    },
  });

  expect(called).toEqual([[1, 2, 3, 4]]);
  expect(counts).toMatchObject({
    attempted: 4,
    active: 1,
    ended: 1,
    unknown: 1,
    notFound: 0,
    failed: 1,
    unchecked: 0,
  });
  const stored = await rows(db);
  const first = stored.find((row) => row.identity_hash === "wanted:1")!;
  const second = stored.find((row) => row.identity_hash === "wanted:2")!;
  const third = stored.find((row) => row.identity_hash === "wanted:3")!;
  const fourth = stored.find((row) => row.identity_hash === "wanted:4")!;
  expect(first.lifecycle).toBe("active");
  expect(first.title).toBe("백엔드 개발자");
  expect(first.last_seen_at).toBe(DAY_ONE.toISOString());
  expect(first.detail_asked_at).toBe(DAY_ONE.toISOString());
  expect(second).toMatchObject({
    lifecycle: "not_seen",
    title: "백엔드 개발자",
    last_seen_at: "2026-01-01T00:00:02.000Z",
    detail_asked_at: DAY_ONE.toISOString(),
  });
  expect(third).toMatchObject({
    lifecycle: "active",
    last_seen_at: "2026-01-01T00:00:03.000Z",
    detail_asked_at: DAY_ONE.toISOString(),
  });
  expect(fourth).toMatchObject({
    lifecycle: "active",
    last_seen_at: "2026-01-01T00:00:04.000Z",
    detail_asked_at: DAY_ONE.toISOString(),
  });
});

test("목록에 있는 공고는 하루 횟수를 쓰지 않고 상세를 다시 부르지 않는다", async () => {
  const { root, db } = createCareerWorkspace();
  await insertWanted(db, "wanted:1", "2026-01-01T00:00:01.000Z");
  await insertWanted(db, "wanted:2", "2026-01-01T00:00:02.000Z");
  await db.executeRaw`
    INSERT INTO position_sources
      (source_key, enabled, detail_recheck_day, detail_recheck_used)
    VALUES ('wanted', 1, '2026-09-17', 40)
  `;
  const poolPath = writePool(root, ["wanted:1", "wanted:2"]);
  let called = false;
  await recheckStoredWanted({
    poolPath,
    db,
    now: DAY_ONE,
    recheck: async () => {
      called = true;
      return emptyVerdicts();
    },
  });

  expect(called).toBe(false);
  const stored = await rows(db);
  expect(stored.every((row) => row.lifecycle === "active")).toBe(true);
  expect(stored.every((row) => row.detail_asked_at === null)).toBe(true);
  const budget = await db.queryRaw<Array<{ used: number }>>`
    SELECT detail_recheck_used AS used FROM position_sources WHERE source_key = 'wanted'
  `;
  expect(budget[0]?.used).toBe(40);
});

test("하루 40건을 지키면 같은 날은 더 부르지 않고 다음 날 나머지를 이어서 본다", async () => {
  const { root, db } = createCareerWorkspace();
  for (let index = 1; index <= 80; index++) {
    await insertWanted(
      db,
      `wanted:${index}`,
      new Date(Date.UTC(2026, 0, 1, 0, index, 0)).toISOString(),
    );
  }
  const poolPath = writePool(root, ["wanted:99"]);
  const called: number[][] = [];
  const recheck = async (pids: number[]): Promise<WantedRecheckVerdicts> => {
    called.push([...pids]);
    return {
      active: pids,
      ended: [],
      unknown: [],
      notFound: [],
      failed: [],
      unchecked: [],
    };
  };

  await recheckStoredWanted({ poolPath, db, now: DAY_ONE, recheck });
  await recheckStoredWanted({ poolPath, db, now: DAY_ONE_LATER, recheck });
  await recheckStoredWanted({ poolPath, db, now: DAY_TWO, recheck });

  expect(called).toHaveLength(2);
  expect(called[0]).toEqual(
    Array.from({ length: 40 }, (_, index) => index + 1),
  );
  expect(called[1]).toEqual(
    Array.from({ length: 40 }, (_, index) => index + 41),
  );
});

test("404 만 40건이면 그 공고는 뒤로 가고 다음 날 남은 활성 공고를 확인한다", async () => {
  const { root, db } = createCareerWorkspace();
  for (let index = 1; index <= 41; index++) {
    await insertWanted(
      db,
      `wanted:${index}`,
      new Date(Date.UTC(2026, 0, 1, 0, index, 0)).toISOString(),
    );
  }
  const poolPath = writePool(root, ["wanted:99"]);
  const called: number[][] = [];
  const recheck = async (pids: number[]): Promise<WantedRecheckVerdicts> => {
    called.push([...pids]);
    return {
      active: pids.filter((pid) => pid === 41),
      ended: [],
      unknown: [],
      notFound: pids.filter((pid) => pid !== 41),
      failed: [],
      unchecked: [],
    };
  };

  const first = await recheckStoredWanted({
    poolPath,
    db,
    now: DAY_ONE,
    recheck,
  });
  const afterFirst = await rows(db);
  const missing = afterFirst.find((row) => row.identity_hash === "wanted:1")!;
  const waiting = afterFirst.find((row) => row.identity_hash === "wanted:41")!;
  expect(missing).toMatchObject({
    lifecycle: "active",
    last_seen_at: new Date(Date.UTC(2026, 0, 1, 0, 1, 0)).toISOString(),
    detail_asked_at: DAY_ONE.toISOString(),
  });
  expect(waiting.detail_asked_at).toBeNull();
  const pool = JSON.parse(readFileSync(poolPath, "utf8")) as {
    sourceDiagnostics: Array<{ message?: string }>;
  };
  expect(pool.sourceDiagnostics[0]?.message).toContain("notFound=40");

  const second = await recheckStoredWanted({
    poolPath,
    db,
    now: DAY_TWO,
    recheck,
  });

  expect(called[0]).toEqual(
    Array.from({ length: 40 }, (_, index) => index + 1),
  );
  expect(called[1]?.[0]).toBe(41);
  expect(first?.notFound).toBe(40);
  expect(second?.active).toBe(1);
  const active = (await rows(db)).find(
    (row) => row.identity_hash === "wanted:41",
  )!;
  expect(active.lifecycle).toBe("active");
  expect(active.last_seen_at).toBe(DAY_TWO.toISOString());
  expect(active.detail_asked_at).toBe(DAY_TWO.toISOString());
});

test("다섯 번 연속 실패한 뒤 묻지 않은 공고의 물어본 시각은 그대로 둔다", async () => {
  const { root, db } = createCareerWorkspace();
  for (let index = 1; index <= 7; index++) {
    await insertWanted(
      db,
      `wanted:${index}`,
      new Date(Date.UTC(2026, 0, 1, 0, 0, index)).toISOString(),
    );
  }
  const poolPath = writePool(root, ["wanted:99"]);
  const counts = await recheckStoredWanted({
    poolPath,
    db,
    now: DAY_ONE,
    recheck: async (pids) => {
      expect(pids).toEqual([1, 2, 3, 4, 5, 6, 7]);
      return {
        active: [],
        ended: [],
        unknown: [],
        notFound: [],
        failed: [1, 2, 3, 4, 5],
        unchecked: [6, 7],
      };
    },
  });

  expect(counts).toMatchObject({ attempted: 5, failed: 5, unchecked: 2 });
  const stored = await rows(db);
  expect(stored.every((row) => row.lifecycle === "active")).toBe(true);
  expect(stored.map((row) => row.last_seen_at)).toEqual(
    Array.from({ length: 7 }, (_, index) =>
      new Date(Date.UTC(2026, 0, 1, 0, 0, index + 1)).toISOString(),
    ),
  );
  expect(stored.slice(0, 5).map((row) => row.detail_asked_at)).toEqual(
    Array.from({ length: 5 }, () => DAY_ONE.toISOString()),
  );
  expect(stored.slice(5).map((row) => row.detail_asked_at)).toEqual([
    null,
    null,
  ]);
  const budget = await db.queryRaw<Array<{ used: number }>>`
    SELECT detail_recheck_used AS used FROM position_sources WHERE source_key = 'wanted'
  `;
  expect(budget[0]?.used).toBe(5);
});

function emptyVerdicts(): WantedRecheckVerdicts {
  return {
    active: [],
    ended: [],
    unknown: [],
    notFound: [],
    failed: [],
    unchecked: [],
  };
}
