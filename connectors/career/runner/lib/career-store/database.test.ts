import { afterEach, describe, expect, test } from "bun:test";
import { Database } from "bun:sqlite";
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import {
  careerStorePath,
  closeCareerStores,
  openCareerStore,
  resolveCareerStoreRoot,
} from "./database.ts";
import { SCHEMA_STEPS } from "./ddl.ts";
import { CareerStoreError } from "./errors.ts";

const roots: string[] = [];
function workspace(): string {
  const root = mkdtempSync(join(tmpdir(), "career-store-test-"));
  roots.push(root);
  return root;
}

/** 지정한 단계까지 적용한 옛 파일을 만든다. 버전은 그 단계 번호다. */
function applySchema(db: Database, version: number): void {
  for (let step = 0; step < version; step += 1) db.exec(SCHEMA_STEPS[step]!);
  db.exec(`PRAGMA user_version = ${version}`);
}

/**
 * 3단계 표에 분석을 넣는다.
 * 판 버전마다 유일하므로 줄마다 다른 판 버전을 쓴다.
 */
function insertLegacyAnalyses(db: Database, count: number): void {
  for (let index = 1; index <= count; index += 1) {
    db.exec(`
      INSERT INTO position_analyses (
        analysis_id, position_id, position_version_id, candidate_context_version,
        contract_version, created_by_analysis_run_id, analyzed_at, valid_until,
        company_tier_at_analysis, decision, fit_score, role_fit, scope_upside,
        company_opportunity, constraints_score, reason, details_json, next_actions_json
      ) VALUES (
        'an-${index}', 'pos-1', 'ver-${index}', 'position-preferences:sha256:abc',
        1, 'run-1', '2026-01-0${index}T00:00:00.000Z', '2026-02-01',
        2, 'recommend', ${80 - index}, 1, 2, 3, 4, '이유 ${index}', '[]', '[]'
      )
    `);
  }
}

function columnNames(
  store: { all: (sql: string) => unknown[] },
  table: string,
): string[] {
  return (
    store.all(`PRAGMA table_info(${table})`) as Array<{ name: string }>
  ).map((column) => column.name);
}

afterEach(() => {
  closeCareerStores();
  for (const root of roots.splice(0))
    rmSync(root, { recursive: true, force: true });
});

describe("커리어 데이터 파일", () => {
  test("작업 폴더 루트는 환경값이 있으면 그 경로, 없으면 /workspace/career 다", () => {
    expect(
      resolveCareerStoreRoot({ CAREER_WORKSPACE_ROOT: " /tmp/career " }),
    ).toBe("/tmp/career");
    expect(resolveCareerStoreRoot({})).toBe("/workspace/career");
  });

  test("파일이 없으면 빈 상태로 만들고, 다시 열어도 데이터가 남는다", () => {
    const root = workspace();
    const first = openCareerStore({ CAREER_WORKSPACE_ROOT: root });
    expect(existsSync(careerStorePath(root))).toBe(true);
    expect(
      first.get(
        "SELECT history_version FROM study_recommendation_control WHERE singleton_id = 1",
      ),
    ).toEqual({ history_version: 0 });
    first.run(
      "INSERT INTO position_sources (source_key, enabled) VALUES (?, ?)",
      ["wanted", true],
    );
    closeCareerStores();

    const second = openCareerStore({ CAREER_WORKSPACE_ROOT: root });
    expect(
      second.all("SELECT source_key, enabled FROM position_sources"),
    ).toEqual([{ source_key: "wanted", enabled: 1 }]);
    expect(second.get("PRAGMA user_version")).toEqual({
      user_version: SCHEMA_STEPS.length,
    });
  });

  test("1단계 실행기가 만든 파일을 열면 면접 테이블만 더하고 있던 데이터는 그대로 둔다", () => {
    const root = workspace();
    mkdirSync(join(root, "state"), { recursive: true });
    const old = new Database(careerStorePath(root), { create: true });
    old.exec(SCHEMA_STEPS[0]!);
    old.exec("PRAGMA user_version = 1");
    old.exec(
      "INSERT INTO position_sources (source_key, enabled) VALUES ('wanted', 1)",
    );
    old.close();

    const store = openCareerStore({ CAREER_WORKSPACE_ROOT: root });
    expect(store.get("PRAGMA user_version")).toEqual({
      user_version: SCHEMA_STEPS.length,
    });
    expect(store.all("SELECT source_key FROM position_sources")).toEqual([
      { source_key: "wanted" },
    ]);
    expect(store.all("SELECT topic FROM interview_topic_progress")).toEqual([]);
  });

  test("2단계 실행기가 만든 파일을 열면 기본 면접 출처를 넣고 공부 출처는 그대로 둔다", () => {
    const root = workspace();
    mkdirSync(join(root, "state"), { recursive: true });
    const old = new Database(careerStorePath(root), { create: true });
    old.exec(SCHEMA_STEPS[0]!);
    old.exec(SCHEMA_STEPS[1]!);
    old.exec("PRAGMA user_version = 2");
    old.exec(
      `INSERT INTO study_sources (source_key, title, category, adapter, url, enabled, version, created_at, updated_at)
       VALUES ('naver-d2', '공부 출처', 'techBlog', 'page', 'https://d2.naver.com/home', 0, 3, '', '')`,
    );
    old.close();

    const store = openCareerStore({ CAREER_WORKSPACE_ROOT: root });
    expect(
      store.get(
        "SELECT enabled, version FROM study_sources WHERE source_key = 'naver-d2'",
      ),
    ).toEqual({ enabled: 0, version: 3 });
    expect(
      store.get(
        "SELECT enabled FROM interview_sources WHERE source_key = 'naver-d2'",
      ),
    ).toEqual({ enabled: 1 });
  });

  test("3단계까지 만든 파일의 분석 줄 수와 내용은 그대로이고 같은 공고 판에 줄을 더 넣을 수 있다", () => {
    const root = workspace();
    mkdirSync(join(root, "state"), { recursive: true });
    const old = new Database(careerStorePath(root), { create: true });
    old.exec(SCHEMA_STEPS[0]!);
    old.exec(SCHEMA_STEPS[1]!);
    old.exec(SCHEMA_STEPS[2]!);
    old.exec("PRAGMA user_version = 3");
    old.exec(`
      INSERT INTO position_analyses (
        analysis_id, position_id, position_version_id, candidate_context_version,
        contract_version, created_by_analysis_run_id, analyzed_at, valid_until,
        company_tier_at_analysis, decision, fit_score, role_fit, scope_upside,
        company_opportunity, constraints_score, reason, details_json, next_actions_json
      ) VALUES (
        'an-1', 'pos-1', 'ver-1', 'position-preferences:sha256:abc',
        1, 'run-1', '2026-01-01T00:00:00.000Z', '2026-02-01',
        2, 'recommend', 80, 1, 2, 3, 4, '이유', '[]', '[]'
      )
    `);
    old.close();

    const store = openCareerStore({ CAREER_WORKSPACE_ROOT: root });
    expect(store.get("PRAGMA user_version")).toEqual({
      user_version: SCHEMA_STEPS.length,
    });
    expect(
      store.get(
        `SELECT analysis_id, reason, valid_until, analyzed_model, analyzed_model_tier
         FROM position_analyses WHERE analysis_id = 'an-1'`,
      ),
    ).toEqual({
      analysis_id: "an-1",
      reason: "이유",
      valid_until: "2026-02-01",
      analyzed_model: null,
      analyzed_model_tier: null,
    });
    store.run(
      `INSERT INTO position_analyses (
         analysis_id, position_id, position_version_id, candidate_context_version,
         contract_version, analyzed_at, valid_until, company_tier_at_analysis, decision,
         fit_score, role_fit, scope_upside, company_opportunity, constraints_score,
         reason, details_json, next_actions_json, analyzed_model, analyzed_model_tier
       ) VALUES (
         'an-2', 'pos-1', 'ver-1', 'position-preferences:sha256:abc',
         1, '2026-03-01T00:00:00.000Z', NULL, 2, 'hold',
         10, 1, 1, 1, 1, '나중 이유', '[]', '[]', '기록 없음', NULL
       )`,
    );
    expect(
      store.get("SELECT COUNT(*) AS n FROM position_analyses"),
    ).toEqual({ n: 2 });
    expect(
      store.get(
        "SELECT reason FROM position_analyses WHERE analysis_id = 'an-1'",
      ),
    ).toEqual({ reason: "이유" });
  });

  test("3단계까지 적용된 파일을 열면 재확인 칸 셋이 생기고 저장해 둔 공고는 남는다", () => {
    const root = workspace();
    mkdirSync(join(root, "state"), { recursive: true });
    const old = new Database(careerStorePath(root), { create: true });
    old.exec(SCHEMA_STEPS[0]!);
    old.exec(SCHEMA_STEPS[1]!);
    old.exec(SCHEMA_STEPS[2]!);
    old.exec("PRAGMA user_version = 3");
    old.exec(
      "INSERT INTO position_sources (source_key, enabled) VALUES ('wanted', 1)",
    );
    old.exec(
      `INSERT INTO positions (
         position_id, source_key, identity_hash, normalized_url, company_key,
         company_name, title, lifecycle, first_seen_at, last_seen_at
       ) VALUES (
         'p1', 'wanted', 'wanted:1', 'https://example.test/1', 'gaon',
         '가온상점', '백엔드 개발자', 'active',
         '2026-09-16T00:00:00.000Z', '2026-09-16T00:00:00.000Z'
       )`,
    );
    old.close();

    const store = openCareerStore({ CAREER_WORKSPACE_ROOT: root });
    expect(store.get("PRAGMA user_version")).toEqual({
      user_version: SCHEMA_STEPS.length,
    });
    expect(
      store.get(
        "SELECT source_key, detail_recheck_day, detail_recheck_used FROM position_sources",
      ),
    ).toEqual({
      source_key: "wanted",
      detail_recheck_day: null,
      detail_recheck_used: 0,
    });
    expect(
      store.get(
        "SELECT identity_hash, lifecycle, last_seen_at, detail_asked_at FROM positions",
      ),
    ).toEqual({
      identity_hash: "wanted:1",
      lifecycle: "active",
      last_seen_at: "2026-09-16T00:00:00.000Z",
      detail_asked_at: null,
    });
  });

  test("4단계까지 적용된 파일은 분석 줄 수를 유지한 채 5단계만 적용한다", () => {
    const root = workspace();
    mkdirSync(join(root, "state"), { recursive: true });
    const old = new Database(careerStorePath(root), { create: true });
    applySchema(old, 4);
    insertLegacyAnalyses(old, 3);
    old.close();

    const store = openCareerStore({ CAREER_WORKSPACE_ROOT: root });
    expect(store.get("PRAGMA user_version")).toEqual({ user_version: 5 });
    expect(store.get("SELECT COUNT(*) AS n FROM position_analyses")).toEqual({
      n: 3,
    });
    expect(
      store.all(
        `SELECT analysis_id, reason, valid_until, analyzed_model, analyzed_model_tier
         FROM position_analyses ORDER BY analysis_id`,
      ),
    ).toEqual([
      {
        analysis_id: "an-1",
        reason: "이유 1",
        valid_until: "2026-02-01",
        analyzed_model: null,
        analyzed_model_tier: null,
      },
      {
        analysis_id: "an-2",
        reason: "이유 2",
        valid_until: "2026-02-01",
        analyzed_model: null,
        analyzed_model_tier: null,
      },
      {
        analysis_id: "an-3",
        reason: "이유 3",
        valid_until: "2026-02-01",
        analyzed_model: null,
        analyzed_model_tier: null,
      },
    ]);
    expect(columnNames(store, "position_sources")).toEqual(
      expect.arrayContaining(["detail_recheck_day", "detail_recheck_used"]),
    );
    expect(columnNames(store, "positions")).toContain("detail_asked_at");
  });

  test("3단계 파일은 4단계와 5단계를 이어서 적용하고 분석 줄 수는 같다", () => {
    const root = workspace();
    mkdirSync(join(root, "state"), { recursive: true });
    const old = new Database(careerStorePath(root), { create: true });
    applySchema(old, 3);
    insertLegacyAnalyses(old, 3);
    old.close();

    const store = openCareerStore({ CAREER_WORKSPACE_ROOT: root });
    expect(store.get("PRAGMA user_version")).toEqual({ user_version: 5 });
    expect(store.get("SELECT COUNT(*) AS n FROM position_analyses")).toEqual({
      n: 3,
    });
    expect(columnNames(store, "position_sources")).toEqual(
      expect.arrayContaining(["detail_recheck_day", "detail_recheck_used"]),
    );
    expect(columnNames(store, "positions")).toContain("detail_asked_at");
    expect(columnNames(store, "position_analyses")).toEqual(
      expect.arrayContaining(["analyzed_model", "analyzed_model_tier"]),
    );
    expect(columnNames(store, "position_analysis_runs")).toEqual(
      expect.arrayContaining(["analyzed_model", "analyzed_model_tier"]),
    );
    expect(columnNames(store, "position_recommendation_runs")).toEqual(
      expect.arrayContaining(["previous_basis_json", "save_nudge_shown"]),
    );
    expect(columnNames(store, "position_collection_runs")).toContain(
      "relook_json",
    );
  });

  test("분석을 옮기다 중간에 실패하면 한 트랜잭션이라 옛 표와 줄 수가 남는다", () => {
    const root = workspace();
    mkdirSync(join(root, "state"), { recursive: true });
    const old = new Database(careerStorePath(root), { create: true });
    applySchema(old, 4);
    insertLegacyAnalyses(old, 2);
    old.exec(
      "ALTER TABLE position_analysis_runs ADD COLUMN analyzed_model TEXT",
    );
    old.close();

    expect(() => openCareerStore({ CAREER_WORKSPACE_ROOT: root })).toThrow(
      expect.objectContaining({ code: "CAREER_STORE_CORRUPT" }),
    );

    const after = new Database(careerStorePath(root));
    try {
      expect(after.query("PRAGMA user_version").get()).toEqual({
        user_version: 4,
      });
      expect(
        after
          .query(
            "SELECT name FROM sqlite_master WHERE type = 'table' AND name LIKE 'position_analyses%'",
          )
          .all(),
      ).toEqual([{ name: "position_analyses" }]);
      expect(
        after.query("SELECT COUNT(*) AS n FROM position_analyses").get(),
      ).toEqual({ n: 2 });
      expect(
        after
          .query(
            "SELECT analysis_id, reason FROM position_analyses ORDER BY analysis_id",
          )
          .all(),
      ).toEqual([
        { analysis_id: "an-1", reason: "이유 1" },
        { analysis_id: "an-2", reason: "이유 2" },
      ]);
      const names = (
        after.query("PRAGMA table_info(position_analyses)").all() as Array<{
          name: string;
        }>
      ).map((column) => column.name);
      expect(names).not.toContain("analyzed_model");
      expect(
        (
          after.query("PRAGMA table_info(position_sources)").all() as Array<{
            name: string;
          }>
        ).map((column) => column.name),
      ).toEqual(
        expect.arrayContaining(["detail_recheck_day", "detail_recheck_used"]),
      );
    } finally {
      after.close();
    }
  });

  test("깨진 파일은 덮어쓰지 않고 CAREER_STORE_CORRUPT 로 끝낸다", () => {
    const root = workspace();
    mkdirSync(join(root, "state"), { recursive: true });
    const garbage = "이 파일은 SQLite 가 아니다\n".repeat(200);
    writeFileSync(careerStorePath(root), garbage);

    let thrown: unknown;
    try {
      openCareerStore({ CAREER_WORKSPACE_ROOT: root });
    } catch (error) {
      thrown = error;
    }
    expect(thrown).toBeInstanceOf(CareerStoreError);
    expect((thrown as CareerStoreError).code).toBe("CAREER_STORE_CORRUPT");
    expect(readFileSync(careerStorePath(root), "utf8")).toBe(garbage);
  });

  test("더 새 실행기가 만든 파일은 깨졌다고 하지 않고 SCHEMA_NEWER 로 끝낸다", () => {
    const root = workspace();
    openCareerStore({ CAREER_WORKSPACE_ROOT: root }).raw.exec(
      "PRAGMA user_version = 99",
    );
    closeCareerStores();
    expect(() => openCareerStore({ CAREER_WORKSPACE_ROOT: root })).toThrow(
      expect.objectContaining({ code: "CAREER_STORE_SCHEMA_NEWER" }),
    );
  });

  test("다른 연결이 쓰는 동안에는 기다리다 CAREER_STORE_BUSY 로 끝낸다", async () => {
    const root = workspace();
    const store = openCareerStore(
      { CAREER_WORKSPACE_ROOT: root },
      { busyTimeoutMs: 50 },
    );
    const other = new Database(careerStorePath(root));
    other.exec("BEGIN IMMEDIATE");
    try {
      const attempt = store.transaction(async () => "쓰기");
      await expect(attempt).rejects.toMatchObject({
        code: "CAREER_STORE_BUSY",
      });
    } finally {
      other.exec("ROLLBACK");
      other.close();
    }
    expect(await store.transaction(async () => "쓰기")).toBe("쓰기");
  });

  test("transaction 안에서 던지면 쓴 것을 되돌린다", async () => {
    const store = openCareerStore({ CAREER_WORKSPACE_ROOT: workspace() });
    await expect(
      store.transaction(async () => {
        store.run(
          "INSERT INTO position_sources (source_key, enabled) VALUES ('a', 1)",
        );
        throw new Error("실패");
      }),
    ).rejects.toThrow("실패");
    expect(store.all("SELECT source_key FROM position_sources")).toEqual([]);
  });
});
