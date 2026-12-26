import path from "node:path";
import { resolveCareerStoreRoot } from "../lib/career-store/database.ts";
import { UsageError } from "../lib/cli.ts";

type Environment = Record<string, string | undefined>;

export const WORKSPACE_USAGE = "사용법: workspace paths --json";

/**
 * plugin 실행기의 작업 폴더와 근거 폴더를 정한다.
 * root 는 공고·공부·면접 실행기와 같은 규칙(`CAREER_WORKSPACE_ROOT`, 없으면 `/workspace/career`)으로 정해
 * 지원 폴더와 SQLite 가 같은 작업 폴더에 생기게 한다(ADR-146).
 * 근거 폴더는 늘 작업 폴더 아래 `evidence/` 다. 사용자가 대화로 준 근거를 `career-evidence` 스킬이 여기에 둔다.
 * 옛 설정 `CAREER_EVIDENCE_DIR` 은 읽지 않는다. 운영이 걷기 전에 남아 있어도 옛 근거를 쓰지 않게 하려는 것이다.
 */
export function resolvePluginWorkspace(environment: Environment): {
  root: string;
  evidenceDir: string;
} {
  const root = resolveCareerStoreRoot(environment);
  return { root, evidenceDir: path.join(root, "evidence") };
}

/** `paths` 만 받는다. 작업 폴더는 에이전트의 작업 폴더 하나뿐이라 주고받을 사본이 없다(ADR-148). */
export function runPluginWorkspace(
  args: string[],
  environment: Environment = process.env,
): unknown {
  if (args[0] !== "paths") throw new UsageError(WORKSPACE_USAGE);
  return {
    schemaVersion: 1,
    action: "paths",
    ok: true,
    ...resolvePluginWorkspace(environment),
  };
}
