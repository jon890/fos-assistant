#!/usr/bin/env node
// PR 본문을 읽고 워크플로가 보고할 검사 이름을 출력한다.
// 보류 중에는 필수 검사 이름을 보고하지 않아 GitHub 가 머지를 기다리게 한다.
// 줄의 꼴은 orch 머지 큐의 HOLD_LINE 과 같다. 목록 기호와 굵은 글씨를 허용한다.
// 본문은 환경 변수 PR_BODY 로 받는다. 셸에 본문을 끼우지 않으려는 것이다.
import { pathToFileURL } from "node:url";

export const HOLD_LINE =
  /^\s*(?:[-*]\s+)?(?:\*\*)?머지 보류(?:\*\*)?:(?:\*\*)?\s*(.*)$/m;

// 보류 줄이 있으면 그 이유(빈 문자열일 수 있다)를, 없으면 null 을 돌려준다.
export function findHold(body) {
  const match = HOLD_LINE.exec(body ?? "");
  return match ? match[1].trim() : null;
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? "").href) {
  console.log(
    findHold(process.env.PR_BODY) === null
      ? "merge-hold"
      : "merge-hold (머지 보류 중)",
  );
}
