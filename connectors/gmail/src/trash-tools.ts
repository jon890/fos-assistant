import { z } from "zod";
import { GmailError, id, strings } from "./errors.ts";
import type { Gmail } from "./gmail-client.ts";
import type { RegisterTool } from "./tool-registration.ts";
import { header } from "./message.ts";
import {
  confirmedQueryIds,
  expectedCount,
  QUERY_MAX_MESSAGES,
} from "./message-ids.ts";
import { selectsKind } from "./query-scope.ts";
import { restoreBatch, trashBatch } from "./trash-batch.ts";

/** 한 번에 옮기는 메일 수의 상한이다. 검색 한 쪽(`search_messages` 의 최대 25건)과 같다. */
export const TRASH_MAX_MESSAGES = 25;

const schema = {
  message_ids: z.string().default(""),
  subjects: z.string().default(""),
};

/** 줄바꿈과 이어진 공백을 공백 하나로 바꾸고 앞뒤 공백을 뗀다. */
function oneLine(text: string) {
  return text.replace(/\s+/g, " ").trim();
}

/**
 * 모델이 넘긴 대상과 실제 메일이 같은지 확인한다.
 * `message_ids` 는 쉼표로, `subjects` 는 줄로 나눈 같은 순서의 목록이다. 제목은 검색 결과의 `subject` 와 글자까지 같아야 한다.
 * 제목 안의 줄바꿈과 이어진 공백은 양쪽 모두 공백 하나로 본다. 줄바꿈이 섞인 제목은 한 줄로 적어야 목록 한 칸이 된다.
 * 하나라도 다르면 아무 메일도 바꾸지 않는다. 모델이 번호를 잘못 골라 다른 메일이 옮겨지지 않게 하려는 것이다.
 */
async function confirmedTargets(
  gmail: Gmail,
  input: { message_ids: string; subjects: string },
  accessToken: string,
) {
  const ids = strings(input.message_ids).map(id);
  const subjects = input.subjects.split("\n").map(oneLine);
  if (
    !ids.length ||
    ids.length > TRASH_MAX_MESSAGES ||
    new Set(ids).size !== ids.length ||
    subjects.length !== ids.length
  )
    throw new GmailError("GMAIL_INVALID_INPUT");
  for (const [index, messageId] of ids.entries()) {
    const value = await gmail.api(
      `/messages/${messageId}`,
      "GET",
      new URLSearchParams([
        ["format", "metadata"],
        ["metadataHeaders", "Subject"],
      ]),
      undefined,
      accessToken,
    );
    if (oneLine(header(value?.payload, "subject")) !== subjects[index])
      throw new GmailError("GMAIL_INVALID_INPUT");
  }
  return ids;
}

/**
 * 대상이 메일함(휴지통과 스팸 제외) 전체인지 본다. `larger:1` 처럼 글자로는 알 수 없는 식을 막는다.
 * 대상은 상한 안이므로 메일함의 첫 쪽만 읽으면 안다. 쪽이 더 있으면 대상보다 많다.
 */
async function coversMailbox(gmail: Gmail, ids: string[], accessToken: string) {
  const targets = new Set(ids);
  const mailbox = await gmail.api(
    "/messages",
    "GET",
    new URLSearchParams({ maxResults: String(QUERY_MAX_MESSAGES) }),
    undefined,
    accessToken,
  );
  return (
    !mailbox.nextPageToken &&
    (mailbox.messages ?? []).every(
      (item) => typeof item?.id === "string" && targets.has(item.id),
    )
  );
}

/**
 * 메일을 휴지통으로 옮기고 되살리는 도구다. 모두 승인 카드 없이 실행한다. `assistant.json` 의 `grant: false` 는 작업 기록 종류에 쓰인다.
 * 휴지통 라벨은 이 세 도구만 붙이고 뗀다. 라벨 변경, 필터, 일괄 변경은 `TRASH` 를 계속 거절한다.
 * 영구 삭제와 스팸 처리 도구는 두지 않는다(connectors/gmail/docs/adr/ADR-20261214-gmail-trash-approval.md).
 */
export function registerTrashTools(register: RegisterTool, gmail: Gmail) {
  const move =
    (labels: { addLabelIds: string[]; removeLabelIds: string[] }) =>
    async (input: { message_ids: string; subjects: string }) => {
      const accessToken = await gmail.token();
      const ids = await confirmedTargets(gmail, input, accessToken);
      // batchModify 는 한 요청이라 일부만 옮겨진 채 끝나지 않는다.
      await gmail.api(
        "/messages/batchModify",
        "POST",
        undefined,
        { ids, ...labels },
        accessToken,
      );
      return { count: ids.length, message_ids: ids };
    };
  register(
    "trash_messages",
    schema,
    { readOnlyHint: false, destructiveHint: false },
    move({ addLabelIds: ["TRASH"], removeLabelIds: [] }),
  );
  register(
    "trash_messages_by_query",
    {
      query: z.string().default(""),
      expected_count: z.string().default(""),
    },
    { readOnlyHint: false, destructiveHint: false },
    async ({ query, expected_count }) => {
      if (!query.trim()) throw new GmailError("GMAIL_INVALID_INPUT");
      const expected = expectedCount(expected_count);
      if (!selectsKind(query)) throw new GmailError("GMAIL_QUERY_TOO_BROAD");
      const accessToken = await gmail.token();
      const ids = await confirmedQueryIds(gmail, query, expected, accessToken);
      if (!ids.length)
        return {
          count: 0,
          failed_count: 0,
          unverified_count: 0,
          interrupted: false,
          batch: null,
        };
      if (await coversMailbox(gmail, ids, accessToken))
        throw new GmailError("GMAIL_QUERY_TOO_BROAD");
      return trashBatch(gmail, "trash_messages_by_query", ids, accessToken);
    },
  );
  const restoreListed = move({ addLabelIds: [], removeLabelIds: ["TRASH"] });
  register(
    "restore_messages",
    { ...schema, batch: z.string().default("") },
    { readOnlyHint: false, destructiveHint: false },
    async ({ batch, ...listed }) => {
      if (!batch) return restoreListed(listed);
      // 묶음과 목록을 함께 주면 무엇을 되살리라는 것인지 알 수 없다.
      if (listed.message_ids || listed.subjects)
        throw new GmailError("GMAIL_INVALID_INPUT");
      return restoreBatch(gmail, "restore_messages", batch);
    },
  );
}
