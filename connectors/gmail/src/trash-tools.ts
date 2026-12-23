import { z } from "zod";
import { GmailError, id, strings } from "./errors.ts";
import type { Gmail } from "./gmail-client.ts";
import type { RegisterTool } from "./tool-registration.ts";
import { header } from "./message.ts";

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
 * 메일을 휴지통으로 옮기고 되살리는 도구다. 둘 다 승인 카드 없이 실행한다. `assistant.json` 의 `grant: false` 는 작업 기록 종류에 쓰인다.
 * 휴지통 라벨은 이 두 도구만 붙이고 뗀다. 라벨 변경, 필터, 일괄 변경은 `TRASH` 를 계속 거절한다.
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
    "restore_messages",
    schema,
    { readOnlyHint: false, destructiveHint: false },
    move({ addLabelIds: [], removeLabelIds: ["TRASH"] }),
  );
}
