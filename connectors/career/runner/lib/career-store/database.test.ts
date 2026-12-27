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
