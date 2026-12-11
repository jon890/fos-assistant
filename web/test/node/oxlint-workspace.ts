// lint 규칙 테스트가 쓰는 임시 작업 폴더다. 저장소 root 의 oxlint.config.ts 와 web 의 lint 플러그인을
// 저장소와 같은 경로로 복사하고, 그 아래에 표본 파일을 써서 oxlint 를 돌린다. 저장소 파일은 건드리지 않는다.
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { cpSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const WEB = fileURLToPath(new URL("../../", import.meta.url));
const ROOT = join(WEB, "..");
const OXLINT = join(WEB, "node_modules/.bin/oxlint");

export type Diagnostic = {
  code: string;
  severity: "error" | "warning";
  filename: string;
  labels: { span: { line: number } }[];
};

export type LintWorkspace = {
  /** 저장소 root 기준 경로에 표본을 쓴다. */
  write(file: string, source: string): void;
  /** oxlint 를 돌려 진단을 낸다. files 를 주면 그 파일만 본다. */
  lint(files?: string[]): Diagnostic[];
  remove(): void;
};

export function createLintWorkspace(): LintWorkspace {
  const root = mkdtempSync(join(tmpdir(), "oxlint-workspace-"));
  cpSync(join(ROOT, "oxlint.config.ts"), join(root, "oxlint.config.ts"));
  for (const file of ["lint-plugin.mjs", "workspace-import-rule.mjs"]) {
    mkdirSync(join(root, "web/scripts"), { recursive: true });
    cpSync(join(WEB, "scripts", file), join(root, "web/scripts", file));
  }
  return {
    write(file, source) {
      mkdirSync(dirname(join(root, file)), { recursive: true });
      writeFileSync(join(root, file), source);
    },
    lint(files = []) {
      const result = spawnSync(OXLINT, ["--format", "json", ...files], {
        cwd: root,
        encoding: "utf8",
      });
      assert.ok(
        result.stdout,
        `oxlint 가 결과를 내지 않았다: ${result.stderr}`,
      );
      return JSON.parse(result.stdout).diagnostics;
    },
    remove() {
      rmSync(root, { recursive: true, force: true });
    },
  };
}
