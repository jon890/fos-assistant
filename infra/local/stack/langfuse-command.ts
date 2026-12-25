// langfuse up, down, status 명령이다.
import { existsSync, mkdirSync, rmSync, writeFileSync } from "node:fs";

import { langfuseEnabled } from "../langfuse/langfuse.ts";
import { CONTAINER_PREFIX, SLOT } from "../shared/config.ts";
import { langfuseComposeArgs } from "./compose.ts";
import { LANGFUSE, PATHS } from "./paths.ts";
import { StackError, log, longRun, sh } from "./process.ts";
import { up } from "./up.ts";

/** `langfuse up|down|status` 다. 켜짐은 표식 파일로 남아 다음 up 에도 이어진다. */
export async function langfuse(args: string[]): Promise<number> {
  // Langfuse compose 는 기본 슬롯의 망과 이름, 포트에 붙는다. 다른 슬롯에서 켜면 기본 슬롯의 Langfuse 와 겹친다
  if (SLOT.index !== 0)
    throw new StackError(
      "Langfuse 는 기본 슬롯만 쓴다. --slot default 로 langfuse 를 부른다",
    );
  const takeOver = args.includes("--take-over");
  const [action] = args.filter((arg) => arg !== "--take-over");
  const upArgs = takeOver ? ["--take-over"] : [];
  // 켜짐 표식은 슬롯의 다음 up 이 읽는다. 멈춘 명령이 바꿔 두지 않게 up 의 소유 검사 뒤에 바꾼다
  switch (action) {
    case "up":
      await up(upArgs, () => {
        mkdirSync(LANGFUSE.home, { recursive: true });
        writeFileSync(LANGFUSE.enabled, "");
      });
      return 0;
    case "down":
      await up(upArgs, () => rmSync(LANGFUSE.enabled, { force: true }));
      if (existsSync(LANGFUSE.composeEnv))
        longRun("langfuse-down", "docker", langfuseComposeArgs(["down"]));
      log(`Langfuse 를 껐다. 기록(${LANGFUSE.home})은 남겼다`);
      return 0;
    case "status": {
      console.log(
        `Langfuse: ${langfuseEnabled(PATHS.langfuse) ? "켜짐" : "꺼짐"}`,
      );
      const rows = sh("docker", [
        "stats",
        "--no-stream",
        "--format",
        "{{.Name}}\t{{.MemUsage}}",
      ])
        .split("\n")
        .filter((row) => row.startsWith(`${CONTAINER_PREFIX}langfuse-`));
      console.log(rows.join("\n") || "띄운 Langfuse 컨테이너가 없다");
      return 0;
    }
    default:
      throw new StackError(
        "langfuse up, langfuse down, langfuse status 가운데 하나다",
      );
  }
}
