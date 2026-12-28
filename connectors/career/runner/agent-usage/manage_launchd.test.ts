import { afterEach, beforeEach, describe, expect, test } from "bun:test";
import { XMLParser } from "fast-xml-parser";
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
import { recordCollection } from "./collection_status.ts";
import {
  LAUNCHD_LABEL,
  LEGACY_LAUNCHD_LABELS,
  manageLaunchd,
  renderPlist,
  type LaunchdDeps,
} from "./manage_launchd.ts";

const templatePath = join(
  import.meta.dir,
  "launchd",
  "agent-usage.plist.template",
);
const template = readFileSync(templatePath, "utf8");
const values = {
  bunPath: "/opt/example/bin/bun",
  repoRoot: "/opt/example/repo",
  logDir: "/opt/example/logs",
};

type Node = Record<string, unknown>;

/** preserveOrder 로 파싱한 dict 를 키와 값의 짝으로 바꾼다. */
function dictToMap(dict: Node[]): Map<string, unknown> {
  const map = new Map<string, unknown>();
  for (let i = 0; i < dict.length; i += 2) {
    const key = ((dict[i]!.key as Node[])[0] as Node)["#text"] as string;
    map.set(key, dict[i + 1]);
  }
  return map;
}

function parsePlist(xml: string): Map<string, unknown> {
  const parsed = new XMLParser({
    preserveOrder: true,
    ignoreAttributes: true,
  }).parse(xml) as Node[];
  const plist = parsed.find((node) => "plist" in node)!.plist as Node[];
  return dictToMap(plist[0]!.dict as Node[]);
}

function textOf(node: unknown, tag: string): string {
  return String((((node as Node)[tag] as Node[])[0] as Node)["#text"]);
}

describe("plist 틀", () => {
  const rendered = renderPlist(template, values);

  test("자리표시자가 남지 않는다", () => {
    expect(rendered).not.toContain("{{");
  });

  test("연결값과 외부 주소가 없다", () => {
    expect(rendered).not.toMatch(/CAREER_BACKEND|TOKEN/);
    expect(template).not.toMatch(/CAREER_BACKEND|TOKEN/);
    const body = rendered
      .split("\n")
      .filter((line) => !line.startsWith("<!DOCTYPE"));
    expect(body.join("\n")).not.toContain("http");
    expect(template).not.toContain("/Users/");
  });

  test("Label 이 상수와 같다", () => {
    expect(textOf(parsePlist(rendered).get("Label"), "string")).toBe(
      LAUNCHD_LABEL,
    );
  });

  test("ProgramArguments 가 순서대로 bun, env 파일을 읽지 않는 옵션, 수집기다", () => {
    const array = (parsePlist(rendered).get("ProgramArguments") as Node)
      .array as Node[];
    expect(array.map((item) => textOf(item, "string"))).toEqual([
      "/opt/example/bin/bun",
      "--no-env-file",
      "/opt/example/repo/connectors/career/runner/agent-usage/collect_usage.ts",
    ]);
  });

  test("매일 10시 0분이고 RunAtLoad 가 꺼져 있다", () => {
    const map = parsePlist(rendered);
    const interval = dictToMap(
      (map.get("StartCalendarInterval") as Node).dict as Node[],
    );
    expect(textOf(interval.get("Hour"), "integer")).toBe("10");
    expect(textOf(interval.get("Minute"), "integer")).toBe("0");
    expect(map.get("RunAtLoad")).toHaveProperty("false");
  });

  test("& 가 든 경로도 파싱된다", () => {
    const xml = renderPlist(template, { ...values, repoRoot: "/opt/a&b/repo" });
    const array = (parsePlist(xml).get("ProgramArguments") as Node)
      .array as Node[];
    expect(textOf(array[2], "string")).toBe(
      "/opt/a&b/repo/connectors/career/runner/agent-usage/collect_usage.ts",
    );
  });

  test("상대 경로는 던진다", () => {
    expect(() =>
      renderPlist(template, { ...values, repoRoot: "relative/repo" }),
    ).toThrow();
  });
});

describe("manageLaunchd", () => {
  let home: string;
  let repoRoot: string;
  let calls: string[][];
  let output: string[];
  let status: number;
  let deps: LaunchdDeps;
  const uid = 501;

  beforeEach(() => {
    home = mkdtempSync(join(tmpdir(), "launchd-home-"));
    repoRoot = mkdtempSync(join(tmpdir(), "launchd-repo-"));
    calls = [];
    output = [];
    status = 0;
    deps = {
      home,
      uid,
      repoRoot,
      bunPath: "/opt/example/bin/bun",
      run: (command, args) => {
        calls.push([command, ...args]);
        return { status, stdout: "" };
      },
      write: (line) => output.push(line),
    };
  });

  afterEach(() => {
    rmSync(home, { recursive: true, force: true });
    rmSync(repoRoot, { recursive: true, force: true });
  });

  const plistPath = () =>
    join(home, "Library", "LaunchAgents", `${LAUNCHD_LABEL}.plist`);
  const legacyLabel = LEGACY_LAUNCHD_LABELS[0];
  const legacyPlistPath = () =>
    join(home, "Library", "LaunchAgents", `${legacyLabel}.plist`);
  const writeLegacyPlist = () => {
    mkdirSync(join(home, "Library", "LaunchAgents"), { recursive: true });
    writeFileSync(legacyPlistPath(), "x");
  };
  const makeEnv = () => {
    mkdirSync(join(repoRoot, "career-os"), { recursive: true });
    writeFileSync(join(repoRoot, "career-os", ".env"), "");
  };

  test("install --dry-run 은 .env 없이도 0 이고 아무것도 쓰지 않고 실행하지 않는다", () => {
    expect(manageLaunchd(["install", "--dry-run"], deps)).toBe(0);
    expect(calls).toHaveLength(0);
    expect(existsSync(join(home, "Library"))).toBe(false);
    const text = output.join("\n");
    expect(text).toContain(plistPath());
    expect(text).toContain(`launchctl bootstrap gui/${uid}`);
  });

  test("mise 바이너리의 버전 디렉터리 대신 latest 경로를 등록한다", () => {
    deps.bunPath = join(home, "mise/installs/bun/1.4.5/bin/bun");
    const latest = join(home, "mise/installs/bun/latest/bin");
    mkdirSync(latest, { recursive: true });
    writeFileSync(join(latest, "bun"), "");
    expect(manageLaunchd(["install", "--dry-run"], deps)).toBe(0);
    expect(output.join("\n")).toContain(join(latest, "bun"));
  });

  test("asdf에 latest가 없으면 설치된 Bun 경로를 쓴다", () => {
    deps.bunPath = join(home, ".asdf/installs/bun/1.4.5/bin/bun");
    expect(manageLaunchd(["install", "--dry-run"], deps)).toBe(0);
    expect(output.join("\n")).toContain(deps.bunPath);
  });

  test("설치에는 Grok 홈과 사용량 파일만 넘기고 상태는 설치한 파일을 본다", () => {
    const snapshots = join(home, "actual.json");
    deps.environment = {
      GROK_HOME: join(home, "grok & sessions"),
      CAREER_AGENT_USAGE_FILE: snapshots,
      OTHER: "제외할 예시 값",
    };
    manageLaunchd(["install"], deps);
    const environment = dictToMap(
      (
        parsePlist(readFileSync(plistPath(), "utf8")).get(
          "EnvironmentVariables",
        ) as Node
      ).dict as Node[],
    );
    expect(textOf(environment.get("GROK_HOME"), "string")).toBe(
      deps.environment.GROK_HOME!,
    );
    expect(textOf(environment.get("CAREER_AGENT_USAGE_FILE"), "string")).toBe(
      snapshots,
    );
    expect(environment.has("OTHER")).toBe(false);

    recordCollection(snapshots, new Date("2026-12-06T01:00:00Z"));
    deps.now = new Date("2026-12-09T01:00:00Z");
    deps.environment.CAREER_AGENT_USAGE_FILE = join(home, "other.json");
    deps.run = (command) => ({
      status: 0,
      stdout: command === "plutil" ? snapshots : "",
    });
    manageLaunchd(["status"], deps);
    expect(output.join("\n")).toContain("수집 지연");
  });

  test("uninstall --dry-run 은 plist 를 남기고 실행하지 않는다", () => {
    mkdirSync(join(home, "Library", "LaunchAgents"), { recursive: true });
    writeFileSync(plistPath(), "x");
    expect(manageLaunchd(["uninstall", "--dry-run"], deps)).toBe(0);
    expect(existsSync(plistPath())).toBe(true);
    expect(calls).toHaveLength(0);
  });

  test("install 은 plist 를 쓰고 bootout 뒤 bootstrap 을 실행한다", () => {
    makeEnv();
    expect(manageLaunchd(["install"], deps)).toBe(0);
    expect(existsSync(plistPath())).toBe(true);
    expect(calls).toEqual([
      ["launchctl", "bootout", `gui/${uid}/${legacyLabel}`],
      ["launchctl", "bootout", `gui/${uid}/${LAUNCHD_LABEL}`],
      ["launchctl", "bootstrap", `gui/${uid}`, plistPath()],
    ]);
  });

  test("install 은 옛 label 의 작업을 내리고 그 plist 를 지운다", () => {
    // 옛 label 이 남으면 같은 수집기가 하루에 두 번 돈다.
    writeLegacyPlist();
    expect(manageLaunchd(["install"], deps)).toBe(0);
    expect(existsSync(legacyPlistPath())).toBe(false);
    expect(existsSync(plistPath())).toBe(true);
    expect(calls[0]).toEqual([
      "launchctl",
      "bootout",
      `gui/${uid}/${legacyLabel}`,
    ]);
  });

  test("install --dry-run 은 옛 plist 를 남기고 지울 파일로 알린다", () => {
    writeLegacyPlist();
    expect(manageLaunchd(["install", "--dry-run"], deps)).toBe(0);
    expect(existsSync(legacyPlistPath())).toBe(true);
    expect(calls).toHaveLength(0);
    expect(output.join("\n")).toContain(legacyPlistPath());
  });

  test("uninstall 은 옛 label 의 plist 도 지운다", () => {
    writeLegacyPlist();
    expect(manageLaunchd(["uninstall"], deps)).toBe(0);
    expect(existsSync(legacyPlistPath())).toBe(false);
    expect(calls).toContainEqual([
      "launchctl",
      "bootout",
      `gui/${uid}/${legacyLabel}`,
    ]);
  });

  test("install 은 career-os/.env 가 없어도 등록한다", () => {
    // 수집기가 Backend 연결값을 읽지 않으므로 .env 를 요구하지 않는다.
    expect(manageLaunchd(["install"], deps)).toBe(0);
    expect(readFileSync(plistPath(), "utf8")).not.toContain("--env-file=");
    expect(calls).toHaveLength(3);
  });

  test("uninstall 은 plist 를 지우고 다시 실행해도 0 이다", () => {
    makeEnv();
    manageLaunchd(["install"], deps);
    expect(manageLaunchd(["uninstall"], deps)).toBe(0);
    expect(existsSync(plistPath())).toBe(false);
    expect(manageLaunchd(["uninstall"], deps)).toBe(0);
  });

  test("status 는 launchctl 결과에 따라 LOADED 나 NOT_LOADED 를 낸다", () => {
    status = 0;
    expect(manageLaunchd(["status"], deps)).toBe(0);
    expect(output).toContain("LOADED");
    output.length = 0;
    status = 1;
    expect(manageLaunchd(["status"], deps)).toBe(0);
    expect(output).toContain("NOT_LOADED");
    expect(output).toContain("PLIST_MISSING");
  });

  test("status 는 Claude Code 기록 보존 기간을 알린다", () => {
    manageLaunchd(["status"], deps);
    expect(output.some((line) => line.startsWith("CLEANUP_PERIOD 30일"))).toBe(
      true,
    );

    mkdirSync(join(home, ".claude"), { recursive: true });
    writeFileSync(
      join(home, ".claude", "settings.json"),
      JSON.stringify({ cleanupPeriodDays: 120 }),
    );
    output.length = 0;
    manageLaunchd(["status"], deps);
    expect(output).toContain("CLEANUP_PERIOD 120일");

    writeFileSync(join(home, ".claude", "settings.json"), "{");
    output.length = 0;
    manageLaunchd(["status"], deps);
    expect(
      output.some((line) => line.startsWith("CLEANUP_PERIOD_UNKNOWN")),
    ).toBe(true);
  });

  test("status 는 마지막 수집에서 48시간을 넘겼을 때만 수집 지연을 알린다", () => {
    const usageFile = join(home, "snapshots.json");
    deps.environment = { CAREER_AGENT_USAGE_FILE: usageFile };
    recordCollection(usageFile, new Date("2026-12-06T01:00:00Z"));
    deps.now = new Date("2026-12-08T01:00:00Z");
    manageLaunchd(["status"], deps);
    expect(output.join("\n")).not.toContain("수집 지연");
    deps.now = new Date("2026-12-08T01:00:01Z");
    manageLaunchd(["status"], deps);
    expect(output.join("\n")).toContain("수집 지연");
    recordCollection(usageFile, deps.now);
    output.length = 0;
    manageLaunchd(["status"], deps);
    expect(output.join("\n")).not.toContain("수집 지연");
  });

  test("모르는 명령은 2 다", () => {
    expect(manageLaunchd(["bogus"], deps)).toBe(2);
  });
});
