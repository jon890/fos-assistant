import { randomBytes } from "node:crypto";
import { GmailError, logDiagnostic } from "./errors.ts";
import type { Gmail } from "./gmail-client.ts";
import { ID, SEARCH_CONCURRENCY } from "./constants.ts";
import { listMessageIds, QUERY_MAX_MESSAGES } from "./message-ids.ts";

const BATCH = /^비서휴지통-\d{8}-\d{6}-[0-9a-f]{4}$/;
/** 옮긴 뒤 메일마다 확인하는 데 쓰는 시간의 상한이다. 넘기면 나머지는 확인하지 못한 수로 센다. */
const CHECK_BUDGET_MS = 30_000;

/** 한국 시각과 임의 글자로 묶음 이름을 짓는다. 검색식 `label:` 에 그대로 쓰도록 빈칸과 빗금을 넣지 않는다. */
function batchName() {
  const [day, time] = new Date(Date.now() + 9 * 60 * 60 * 1000)
    .toISOString()
    .replace(/[-:]/g, "")
    .slice(0, 15)
    .split("T");
  return `비서휴지통-${day}-${time}-${randomBytes(2).toString("hex")}`;
}

/** 메일이 휴지통에 있는지 읽는다. 읽지 못하면 `undefined` 다. */
async function inTrash(gmail: Gmail, messageId: string, accessToken: string) {
  try {
    const value = await gmail.api(
      `/messages/${messageId}`,
      "GET",
      new URLSearchParams({ format: "minimal" }),
      undefined,
      accessToken,
    );
    if (value.id !== messageId) return undefined;
    // Gmail 은 라벨이 하나도 없는 메일에서 `labelIds` 를 뺀다.
    return Array.isArray(value.labelIds) && value.labelIds.includes("TRASH");
  } catch {
    return undefined;
  }
}

/**
 * 라벨 변경을 한 요청으로 보내고, 메일마다 지금 휴지통에 있는지 읽어 옮긴 수와 옮기지 못한 수를 센다.
 * Gmail 이 거절한 요청은 아무것도 바꾸지 않은 것이라 오류로 끝낸다.
 * 답을 받지 못한 요청은 일부나 전부가 됐을 수 있어 다시 보내지 않고, 센 수와 함께 `interrupted` 로 알린다.
 */
async function change(
  gmail: Gmail,
  tool: string,
  ids: string[],
  labels: { addLabelIds: string[]; removeLabelIds: string[] },
  accessToken: string,
) {
  let interrupted = false;
  try {
    await gmail.api(
      "/messages/batchModify",
      "POST",
      undefined,
      { ids, ...labels },
      accessToken,
    );
  } catch (error) {
    if (!(error instanceof GmailError) || error.code !== "GMAIL_UNAVAILABLE")
      throw error;
    logDiagnostic(tool, {
      code: error.code.toLowerCase(),
      ...error.diagnostic,
    });
    interrupted = true;
  }
  const wanted = labels.addLabelIds.includes("TRASH");
  const deadline = Date.now() + CHECK_BUDGET_MS;
  const found: (boolean | undefined)[] = [];
  for (
    let start = 0;
    start < ids.length && Date.now() < deadline;
    start += SEARCH_CONCURRENCY
  )
    found.push(
      ...(await Promise.all(
        ids
          .slice(start, start + SEARCH_CONCURRENCY)
          .map((messageId) => inTrash(gmail, messageId, accessToken)),
      )),
    );
  const count = found.filter((value) => value === wanted).length;
  const failed = found.filter((value) => value === !wanted).length;
  return {
    count,
    failed_count: failed,
    unverified_count: ids.length - count - failed,
    interrupted,
  };
}

/** 메일에 묶음 라벨과 `TRASH` 를 한 요청으로 함께 붙인다. 답을 잃어도 라벨이 무엇을 옮겼는지 남긴다. */
export async function trashBatch(
  gmail: Gmail,
  tool: string,
  ids: string[],
  accessToken: string,
) {
  const batch = batchName();
  const label = await gmail.api(
    "/labels",
    "POST",
    undefined,
    {
      name: batch,
      labelListVisibility: "labelHide",
      messageListVisibility: "hide",
    },
    accessToken,
  );
  if (typeof label.id !== "string" || !ID.test(label.id))
    throw new GmailError("GMAIL_UNAVAILABLE");
  const result = await change(
    gmail,
    tool,
    ids,
    { addLabelIds: ["TRASH", label.id], removeLabelIds: [] },
    accessToken,
  );
  return { ...result, batch };
}

/** 묶음 라벨이 붙고 아직 휴지통에 있는 메일만 되살린다. 사용자가 따로 버린 메일은 라벨이 없어 건드리지 않는다. */
export async function restoreBatch(gmail: Gmail, tool: string, batch: string) {
  if (!BATCH.test(batch)) throw new GmailError("GMAIL_INVALID_INPUT");
  const accessToken = await gmail.token();
  const label = (await gmail.labelList(accessToken)).find(
    (item) => item.name === batch,
  );
  if (!label) throw new GmailError("GMAIL_INVALID_INPUT");
  const ids = await listMessageIds(
    gmail,
    [
      ["labelIds", "TRASH"],
      ["labelIds", label.id],
      ["includeSpamTrash", "true"],
    ],
    accessToken,
  );
  if (ids.length > QUERY_MAX_MESSAGES)
    throw new GmailError("GMAIL_INVALID_INPUT");
  if (!ids.length)
    return {
      count: 0,
      failed_count: 0,
      unverified_count: 0,
      interrupted: false,
      batch,
    };
  const result = await change(
    gmail,
    tool,
    ids,
    { addLabelIds: [], removeLabelIds: ["TRASH", label.id] },
    accessToken,
  );
  return { ...result, batch };
}
