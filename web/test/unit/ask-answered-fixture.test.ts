import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import { splitAnswer } from "../../src/lib/answer-blocks.ts";
import { answeredFrom } from "../../src/lib/ask-state.ts";
import { askReplies } from "../../src/components/chat/ask-replies.ts";
import type { Turn } from "../../src/components/chat/message-types.ts";
import type { VisibleTurn } from "../../src/components/chat/visible-turns.ts";

/**
 * 선택 카드의 답함을 화면(`askReplies` 와 `answeredFrom`)과 서버(backend `AskAnswers`)가 같은 사례 표로 맞히는지 본다.
 * 표는 두 모듈이 함께 읽는다. 서버는 이 판정으로 아침 브리핑에 답하지 않은 카드를 짚는다(resume-yesterday 설계 DECISION3).
 */
type Message = {
  id: number;
  role: Turn["role"];
  content: string;
  replyMessageId?: number;
  steer?: boolean;
  parts?: { length: number; replyMessageId?: number }[];
};
type Case = {
  name: string;
  messages: Message[];
  answered: Record<string, boolean[]>;
};

const cases = (
  JSON.parse(
    readFileSync(
      new URL("../../../test/fixtures/ask-answered.json", import.meta.url),
      "utf8",
    ),
  ) as { cases: Case[] }
).cases;

function line(message: Message): VisibleTurn {
  return {
    turn: {
      id: message.id,
      role: message.role,
      content: message.content,
      senderName: null,
      ...(message.replyMessageId != null
        ? {
            reply: {
              messageId: message.replyMessageId,
              role: "ASSISTANT",
              excerpt: "",
              available: true,
              images: [],
            },
          }
        : {}),
      ...(message.steer ? { steer: { state: "DELIVERED" } } : {}),
      ...(message.parts
        ? {
            parts: message.parts.map((part, index) => ({
              pendingId: index + 1,
              length: part.length,
              sentAt: "2026-12-04T06:00:00Z",
              ...(part.replyMessageId != null
                ? { replyMessageId: part.replyMessageId }
                : {}),
            })),
          }
        : {}),
    } as Turn,
  };
}

test("선택 카드의 답함이 서버와 함께 읽는 사례 표와 같다", () => {
  assert.ok(cases.length > 0);
  for (const row of cases) {
    const { texts } = askReplies(row.messages.map(line), []);
    const answered: Record<string, boolean[]> = {};
    for (const message of row.messages) {
      if (message.role !== "ASSISTANT") continue;
      const asks = splitAnswer(message.content).flatMap((segment) =>
        segment.kind === "ask" ? [segment.ask] : [],
      );
      if (asks.length === 0) continue;
      const replies = texts.get(message.id) ?? [];
      answered[String(message.id)] = asks.map(
        (ask) => answeredFrom(ask, replies) !== null,
      );
    }
    assert.deepEqual(answered, row.answered, row.name);
  }
});
