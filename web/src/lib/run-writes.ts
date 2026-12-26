/**
 * 예약 작업의 발화가 바깥 서비스에 한 일이다. 목록은 서버 기록에서 오고 모델의 답은 쓰지 않는다
 * (docs/features/proactive/scheduled-write-permission/design.md 의 「한 일 목록과 되돌리기」).
 * Node 테스트가 읽는 런타임 모듈이라 상대 import 를 쓴다(rule-59).
 */

import type { components } from "@/lib/contracts/generated/control-plane";
import type { Turn } from "@/components/chat/message-types";
import { formatFullTime } from "../../packages/shared/src/lib/format.ts";
import { SCHEDULED_SILENT } from "./room.ts";

export type RunWrite = components["schemas"]["TaskRunWriteView"];

/** 읽은 한 일이거나, 읽지 못했으면 `failed` 다 */
export type RunWrites = readonly RunWrite[] | "failed";

/** 입력창에 채우는 대상 이름 하나의 상한이다 */
const NAME_LIMIT = 120;

/**
 * 답마다 그 발화가 한 일을 붙인다. 아직 읽지 않았거나 한 일이 없으면 그대로 둔다.
 *
 * <p>한 일이 있거나 읽지 못했으면 `[SILENT]` 를 비운다. 그 표시가 남은 묶음은 화면이 "알릴 것이 없어 조용히 끝났어요" 로 접기
 * 때문이다(`visible-turns.ts`).
 */
export function withRunWrites(
  turns: Turn[],
  read: Readonly<Record<string, RunWrites>>,
): Turn[] {
  let changed = false;
  const next = turns.map((turn) => {
    const writes = turn.taskRunId ? read[turn.taskRunId] : undefined;
    if (writes === undefined || writes.length === 0) return turn;
    changed = true;
    return {
      ...turn,
      content: turn.content.trim() === SCHEDULED_SILENT ? "" : turn.content,
      runWrites: writes,
    };
  });
  return changed ? next : turns;
}

/** 화면에 보이지 않는 문자다. 서버의 `HiddenCharacters` 와 같은 문자를 든다. 이형 선택자와 한글 채움 문자는 `\p{C}` 에 들지 않아 따로 적는다 */
const HIDDEN =
  /\p{C}|[\u115f\u1160\u2800\u3164\uffa0]|\u034f|\u17b4|\u17b5|[\u180b-\u180f]|[\ufe00-\ufe0f]|[\u{13441}\u{13442}\u{16fe4}\u{1d159}]|[\u{e0100}-\u{e01ef}]/gu;

/** 대상 이름은 메일 제목처럼 바깥에서 온 글이다. 줄을 하나로 잇고 보이지 않는 문자를 뺀다 */
export function writeItemName(item: string): string {
  return item.replace(/\s+/g, " ").replace(HIDDEN, "").trim();
}

const RESULT_TEXTS: Record<RunWrite["result"], string> = {
  DONE: "됐어요",
  FAILED: "하지 못했어요",
  UNKNOWN: "됐는지 몰라요",
};

export function writeResultText(result: RunWrite["result"]): string {
  return RESULT_TEXTS[result];
}

/** 되돌리기 단추 대신, 또는 결과를 모를 때 사용자가 할 일이다. 알릴 것이 없으면 null 이다 */
export function writeHint(write: RunWrite): string | null {
  if (write.result === "UNKNOWN")
    return write.undo === "MANUAL"
      ? `${write.service}에서 확인하고, 됐으면 그곳에서 직접 되돌려 주세요.`
      : `${write.service}에서 됐는지 확인해 주세요.`;
  return write.undo === "MANUAL"
    ? `되돌리려면 ${write.service}에서 직접 바꿔 주세요.`
    : null;
}

/** 되돌리기가 입력창에 채우는 글이다. 사용자가 읽고 고쳐 보낸다. 되돌리는 도구가 없으면 null 이다 */
export function undoDraft(write: RunWrite): string | null {
  if (write.undo !== "TOOL") return null;
  const targets = write.items.map((item) => `- ${quoted(writeItemName(item))}`);
  return [
    write.result === "UNKNOWN"
      ? "예약 작업이 한 일이 됐는지 확인하고, 됐으면 되돌려 줘."
      : "예약 작업이 한 일을 되돌려 줘.",
    `한 일: ${write.service}, ${write.title} (${formatFullTime(write.occurredAt)})`,
    ...(targets.length > 0 ? ["대상:", ...targets] : []),
  ].join("\n");
}

/** 이름 안의 낫표를 빼, 이름이 따옴표를 닫고 사용자의 부탁처럼 읽히지 않게 한다 */
function quoted(name: string): string {
  const points = Array.from(name.replace(/[「」]/g, ""));
  return points.length > NAME_LIMIT
    ? `「${points.slice(0, NAME_LIMIT).join("")}…」`
    : `「${points.join("")}」`;
}

/** 쓰던 글이 있으면 지우지 않고 뒤에 붙인다. 같은 글을 이미 채웠으면 그대로 둔다 */
export function withUndoDraft(current: string, draft: string): string {
  if (current.trim() === "") return draft;
  return current.includes(draft) ? current : `${current.trimEnd()}\n\n${draft}`;
}
