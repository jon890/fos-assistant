import { describe, expect, test } from "bun:test";
import { createGmailServer } from "../src/server.ts";
import {
  FakeGoogle,
  accessToken,
  credentials,
  expectFailure,
  tool,
  withMcp,
} from "./support.ts";

function setup(subjects: Record<string, string> = {}) {
  const fake = new FakeGoogle();
  fake.on("POST", "/token", { access_token: accessToken, expires_in: 3599 });
  fake.on("GET", "/gmail/labels", {
    labels: [
      { id: "INBOX", name: "INBOX", type: "system" },
      { id: "Label_7", name: "영수증", type: "user" },
    ],
  });
  for (const [messageId, subject] of Object.entries(subjects))
    fake.on("GET", `/gmail/messages/${messageId}`, {
      id: messageId,
      labelIds: ["INBOX"],
      payload: { headers: [{ name: "Subject", value: subject }] },
    });
  const server = createGmailServer({
    tokenUrl: `${fake.url}/token`,
    apiBase: `${fake.url}/gmail`,
    env: credentials,
  });
  return { fake, server };
}

describe("고른 메일의 라벨 바꾸기", () => {
  test("25통까지 제목을 대조한 뒤 한 번의 요청으로 라벨을 바꾸고 수와 번호를 답한다", async () => {
    const ids = Array.from({ length: 25 }, (_, index) => `m${index}`);
    const { fake, server } = setup(
      Object.fromEntries(ids.map((id) => [id, `제목 ${id}`])),
    );
    fake.on("POST", "/gmail/messages/batchModify", {});
    try {
      await withMcp(server, async (client) => {
        const { result, body } = await tool(client, "modify_labels", {
          message_ids: ids.join(", "),
          subjects: ids.map((id) => `제목 ${id}`).join("\n"),
          add_labels: "영수증",
          remove_labels: "INBOX",
        });
        expect(result.isError).toBeFalsy();
        expect(body).toEqual({ count: 25, message_ids: ids });
      });
      const sent = fake.seen("POST", "/gmail/messages/batchModify");
      expect(sent.map((request) => JSON.parse(request.body))).toEqual([
        { ids, addLabelIds: ["Label_7"], removeLabelIds: ["INBOX"] },
      ]);
    } finally {
      fake.stop();
    }
  });

  test("제목이 다른 메일이 하나라도 섞이면 아무 메일도 바꾸지 않는다", async () => {
    const { fake, server } = setup({
      m1: "광고: 겨울 할인",
      m2: "여행 예약 확인",
    });
    try {
      await withMcp(server, (client) =>
        expectFailure(client, "GMAIL_INVALID_INPUT", "modify_labels", {
          message_ids: "m1,m2",
          subjects: "광고: 겨울 할인\n뉴스레터 12월호",
          remove_labels: "INBOX",
        }),
      );
      expect(fake.seen("GET", "/gmail/messages/m2")).toHaveLength(1);
      expect(fake.seen("POST", "/gmail/messages/batchModify")).toHaveLength(0);
    } finally {
      fake.stop();
    }
  });

  test.each([
    ["번호보다 제목이 적다", { message_ids: "m1,m2", subjects: "하나" }],
    ["번호보다 제목이 많다", { message_ids: "m1", subjects: "하나\n둘" }],
    ["같은 번호가 두 번 있다", { message_ids: "m1,m1", subjects: "a\na" }],
    ["옛 인자로 한 통만 받는다", { message_id: "m1" }],
    [
      "25통을 넘는다",
      {
        message_ids: Array.from({ length: 26 }, (_, i) => `m${i}`).join(","),
        subjects: Array.from({ length: 26 }, () => "a").join("\n"),
      },
    ],
  ])(
    "입력이 틀리면(%s) Gmail 에 아무것도 요청하지 않고 거절한다",
    async (_, args) => {
      const { fake, server } = setup();
      try {
        await withMcp(server, (client) =>
          expectFailure(client, "GMAIL_INVALID_INPUT", "modify_labels", {
            ...args,
            remove_labels: "INBOX",
          }),
        );
        expect(
          fake.requests.filter((request) => request.path.startsWith("/gmail")),
        ).toHaveLength(0);
      } finally {
        fake.stop();
      }
    },
  );

  test("바꾸는 요청에 5xx 를 받으면 됐는지 모른다고 답하고 다시 보내지 않는다", async () => {
    const { fake, server } = setup({ m1: "하나" });
    fake.on("POST", "/gmail/messages/batchModify", {}, 503);
    try {
      await withMcp(server, (client) =>
        expectFailure(client, "GMAIL_WRITE_UNKNOWN", "modify_labels", {
          message_ids: "m1",
          subjects: "하나",
          remove_labels: "INBOX",
        }),
      );
      expect(fake.seen("POST", "/gmail/messages/batchModify")).toHaveLength(1);
    } finally {
      fake.stop();
    }
  });
});
