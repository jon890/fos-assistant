import { z } from "zod";
import { GmailError, id, strings } from "./errors.ts";
import type { Gmail } from "./gmail-client.ts";
import { header, labels } from "./message.ts";

/** 번호와 제목으로 고른 메일을 한 번에 바꾸는 수의 상한이다. 검색 한 쪽(`search_messages` 의 최대 25건)과 같다. */
const TARGETS_MAX_MESSAGES = 25;

export interface LabelChange {
  addLabelIds: string[];
  removeLabelIds: string[];
}

/** 바꿀 메일을 번호와 제목으로 받는 인자다. `confirmedTargets` 가 읽는다. */
export const targetSchema = {
  message_ids: z.string().default(""),
  subjects: z.string().default(""),
};

/** 줄바꿈과 이어진 공백을 공백 하나로 바꾸고 앞뒤 공백을 뗀다. */
export function oneLine(text: string) {
  return text.replace(/\s+/g, " ").trim();
}

/**
 * 모델이 넘긴 대상과 실제 메일이 같은지 확인한다.
 * `message_ids` 는 쉼표로, `subjects` 는 줄로 나눈 같은 순서의 목록이다. 제목은 검색 결과의 `subject` 와 글자까지 같아야 한다.
 * 제목 안의 줄바꿈과 이어진 공백은 양쪽 모두 공백 하나로 본다. 줄바꿈이 섞인 제목은 한 줄로 적어야 목록 한 칸이 된다.
 * 하나라도 다르면 아무 메일도 바꾸지 않는다. 모델이 번호를 잘못 골라 다른 메일이 바뀌지 않게 하려는 것이다.
 * 읽는 김에 별표가 붙은 메일의 제목도 모아 돌려준다.
 */
export async function confirmedTargets(
  gmail: Gmail,
  input: { message_ids: string; subjects: string },
  accessToken: string,
) {
  const ids = strings(input.message_ids).map(id);
  const subjects = input.subjects.split("\n").map(oneLine);
  if (
    !ids.length ||
    ids.length > TARGETS_MAX_MESSAGES ||
    new Set(ids).size !== ids.length ||
    subjects.length !== ids.length
  )
    throw new GmailError("GMAIL_INVALID_INPUT");
  const starred: string[] = [];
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
    const subject = oneLine(header(value?.payload, "subject"));
    if (subject !== subjects[index])
      throw new GmailError("GMAIL_INVALID_INPUT");
    if (labels(value).includes("STARRED")) starred.push(subject);
  }
  return { ids, starred };
}

/** 메일의 라벨을 한 요청(`batchModify`)으로 바꾼다. 일부만 바뀐 채 끝나지 않고, 답을 받지 못하면 `GMAIL_WRITE_UNKNOWN` 이다. */
export async function changeLabels(
  gmail: Gmail,
  ids: string[],
  change: LabelChange,
  accessToken: string,
) {
  await gmail.api(
    "/messages/batchModify",
    "POST",
    undefined,
    { ids, ...change },
    accessToken,
  );
  return { count: ids.length, message_ids: ids };
}
