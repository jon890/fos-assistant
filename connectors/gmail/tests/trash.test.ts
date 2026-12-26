import { describe, expect, test } from "bun:test";
import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";
import { createGmailServer } from "../src/server.ts";
import {
  FakeGoogle,
  accessToken,
  credentials,
  expectFailure,
  tool,
  withMcp,
} from "./support.ts";

const root = join(import.meta.dir, "..");
const manifest = JSON.parse(readFileSync(join(root, "assistant.json"), "utf8"));

const labelRows = [
  { id: "INBOX", name: "INBOX", type: "system" },
  { id: "TRASH", name: "TRASH", type: "system" },
  { id: "SPAM", name: "SPAM", type: "system" },
  { id: "Label_7", name: "영수증", type: "user" },
];

function setup() {
  const fake = new FakeGoogle();
  fake.on("POST", "/token", { access_token: accessToken, expires_in: 3599 });
  const server = createGmailServer({
    tokenUrl: `${fake.url}/token`,
    apiBase: `${fake.url}/gmail`,
    env: credentials,
  });
  return { fake, server };
}

/** 메일 한 통의 제목 머리만 있는 metadata 응답을 대역에 둔다. */
function onSubject(
  fake: FakeGoogle,
  messageId: string,
  subject: string,
  labelIds: string[] = ["INBOX"],
) {
  fake.on("GET", `/gmail/messages/${messageId}`, {
    id: messageId,
    labelIds,
    payload: { headers: [{ name: "Subject", value: subject }] },
  });
}

describe("Gmail 휴지통 도구", () => {
  test("메일 두 통을 제목 목록과 대조한 뒤 한 번의 요청으로 휴지통에 옮긴다", async () => {
    const { fake, server } = setup();
    onSubject(fake, "m1", "광고: 겨울 할인");
    onSubject(fake, "m2", "뉴스레터 12월호");
    fake.on("POST", "/gmail/messages/batchModify", {});
    try {
      await withMcp(server, async (client) => {
        const { result, body } = await tool(client, "trash_messages", {
          message_ids: "m1, m2",
          subjects: "광고: 겨울 할인\n뉴스레터 12월호",
        });
        expect(result.isError).toBeFalsy();
        expect(body).toEqual({
          moved: true,
          count: 2,
          message_ids: ["m1", "m2"],
        });
      });
      const sent = fake.seen("POST", "/gmail/messages/batchModify");
      expect(sent).toHaveLength(1);
      expect(JSON.parse(sent[0]!.body)).toEqual({
        ids: ["m1", "m2"],
        addLabelIds: ["TRASH"],
        removeLabelIds: [],
      });
    } finally {
      fake.stop();
    }
  });

  test.each([
    ["모두 별표면", ["STARRED"], "", ["하나", "둘"]],
    ["일부만 별표면", ["INBOX", "IMPORTANT"], "", ["둘"]],
    ["include_starred 가 true 가 아니면", ["INBOX"], "false", ["둘"]],
  ])(
    "%s 아무 메일도 옮기지 않고, 옮기지 않았다는 오류와 별표 메일의 제목을 답한다",
    async (_, firstLabels, include_starred, starred) => {
      const { fake, server } = setup();
      onSubject(fake, "m1", "하나", firstLabels);
      onSubject(fake, "m2", "둘", ["INBOX", "STARRED"]);
      try {
        await withMcp(server, async (client) => {
          const { result, body } = await tool(client, "trash_messages", {
            message_ids: "m1,m2",
            subjects: "하나\n둘",
            include_starred,
          });
          // 성공으로 답하면 서버가 옮긴 것으로 기록한다.
          expect(result.isError).toBe(true);
          expect(body).toEqual({
            error: {
              code: "GMAIL_NOT_MOVED",
              reason: "starred",
              starred_count: starred.length,
              starred_subjects: starred,
            },
          });
        });
        expect(fake.seen("POST", "/gmail/messages/batchModify")).toHaveLength(
          0,
        );
      } finally {
        fake.stop();
      }
    },
  );

  test.each([
    ["별표 메일은 include_starred 가 true 이면", "STARRED", "true"],
    ["중요 표시만 있는 메일은 include_starred 없이도", "IMPORTANT", ""],
  ])("%s 옮긴다", async (_, label, include_starred) => {
    const { fake, server } = setup();
    onSubject(fake, "m1", "하나", ["INBOX", label]);
    fake.on("POST", "/gmail/messages/batchModify", {});
    try {
      await withMcp(server, async (client) => {
        const { body } = await tool(client, "trash_messages", {
          message_ids: "m1",
          subjects: "하나",
          include_starred,
        });
        expect(body).toEqual({ moved: true, count: 1, message_ids: ["m1"] });
      });
      expect(fake.seen("POST", "/gmail/messages/batchModify")).toHaveLength(1);
    } finally {
      fake.stop();
    }
  });

  test("별표 메일도 되살리기는 별표를 보지 않고 되살린다", async () => {
    const { fake, server } = setup();
    onSubject(fake, "m1", "하나", ["TRASH", "STARRED"]);
    fake.on("POST", "/gmail/messages/batchModify", {});
    try {
      await withMcp(server, async (client) => {
        const { body } = await tool(client, "restore_messages", {
          message_ids: "m1",
          subjects: "하나",
        });
        expect(body).toEqual({ count: 1, message_ids: ["m1"] });
      });
      expect(fake.seen("POST", "/gmail/messages/batchModify")).toHaveLength(1);
    } finally {
      fake.stop();
    }
  });

  test("휴지통의 메일을 되살리면 TRASH 라벨만 뗀다", async () => {
    const { fake, server } = setup();
    onSubject(fake, "m1", "광고: 겨울 할인");
    fake.on("POST", "/gmail/messages/batchModify", {});
    try {
      await withMcp(server, async (client) => {
        await tool(client, "restore_messages", {
          message_ids: "m1",
          subjects: "광고: 겨울 할인",
        });
      });
      expect(
        JSON.parse(fake.seen("POST", "/gmail/messages/batchModify")[0]!.body),
      ).toEqual({ ids: ["m1"], addLabelIds: [], removeLabelIds: ["TRASH"] });
    } finally {
      fake.stop();
    }
  });

  test.each([
    ["trash_messages", 503],
    ["restore_messages", 500],
  ])(
    "%s 가 옮기는 요청에 %d 를 받으면 됐는지 모른다고 답하고 다시 보내지 않는다",
    async (name, status) => {
      const { fake, server } = setup();
      onSubject(fake, "m1", "하나");
      fake.on("POST", "/gmail/messages/batchModify", {}, status);
      try {
        await withMcp(server, (client) =>
          expectFailure(client, "GMAIL_WRITE_UNKNOWN", name, {
            message_ids: "m1",
            subjects: "하나",
          }),
        );
        expect(fake.seen("POST", "/gmail/messages/batchModify")).toHaveLength(
          1,
        );
      } finally {
        fake.stop();
      }
    },
  );

  test("옮기기 전의 읽기가 실패하거나 Gmail 이 한도 초과로 거절하면 옮기지 않은 실패다", async () => {
    const { fake, server } = setup();
    fake.on("GET", "/gmail/messages/m1", {}, 503);
    onSubject(fake, "m2", "둘");
    fake.on("POST", "/gmail/messages/batchModify", {}, 429);
    try {
      await withMcp(server, async (client) => {
        await expectFailure(
          client,
          "GMAIL_UNAVAILABLE",
          "trash_messages",
          { message_ids: "m1", subjects: "하나" },
          true,
        );
        await expectFailure(client, "GMAIL_UNAVAILABLE", "trash_messages", {
          message_ids: "m2",
          subjects: "둘",
        });
      });
    } finally {
      fake.stop();
    }
  });

  test("답을 받지 못한 쓰기와 옮기지 않은 호출의 코드를 결과 모름과 거절로 선언한다", () => {
    expect(manifest.errors.GMAIL_WRITE_UNKNOWN).toBe("outcome_unknown");
    expect(manifest.errors.GMAIL_NOT_MOVED.category).toBe("invalid_input");
  });

  test("받은 제목이 실제 메일과 하나라도 다르면 아무 메일도 옮기지 않는다", async () => {
    const { fake, server } = setup();
    onSubject(fake, "m1", "광고: 겨울 할인");
    onSubject(fake, "m2", "가족 여행 예약 확인");
    try {
      await withMcp(server, async (client) => {
        await expectFailure(client, "GMAIL_INVALID_INPUT", "trash_messages", {
          message_ids: "m1,m2",
          subjects: "광고: 겨울 할인\n뉴스레터 12월호",
        });
      });
      expect(fake.seen("POST", "/gmail/messages/batchModify")).toHaveLength(0);
    } finally {
      fake.stop();
    }
  });

  test("제목에 줄바꿈이 섞인 메일도 제목을 한 줄로 적으면 대조를 통과해 옮긴다", async () => {
    const { fake, server } = setup();
    onSubject(fake, "m1", "광고: 겨울\r\n  할인");
    fake.on("POST", "/gmail/messages/batchModify", {});
    try {
      await withMcp(server, async (client) => {
        const { result } = await tool(client, "trash_messages", {
          message_ids: "m1",
          subjects: "광고: 겨울 할인",
        });
        expect(result.isError).toBeFalsy();
      });
      expect(fake.seen("POST", "/gmail/messages/batchModify")).toHaveLength(1);
    } finally {
      fake.stop();
    }
  });

  test.each([
    ["메일 ID 가 없다", { message_ids: "", subjects: "" }],
    ["제목 수가 메일 수와 다르다", { message_ids: "m1,m2", subjects: "하나" }],
    ["같은 메일 ID 가 두 번 있다", { message_ids: "m1,m1", subjects: "a\na" }],
    ["메일 ID 모양이 아니다", { message_ids: "../m1", subjects: "a" }],
    [
      "26통 이상을 한 번에 옮기려 한다",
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
        await withMcp(server, async (client) => {
          await expectFailure(
            client,
            "GMAIL_INVALID_INPUT",
            "trash_messages",
            args,
          );
        });
        expect(
          fake.requests.filter((request) => request.path.startsWith("/gmail")),
        ).toHaveLength(0);
      } finally {
        fake.stop();
      }
    },
  );

  test("휴지통 도구는 grant 를 닫은 WRITE 로 선언하고 안내에 승인한다고 적지 않는다", () => {
    for (const name of [
      "trash_messages",
      "trash_messages_by_query",
      "restore_messages",
    ]) {
      const declared = manifest.tools[name];
      // 카드 없이 실행된다(2026-12-22). grant false 는 작업 기록 종류를 SEND 로 남기는 지금 동작을 지킨다.
      expect(declared.risk).toBe("WRITE");
      expect(declared.grant).toBe(false);
      expect(declared.outbound).toBe(false);
      expect(declared.conversation_grant).toBeUndefined();
      expect(declared.approval).toBeUndefined();
      // 예약 작업에 여는 선언이 없으면 닫힌다.
      expect(declared.scheduled_write).toBeUndefined();
      expect(declared.summary).not.toContain("승인");
    }
  });

  test("라벨 도구로 TRASH 를 붙이는 길은 휴지통 도구가 생겨도 여전히 거절한다", async () => {
    const { fake, server } = setup();
    fake.on("GET", "/gmail/labels", { labels: labelRows });
    try {
      await withMcp(server, async (client) => {
        for (const add of ["TRASH", "trash", "Trash"]) {
          await expectFailure(client, "GMAIL_INVALID_INPUT", "modify_labels", {
            message_id: "m1",
            add_labels: add,
          });
        }
        await expectFailure(
          client,
          "GMAIL_INVALID_INPUT",
          "apply_labels_to_query",
          {
            query: "from:a@example.com",
            add_labels: "TRASH",
            expected_count: "1",
          },
        );
        await expectFailure(client, "GMAIL_INVALID_INPUT", "create_filter", {
          from: "a@example.com",
          add_labels: "TRASH",
        });
      });
      expect(fake.seen("POST", "/gmail/messages/m1/modify")).toHaveLength(0);
      expect(fake.seen("POST", "/gmail/messages/batchModify")).toHaveLength(0);
      expect(fake.seen("POST", "/gmail/settings/filters")).toHaveLength(0);
    } finally {
      fake.stop();
    }
  });

  test("영구 삭제와 스팸 처리 도구와 경로는 없다", async () => {
    await withMcp(createGmailServer({ env: {} }), async (client) => {
      const names = (await client.listTools()).tools.map((item) => item.name);
      for (const name of names) expect(name).not.toMatch(/delete_message|spam/);
    });
    const source = readdirSync(join(root, "src"))
      .filter((name) => name.endsWith(".ts"))
      .map((name) => readFileSync(join(root, "src", name), "utf8"))
      .join("\n");
    expect(source).not.toContain("batchDelete");
    expect(source).not.toMatch(/\/messages[^\n]*"DELETE"/);
    expect(source).not.toMatch(/addLabelIds:\s*\["SPAM"\]/);
  });
});
