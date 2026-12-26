// 통과한 답의 글을 모아 결과 자리의 `answers.json` 에 남긴다. 자동 판정이 틀린 답을 통과시켰는지 사람이 읽기 위해서다.
// 답에는 개인 정보가 있을 수 있다. 이 파일과 비교 보고에만 적고, 화면 출력, `report.md`, 밤 실행의 알림에는 넣지 않는다.
import { createHash } from "node:crypto";
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";

import { call } from "../../../infra/local/shared/api.ts";
import type { EvalView } from "../run-eval.ts";
import { cellKey } from "./cells.ts";

const FILE = "answers.json";

export type Message = { role: string; content: string | null };

/** 통과한 답 하나다. */
export type PassedAnswer = {
  scenario: string;
  question: string;
  round: number;
  messages: Message[];
  /** 문항이 끝난 뒤 읽었는가. 거짓이면 서버가 대화를 지우기 전에 마지막으로 읽은 글이다 */
  settled: boolean;
};

type Read = (conversation: string) => Promise<Message[] | null>;

/**
 * 평가 대화의 글을 관리자 API 로 읽는다. 지워졌거나 읽지 못하면 null 이다. 답을 모으지 못해도 평가는 이어 간다.
 * 평가 차례를 오래 기다려도 만료되지 않게 토큰은 읽을 때마다 만든다.
 */
export const readConversation =
  (token: () => string): Read =>
  async (conversation) => {
    try {
      const response = await call(
        token(),
        "GET",
        `/admin/quality/conversations/${conversation}/messages`,
      );
      if (!response.ok) return null;
      return ((await response.json()) as Message[]).map(
        ({ role, content }) => ({ role, content }),
      );
    } catch {
      return null;
    }
  };

/** 비서의 글로 끝난 대화만 답이 있는 것으로 본다. */
const answered = (messages: Message[] | null | undefined) =>
  messages?.at(-1)?.role === "ASSISTANT" && messages.at(-1)!.content
    ? messages
    : null;

/**
 * 끝난 문항의 대화는 답 뒤에 적힌 알림을 빼고 끝을 본다.
 * 도는 문항에는 쓰지 않는다. 결과 알림 뒤에 새 답을 만드는 중일 수 있어, 알림 앞의 중간 글을 마지막 답으로 남기게 된다.
 */
const answeredAtEnd = (messages: Message[] | null) =>
  answered(
    messages?.slice(
      0,
      messages.findLastIndex(({ role }) => role !== "SYSTEM") + 1,
    ),
  ) && messages;

/**
 * 평가 한 번의 답을 모은다. 서버는 통과한 문항의 대화를 판정 뒤 바로 지우므로, 평가를 다시 읽을 때마다 도는 문항의 글을 읽어 둔다.
 * `watch` 는 평가를 읽을 때마다, `passed` 는 평가가 끝난 뒤 한 번 부른다.
 */
export function answerWatcher(read: Read) {
  const seen = new Map<string, Message[]>();
  const itemKey = (item: EvalView["items"][number]) =>
    `${item.bundle}/${item.question}`;
  return {
    async watch(view: Pick<EvalView, "items">): Promise<void> {
      for (const item of view.items) {
        if (item.status !== "RUNNING" || !item.conversationPublicId) continue;
        const messages = await read(item.conversationPublicId);
        // 뒤 차례의 답을 기다리는 동안의 글로 바꿔, 앞 차례의 답을 마지막 답으로 남기지 않는다
        if (messages) seen.set(itemKey(item), messages);
      }
    },
    async passed(
      view: Pick<EvalView, "items">,
      scenario: string,
      round: number,
    ): Promise<PassedAnswer[]> {
      const answers: PassedAnswer[] = [];
      for (const item of view.items) {
        if (item.status !== "PASSED") continue;
        const kept = item.conversationPublicId
          ? answeredAtEnd(await read(item.conversationPublicId))
          : null;
        const messages = kept ?? answered(seen.get(itemKey(item)));
        if (messages)
          answers.push({
            scenario,
            question: item.question,
            round,
            messages,
            settled: kept !== null,
          });
      }
      return answers;
    },
  };
}

/** 결과 자리에 답을 남긴다. 이 컴퓨터의 다른 사용자가 읽지 못하게 둔다. */
export function writeAnswers(dir: string, answers: PassedAnswer[]): void {
  mkdirSync(dir, { recursive: true });
  writeFileSync(join(dir, FILE), JSON.stringify(answers, null, 2) + "\n", {
    mode: 0o600,
  });
}

/** 결과 자리의 답을 읽는다. 답을 남기기 전의 결과면 빈 목록이다. */
export function readAnswers(dir: string): PassedAnswer[] {
  const file = join(dir, FILE);
  return existsSync(file)
    ? (JSON.parse(readFileSync(file, "utf-8")) as PassedAnswer[])
    : [];
}

/**
 * 문항마다 통과한 답 하나를 고른다. 문항과 답의 글로 만든 해시가 가장 작은 것이라, 같은 답들이면 적힌 차례와 상관없이 같은 답을 고른다.
 * 늘 첫 답이나 짧은 답만 고르지 않으려고 해시를 쓴다. 끝난 뒤 읽은 답이 있으면 그 가운데서 고른다.
 */
export function pickAnswers(
  answers: PassedAnswer[],
): Map<string, PassedAnswer> {
  const rank = (answer: PassedAnswer) =>
    (answer.settled ? "0" : "1") +
    createHash("sha256")
      .update(JSON.stringify([cellKey(answer), answer.messages, answer.round]))
      .digest("hex");
  const picked = new Map<string, PassedAnswer>();
  for (const answer of answers) {
    const now = picked.get(cellKey(answer));
    if (!now || rank(answer) < rank(now)) picked.set(cellKey(answer), answer);
  }
  return picked;
}
