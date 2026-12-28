import { spawnSync, type SpawnSyncOptions } from "node:child_process";
import { createHash } from "node:crypto";
import { existsSync, readdirSync, readFileSync, writeSync } from "node:fs";
import { join } from "node:path";

// CI 의 hermes job 과 같은 버전이어야 한다. 다른 버전이 깔려 있으면 맞춰 설치한 뒤 검사한다.
export const HERMES_YAML_REQUIREMENT = "PyYAML==6.0.4";
export const HERMES_REQUIREMENTS = [
  "mcp==2.3.0",
  HERMES_YAML_REQUIREMENT,
  "Pillow==12.3.0",
];

export type Action = (out: number) => number;

/** 명령 하나를 돌려 종료 코드를 돌려준다. out 이 있으면 표준 출력과 오류를 그 fd 로 보낸다. */
export function run(
  command: string,
  args: string[],
  options: SpawnSyncOptions = {},
  out?: number,
): number {
  const result = spawnSync(command, args, {
    stdio: out === undefined ? "inherit" : ["inherit", out, out],
    ...options,
  });
  if (result.error) {
    const message = `${command}: ${result.error.message}\n`;
    if (out === undefined) process.stderr.write(message);
    else writeSync(out, message);
    return 127;
  }
  // 신호로 끝나 종료 코드가 없으면 실패로 본다.
  return result.status ?? 1;
}

/** 명령을 차례로 돌리고 처음 실패한 종료 코드를 돌려준다(셸의 a && b && c). */
export function chain(...steps: Array<() => number>): number {
  for (const step of steps) {
    const status = step();
    if (status !== 0) return status;
  }
  return 0;
}

export function capture(
  command: string,
  args: string[],
): { status: number; stdout: string } {
  const result = spawnSync(command, args, {
    encoding: "utf8",
    stdio: ["inherit", "pipe", "inherit"],
  });
  return {
    status: result.error ? 127 : (result.status ?? 1),
    stdout: result.stdout ?? "",
  };
}

/**
 * 무거운 단계의 앞에 붙일 대기열 명령이다. `orch` 가 없는 머신과 CI 에서는 비어 있어 대기열 없이 바로 돈다.
 * regress/stack.ts 의 같은 이름 함수는 스택 기동용이라 오래 걸리는 줄(`--long`)에 선다. 이 검사는 기본인 짧은 줄에 선다.
 */
export function heavyPrefix(): string[] {
  const queue = ["slot", "heavy"];
  const found = spawnSync("orch", [...queue, "--help"], { stdio: "ignore" });
  return found.status === 0 ? ["orch", ...queue, "--"] : [];
}

/**
 * HEAD 와 추적 파일의 변경, 추적하지 않는 파일의 내용을 묶은 해시다. 검사하는 사이에 파일이 바뀌었는지 본다.
 * 구하지 못하면 null 이고, 부르는 쪽은 바뀐 것으로 본다.
 */
export function treeState(ROOT: string): string | null {
  const hash = createHash("sha256");
  let untracked: string[] = [];
  for (const args of [
    ["rev-parse", "HEAD"],
    ["diff", "--binary", "--no-ext-diff", "HEAD"],
    ["ls-files", "-z", "--others", "--exclude-standard"],
  ]) {
    const result = spawnSync("git", ["-C", ROOT, ...args], {
      stdio: ["ignore", "pipe", "ignore"],
      maxBuffer: 1024 ** 3,
    });
    if (result.error || result.status !== 0) return null;
    hash.update(result.stdout).update("\0");
    if (args[0] === "ls-files")
      untracked = result.stdout.toString("utf8").split("\0").filter(Boolean);
  }
  for (const file of untracked) {
    try {
      hash.update(readFileSync(join(ROOT, file)));
    } catch {
      // 폴더를 가리키는 링크이거나 그사이 지워진 파일이다. 이름은 위의 목록에 들어 있다.
    }
    hash.update("\0");
  }
  return hash.digest("hex");
}

export function actions(ROOT: string) {
  const web = join(ROOT, "web");

  function warnUntrackedDocs(): void {
    const listed = spawnSync(
      "git",
      [
        "-C",
        ROOT,
        "ls-files",
        "-z",
        "--others",
        "--exclude-standard",
        "--",
        "*.md",
      ],
      { encoding: "utf8", stdio: ["inherit", "pipe", "inherit"] },
    );
    const files = (listed.stdout ?? "").split("\0").filter(Boolean);
    if (files.length === 0) return;
    console.log(
      "알림: 추적하지 않는 Markdown 파일이 있다. 일부 문서 검사에서 빠질 수 있으므로 stage 한 뒤 다시 검사한다(계속 진행).",
    );
    for (const file of files) console.log(`  ${file}`);
  }

  const checkPrSize: Action = (out) => {
    const branch = spawnSync("git", ["-C", ROOT, "branch", "--show-current"], {
      encoding: "utf8",
      stdio: ["inherit", "pipe", out],
    });
    const base = spawnSync(
      "git",
      ["-C", ROOT, "merge-base", "origin/main", "HEAD"],
      { stdio: ["inherit", "ignore", "ignore"] },
    );
    if ((branch.stdout ?? "").trim() === "main" || base.status !== 0) {
      writeSync(
        out,
        "알림: main 브랜치이거나 공통 조상을 구할 수 없어 PR 크기를 건너뛴다.\n",
      );
      return 0;
    }
    return run(
      "node",
      ["scripts/pr/pr-size.mjs", "origin/main", "HEAD"],
      { cwd: ROOT },
      out,
    );
  };

  const checkWebTypes: Action = (out) =>
    run("pnpm", ["--dir", web, "typecheck"], {}, out);

  const buildWeb: Action = (out) =>
    run(
      "pnpm",
      ["--dir", web, "build"],
      {
        env: {
          ...process.env,
          AUTH_SECRET: "build-time-placeholder",
          ASSISTANT_JWT_SECRET: "build-time-placeholder",
          CONTROL_PLANE_BASE_URL: "http://build-time-placeholder",
          AUTH_GOOGLE_ID: "build-time-placeholder",
          AUTH_GOOGLE_SECRET: "build-time-placeholder",
        },
      },
      out,
    );

  const checkHermes =
    (requirements: string[], tests: string, ...args: string[]): Action =>
    (out) => {
      const probe = spawnSync("python3", ["-", ...requirements], {
        cwd: ROOT,
        input: [
          "import importlib.metadata as metadata",
          "import sys",
          "",
          "for requirement in sys.argv[1:]:",
          '    name, wanted = requirement.split("==")',
          "    try:",
          "        if metadata.version(name) != wanted:",
          "            sys.exit(1)",
          "    except metadata.PackageNotFoundError:",
          "        sys.exit(1)",
          "",
        ].join("\n"),
        stdio: ["pipe", out, out],
      });
      if (probe.error || probe.status !== 0) {
        const installed = run(
          "python3",
          ["-m", "pip", "install", ...requirements],
          { cwd: ROOT },
          out,
        );
        if (installed !== 0) return installed;
      }
      return run(
        "python3",
        ["-m", "unittest", "discover", "-s", tests, ...args],
        { cwd: ROOT },
        out,
      );
    };
  // CI 의 hermes-python job 처럼 assistant.json 과 package.json 이 있는 플러그인마다(원격 플러그인은 우리 코드가 없다) 의존성과 생성 entry 를 준비한 뒤 계약을 검사한다. 뒤의 카탈로그 검사도 이 빌드 결과를 쓴다.
  const checkConnectorContracts: Action = (out) => {
    const connectors = join(ROOT, "connectors");
    const prepared = (
      existsSync(connectors)
        ? readdirSync(connectors, { withFileTypes: true })
        : []
    )
      .filter(
        (entry) =>
          entry.isDirectory() &&
          existsSync(join(connectors, entry.name, "assistant.json")) &&
          existsSync(join(connectors, entry.name, "package.json")),
      )
      .map((entry) => join(connectors, entry.name));
    return chain(
      ...prepared.flatMap((dir) => [
        () =>
          run("bun", ["install", "--cwd", dir, "--frozen-lockfile"], {}, out),
        () => run("bun", ["run", "--cwd", dir, "build"], {}, out),
      ]),
      () =>
        checkHermes(
          HERMES_REQUIREMENTS,
          "hermes/tests/connectors",
          "-p",
          "test_connectors_contract.py",
        )(out),
    );
  };
  // CI 는 PR 의 base 와 head 브랜치 이름을 넘긴다. 로컬은 origin/main 과의 공통 조상과 지금 브랜치 이름으로 같은 판정을 한다.
  const checkContractFragments: Action = (out) => {
    const base = capture("git", [
      "-C",
      ROOT,
      "merge-base",
      "origin/main",
      "HEAD",
    ]).stdout.trim();
    // PR 크기 단계처럼 공통 조상이 없으면 알리고 넘어간다. 판정은 PR CI 의 같은 검사가 한다.
    if (base === "") {
      writeSync(
        out,
        "알림: 공통 조상을 구할 수 없어 계약 변경 조각 검사를 건너뛴다. PR CI 가 확인한다.\n",
      );
      return 0;
    }
    if (
      capture("git", [
        "-C",
        ROOT,
        "status",
        "--porcelain",
        "--",
        "contracts",
      ]).stdout.trim() !== ""
    )
      writeSync(
        out,
        "알림: 커밋하지 않은 계약 변경은 이 검사가 보지 않는다. 커밋한 뒤 다시 돌린다.\n",
      );
    const headRef = capture("git", [
      "-C",
      ROOT,
      "branch",
      "--show-current",
    ]).stdout.trim();
    return run(
      process.execPath,
      [
        join(ROOT, "scripts/contracts/changes.ts"),
        "check",
        "--base",
        base,
        "--head",
        "HEAD",
        ...(headRef ? ["--head-ref", headRef] : []),
      ],
      { cwd: ROOT },
      out,
    );
  };
  return {
    web,
    warnUntrackedDocs,
    checkPrSize,
    checkWebTypes,
    buildWeb,
    checkHermes,
    checkConnectorContracts,
    checkContractFragments,
  };
}
