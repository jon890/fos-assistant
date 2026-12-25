// 첫 관리자로 로그인된 화면을 연다.
import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";

import { SLOT, WEB_PORT } from "../shared/config.ts";
import {
  openSession,
  sessionTarget,
  writeSessionState,
} from "../shared/web-session.ts";
import { PATHS } from "./paths.ts";
import { StackError, log } from "./process.ts";
import { readUserEnv } from "./secrets.ts";

/** 첫 관리자의 로그인 쿠키를 만들어 이 슬롯의 화면을 연다. 쿠키와 비밀값은 출력하지 않는다. */
export async function openWeb(args: string[]): Promise<void> {
  const fileOnly = args.includes("--file-only");
  const [input, ...extra] = args.filter((arg) => arg !== "--file-only");
  if (extra.length > 0 || input?.startsWith("--"))
    throw new StackError("사용법: open [경로] [--file-only]");
  let target: string;
  try {
    target = sessionTarget(input, WEB_PORT);
  } catch (error) {
    throw new StackError((error as Error).message);
  }
  const secretFile = join(PATHS.secrets, "auth-secret");
  const email = readUserEnv().get("ASSISTANT_FIRST_ADMIN_EMAIL")!;
  if (!existsSync(secretFile))
    throw new StackError("로컬 스택 비밀값이 없다. up 을 먼저 돌린다");
  const file = await writeSessionState({
    runDir: PATHS.run,
    secret: readFileSync(secretFile, "utf-8").trim(),
    slot: SLOT,
    email,
  });
  if (fileOnly) {
    log(`로그인 상태 파일을 만들었다: ${file} (down 이 지운다)`);
    return;
  }
  log(`${target} 을 연다. 브라우저 창을 닫으면 끝난다`);
  await openSession(file, target);
}
