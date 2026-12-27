import { expect, test } from "bun:test";
import { createGmailServer } from "../src/server.ts";
import { withMcp } from "./support.ts";

const WRITE = { readOnlyHint: false, destructiveHint: false };
const SEND = { ...WRITE, openWorldHint: true };

// 표시를 모두 적어 둔다. 쓰기 도구를 더하면 이 테스트가 실패해 되돌릴 수 있는 쓰기인지 정하게 한다.
test("쓰기 도구는 되돌릴 수 없는지와 밖으로 나가는지를 표시한다", async () => {
  await withMcp(createGmailServer({ env: {} }), async (client) => {
    const writes = (await client.listTools()).tools.filter(
      (tool) => !tool.annotations?.readOnlyHint,
    );
    expect(
      Object.fromEntries(writes.map((tool) => [tool.name, tool.annotations])),
    ).toEqual({
      create_draft: WRITE,
      modify_labels: WRITE,
      send_message: SEND,
      reply_to_message: SEND,
      create_label: WRITE,
      update_label: WRITE,
      create_filter: WRITE,
      delete_filter: { ...WRITE, destructiveHint: true },
      apply_labels_to_query: WRITE,
      trash_messages: WRITE,
      trash_messages_by_query: WRITE,
      restore_messages: WRITE,
      send_file_to_self: SEND,
    });
  });
});
