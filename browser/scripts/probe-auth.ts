// 브라우저 서비스가 서명한 요청만 받고 열쇠를 밖에 남기지 않는지 확인한다.

import { randomBytes } from "node:crypto";
import { OPERATIONS } from "../service/server/protocol.ts";
import { docker } from "./probe-docker.ts";
import { inside } from "./probe-inside.ts";
import { emit } from "./probe-output.ts";
import { callService, waitService } from "./probe-service-call.ts";
import type { ServiceAnswer } from "./probe-service-call.ts";
import type { Browser } from "./probe-stage.ts";

/** 열쇠 글이 출력에 있는지 본다. base64 와 hex 둘 다 찾는다. */
export function leaksKey(text: string, key: Buffer): boolean {
  return (
    text.includes(key.toString("base64")) || text.includes(key.toString("hex"))
  );
}

/** 서명하지 않은 503 no_key 나 401 bad_auth 처럼 정한 코드로 거절했는지 본다. */
function rejected(
  answer: ServiceAnswer<unknown>,
  status: number,
  code: string,
): boolean {
  return (
    answer.status === status && answer.body?.code === code && !answer.signed
  );
}

/** 열쇠 파일 없이 뜬 서비스는 요청을 거절한다. */
export function checkWithoutKey(browser: Browser): string[] {
  const key = randomBytes(32).toString("base64");
  const keyless = callService(browser, "ready", "GET", "signed", key);
  emit({ keyless_service: keyless });
  return rejected(keyless, 503, "no_key")
    ? []
    : ["service without key did not answer no_key"];
}

/** 열쇠를 읽은 서비스는 맞는 서명에만 답하고, 열쇠 파일을 지우며, 열쇠가 이미지나 컨테이너 정보에 없다. */
export function checkAuth(
  browser: Browser,
  image: string,
  key: string,
): string[] {
  const problems: string[] = [];
  const ready = waitService(browser, key);
  emit({ service_ready: ready });
  if (
    ready?.status !== 200 ||
    !ready.verified ||
    ready.body?.result?.chromium !== true
  )
    problems.push("signed ready did not succeed");
  else if (
    JSON.stringify(ready.body.result.operations) !==
    JSON.stringify(Object.keys(OPERATIONS))
  )
    problems.push("ready operations differ from the source");
  const keyPresent = inside(browser, "key_present");
  emit({ key_file_after_start: keyPresent });
  if (keyPresent !== false) problems.push("key file remains in the profile");
  const config = [
    docker(["inspect", browser.identifier], { quiet: true }),
    docker(["image", "inspect", image], { quiet: true }),
    docker(["history", "--no-trunc", image], { quiet: true }),
  ].join("\n");
  if (leaksKey(config, Buffer.from(key, "base64")))
    problems.push("key appears in container or image metadata");
  const unsigned = callService(browser, "ready", "GET", "unsigned", key);
  const wrong = callService(browser, "startup.trim", "POST", "wrong_key", key);
  emit({ unsigned, wrong_key: wrong });
  if (!rejected(unsigned, 401, "bad_auth"))
    problems.push("unsigned request was not rejected");
  if (!rejected(wrong, 401, "bad_auth"))
    problems.push("wrong key request was not rejected");
  const trim = callService(browser, "startup.trim", "POST", "signed", key);
  emit({ startup_trim: trim });
  if (
    trim.status !== 200 ||
    !trim.verified ||
    typeof trim.body?.result?.closed !== "number"
  )
    problems.push("signed startup.trim did not succeed");
  return problems;
}

/** 같은 프로필로 다시 띄운 서비스도 새 열쇠의 서명에 답한다. */
export function checkAuthAfterRestart(browser: Browser, key: string): string[] {
  return waitService(browser, key)?.status === 200
    ? []
    : ["signed ready did not succeed after container restart"];
}
