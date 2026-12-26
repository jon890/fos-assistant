import { describe, expect, test } from "bun:test";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { selectsKind } from "../src/query-scope.ts";
import { createGmailServer } from "../src/server.ts";
import {
  FakeGoogle,
  accessToken,
  credentials,
  expectFailure,
  json,
  tool,
  withMcp,
} from "./support.ts";

const manifest = JSON.parse(
  readFileSync(join(import.meta.dir, "../assistant.json"), "utf8"),
);
const QUERY = "from:news@example.com older_than:30d";
const name = "trash_messages_by_query";
type Change = {
  ids: string[];
  addLabelIds: string[];
  removeLabelIds: string[];
};

/** 라벨을 실제로 붙이고 떼는 메일함 대역이다. 검색식은 `matched` 의 ID 를 휴지통 밖에서 고른다. */
function mailbox(matched: string[], others: string[] = ["keep"]) {
  const fake = new FakeGoogle();
  fake.on("POST", "/token", { access_token: accessToken, expires_in: 3599 });
  const mail = new Map(
    [...matched, ...others].map((id) => [id, new Set(["INBOX"])]),
  );
  const labels: { id: string; name: string; type: string }[] = [];
  const change = (body: Change, ids = body.ids) => {
    for (const id of ids) {
      for (const label of body.addLabelIds) mail.get(id)!.add(label);
      for (const label of body.removeLabelIds) mail.get(id)!.delete(label);
    }
  };
  fake.routes.set("GET /gmail/messages", ({ query }) => {
    const required = query.getAll("labelIds");
    const wanted = query.has("q") ? matched : [...mail.keys()];
    const ids = wanted.filter(
      (id) =>
        required.every((label) => mail.get(id)!.has(label)) &&
        (query.get("includeSpamTrash") === "true" ||
          !mail.get(id)!.has("TRASH")),
    );
    return json({ messages: ids.map((id) => ({ id })) });
  });
  fake.routes.set("GET /gmail/labels", () => json({ labels }));
  fake.routes.set("POST /gmail/labels", ({ body }) => {
    const label = {
      id: `Label_${labels.length + 1}`,
      name: JSON.parse(body).name,
      type: "user",
    };
    labels.push(label);
    return json(label);
  });
  fake.routes.set("POST /gmail/messages/batchModify", ({ body }) => {
    change(JSON.parse(body));
    return new Response(null, { status: 204 });
  });
  for (const id of mail.keys())
    fake.routes.set(`GET /gmail/messages/${id}`, () =>
      json({
        id,
        labelIds: [...mail.get(id)!],
        payload: { headers: [{ name: "Subject", value: `제목 ${id}` }] },
      }),
    );
  const server = () =>
    createGmailServer({
      tokenUrl: `${fake.url}/token`,
      apiBase: `${fake.url}/gmail`,
      env: credentials,
    });
  const trashed = () =>
    [...mail].filter(([, set]) => set.has("TRASH")).map(([id]) => id);
  const writes = () =>
    fake.requests.filter(
      (request) => request.method !== "GET" && request.path !== "/token",
    );
  return { fake, mail, labels, change, server, trashed, writes };
}

const many = (count: number) =>
  Array.from({ length: count }, (_, index) => `m${index}`);

describe("검색식으로 휴지통에 옮기기", () => {
  test("센 수가 맞으면 500통을 한 요청으로 옮기고 묶음 라벨을 함께 붙인다", async () => {
    const box = mailbox(many(500));
    try {
      await withMcp(box.server(), async (client) => {
        const { body } = await tool(client, name, {
          query: QUERY,
          expected_count: "500",
        });
        expect(body).toEqual({
          count: 500,
          failed_count: 0,
          unverified_count: 0,
          interrupted: false,
          batch: expect.stringMatching(/^비서휴지통-\d{8}-\d{6}-[0-9a-f]{4}$/),
        });
        expect(box.labels[0]!.name).toBe(body.batch as string);
      });
      const sent = box.fake.seen("POST", "/gmail/messages/batchModify");
      expect(sent).toHaveLength(1);
      expect(JSON.parse(sent[0]!.body)).toEqual({
        ids: many(500),
        addLabelIds: ["TRASH", "Label_1"],
        removeLabelIds: [],
      });
      expect(box.mail.get("keep")!.has("TRASH")).toBe(false);
    } finally {
      box.fake.stop();
    }
  });

  test("대상 수가 다르면 라벨도 만들지 않고 지금 수를 돌려준다", async () => {
    const box = mailbox(many(3));
    try {
      await withMcp(box.server(), async (client) => {
        const { result, body } = await tool(client, name, {
          query: QUERY,
          expected_count: "2",
        });
        expect(result.isError).toBe(true);
        expect(body).toEqual({
          error: { code: "GMAIL_TARGET_COUNT_CHANGED", actual_count: 3 },
        });
      });
      expect(box.writes()).toHaveLength(0);
    } finally {
      box.fake.stop();
    }
  });

  test("501통이면 센 수를 500으로 적어도 옮기지 않는다", async () => {
    const box = mailbox(many(501));
    try {
      await withMcp(box.server(), (client) =>
        expectFailure(client, "GMAIL_INVALID_INPUT", name, {
          query: QUERY,
          expected_count: "500",
        }),
      );
      expect(box.writes()).toHaveLength(0);
    } finally {
      box.fake.stop();
    }
  });

  test("대상이 없고 센 수도 0이면 쓰지 않고 묶음 없이 끝난다", async () => {
    const box = mailbox([]);
    try {
      await withMcp(box.server(), async (client) => {
        const { body } = await tool(client, name, {
          query: QUERY,
          expected_count: "0",
        });
        expect(body).toMatchObject({ count: 0, batch: null });
      });
      expect(box.writes()).toHaveLength(0);
    } finally {
      box.fake.stop();
    }
  });

  test.each([
    ["GMAIL_INVALID_INPUT", "", "1"],
    ["GMAIL_INVALID_INPUT", "   ", "1"],
    ["GMAIL_INVALID_INPUT", QUERY, ""],
    ["GMAIL_INVALID_INPUT", QUERY, "501"],
    ["GMAIL_QUERY_TOO_BROAD", "in:inbox", "1"],
  ])(
    "%s: 검색식 '%s' 와 수 '%s' 는 Gmail 을 부르기 전에 거절한다",
    async (code, query, expected_count) => {
      const box = mailbox(many(1));
      try {
        await withMcp(box.server(), (client) =>
          expectFailure(client, code, name, { query, expected_count }),
        );
        expect(box.fake.requests).toHaveLength(0);
      } finally {
        box.fake.stop();
      }
    },
  );

  test("글자로는 조건이 있어도 메일함 전체가 대상이면 옮기지 않는다", async () => {
    const box = mailbox(many(4), []);
    try {
      await withMcp(box.server(), (client) =>
        expectFailure(client, "GMAIL_QUERY_TOO_BROAD", name, {
          query: "larger:1",
          expected_count: "4",
        }),
      );
      expect(box.writes()).toHaveLength(0);
    } finally {
      box.fake.stop();
    }
  });

  test("일부만 옮기고 끊기면 다시 보내지 않고 옮긴 수와 묶음을 알려, 남은 묶음을 되살릴 수 있다", async () => {
    const box = mailbox(many(7));
    const normal = box.fake.routes.get("POST /gmail/messages/batchModify")!;
    box.fake.routes.set("POST /gmail/messages/batchModify", ({ body }) => {
      const sent = JSON.parse(body) as Change;
      box.change(sent, sent.ids.slice(0, 3));
      return new Response(null, { status: 503 });
    });
    try {
      let batch = "";
      await withMcp(box.server(), async (client) => {
        const { result, body } = await tool(client, name, {
          query: QUERY,
          expected_count: "7",
        });
        expect(result.isError).toBeFalsy();
        expect(body).toMatchObject({
          count: 3,
          failed_count: 4,
          unverified_count: 0,
          interrupted: true,
        });
        batch = body.batch as string;
      });
      expect(box.fake.seen("POST", "/gmail/messages/batchModify")).toHaveLength(
        1,
      );
      box.fake.routes.set("POST /gmail/messages/batchModify", normal);
      await withMcp(box.server(), async (client) => {
        const { body } = await tool(client, "restore_messages", { batch });
        expect(body).toMatchObject({ count: 3, interrupted: false, batch });
      });
      expect(box.trashed()).toEqual([]);
    } finally {
      box.fake.stop();
    }
  });

  test("옮긴 뒤 상태를 읽지 못한 메일은 옮겼다고 하지 않고 확인하지 못한 수로 센다", async () => {
    const box = mailbox(many(3));
    box.fake.on("GET", "/gmail/messages/m1", { id: "other" });
    box.fake.on("GET", "/gmail/messages/m2", {}, 404);
    try {
      await withMcp(box.server(), async (client) => {
        const { body } = await tool(client, name, {
          query: QUERY,
          expected_count: "3",
        });
        expect(body).toMatchObject({
          count: 1,
          failed_count: 0,
          unverified_count: 2,
        });
      });
    } finally {
      box.fake.stop();
    }
  });

  test("Gmail 이 요청을 거절하면 옮긴 것이 없으므로 오류로 끝난다", async () => {
    const box = mailbox(many(2));
    box.fake.on("POST", "/gmail/messages/batchModify", {}, 403);
    try {
      await withMcp(box.server(), (client) =>
        expectFailure(client, "GMAIL_FORBIDDEN", name, {
          query: QUERY,
          expected_count: "2",
        }),
      );
      expect(box.trashed()).toEqual([]);
    } finally {
      box.fake.stop();
    }
  });

  test("묶음 라벨을 만들지 못하면 옮기지 않는다", async () => {
    const box = mailbox(many(2));
    box.fake.on("POST", "/gmail/labels", {}, 500);
    try {
      await withMcp(box.server(), (client) =>
        expectFailure(client, "GMAIL_UNAVAILABLE", name, {
          query: QUERY,
          expected_count: "2",
        }),
      );
      expect(box.fake.seen("POST", "/gmail/messages/batchModify")).toHaveLength(
        0,
      );
    } finally {
      box.fake.stop();
    }
  });
});

describe("묶음으로 되살리기", () => {
  test("그 묶음만 되살리고 다른 묶음과 사용자가 따로 버린 메일은 둔다", async () => {
    const box = mailbox(many(30), ["keep", "mine"]);
    box.mail.get("mine")!.add("TRASH");
    try {
      await withMcp(box.server(), async (client) => {
        const { body } = await tool(client, name, {
          query: QUERY,
          expected_count: "30",
        });
        box.labels.push({
          id: "Label_9",
          name: "비서휴지통-20261201-010203-abcd",
          type: "user",
        });
        box.mail.set("old", new Set(["TRASH", "Label_9"]));
        const restored = await tool(client, "restore_messages", {
          batch: body.batch,
        });
        expect(restored.body).toEqual({
          count: 30,
          failed_count: 0,
          unverified_count: 0,
          interrupted: false,
          batch: body.batch,
        });
        // 같은 묶음을 다시 되살려도 바꿀 것이 없다.
        expect(
          (await tool(client, "restore_messages", { batch: body.batch })).body,
        ).toMatchObject({ count: 0 });
      });
      expect(box.trashed()).toEqual(["mine", "old"]);
      expect([...box.mail.get("m0")!]).toEqual(["INBOX"]);
    } finally {
      box.fake.stop();
    }
  });

  test.each([
    ["묶음 이름이 아니다", { batch: "영수증" }],
    ["없는 묶음이다", { batch: "비서휴지통-20261201-010203-abcd" }],
    [
      "묶음과 목록을 함께 줬다",
      {
        batch: "비서휴지통-20261201-010203-abcd",
        message_ids: "m0",
        subjects: "제목 m0",
      },
    ],
  ])("%s: 되살리지 않고 거절한다", async (_, args) => {
    const box = mailbox(many(1));
    box.labels.push({ id: "Label_7", name: "영수증", type: "user" });
    try {
      await withMcp(box.server(), (client) =>
        expectFailure(client, "GMAIL_INVALID_INPUT", "restore_messages", args),
      );
      expect(box.writes()).toHaveLength(0);
    } finally {
      box.fake.stop();
    }
  });
});

describe("메일 수 세기", () => {
  test("수를 세고 처음부터 끝까지 고르게 고른 10통의 제목을 준다", async () => {
    const box = mailbox(many(100));
    try {
      await withMcp(box.server(), async (client) => {
        const { body } = await tool(client, "count_messages", { query: QUERY });
        expect(body).toMatchObject({
          query: QUERY,
          count: 100,
          more_than_count: false,
        });
        const subjects = (body.samples as { subject: string }[]).map(
          (item) => item.subject,
        );
        expect(subjects).toHaveLength(10);
        expect(subjects[0]).toBe("제목 m0");
        expect(subjects[9]).toBe("제목 m99");
      });
      expect(box.writes()).toHaveLength(0);
    } finally {
      box.fake.stop();
    }
  });

  test("500통을 넘으면 500까지 세고 더 있다고 알리며, 빈 검색식은 거절한다", async () => {
    const box = mailbox(many(501));
    try {
      await withMcp(box.server(), async (client) => {
        expect(
          (await tool(client, "count_messages", { query: QUERY })).body,
        ).toMatchObject({ count: 500, more_than_count: true });
        await expectFailure(client, "GMAIL_INVALID_INPUT", "count_messages", {
          query: " ",
        });
      });
    } finally {
      box.fake.stop();
    }
  });
});

test.each([
  "from:a@example.com",
  "in:inbox from:a@example.com is:unread",
  "in:inbox (from:a@example.com OR from:b@example.com) older_than:1y",
  "{from:a@example.com from:b@example.com}",
  "from:(a@example.com OR b@example.com)",
  'subject:"주간 소식" -is:starred',
  "category:promotions -in:trash",
  "-(from:a@example.com OR in:trash) 광고",
])("종류를 고르는 검색식이다: %s", (query) => {
  expect(selectsKind(query)).toBe(true);
});

test.each([
  "in:inbox",
  "in:anywhere",
  "is:read",
  "label:inbox",
  'label:"inbox"',
  "in:(inbox)",
  "*",
  "-from:a@example.com",
  "in:inbox -from:a@example.com",
  "-(from:a@example.com)",
  "from:(-a@example.com)",
  "from:a@example.com OR in:inbox",
  "from:a@example.com in:inbox OR in:sent",
  "{from:a@example.com in:inbox}",
  "from:a@example.com OR -from:a@example.com",
  "from:a@example.com | in:inbox",
  "in:anywhere from:a@example.com",
  "in:trash from:a@example.com",
  "in:(spam) from:a@example.com",
  "(from:a@example.com",
  "from:a@example.com)",
  'subject:"주간',
  "subject:",
])("메일함 전체를 뜻하거나 휴지통을 포함하는 검색식이다: %s", (query) => {
  expect(selectsKind(query)).toBe(false);
});

test("새 도구의 위험도와 승인 선언은 trash_messages 와 같고 예약 작업에 열지 않는다", () => {
  const policy = ({
    risk,
    grant,
    outbound,
    approval,
    conversation_grant,
    scheduled_write,
  }: Record<string, unknown>) => ({
    risk,
    grant,
    outbound,
    approval,
    conversation_grant,
    scheduled_write,
  });
  expect(policy(manifest.tools[name])).toEqual(
    policy(manifest.tools.trash_messages),
  );
  expect(manifest.tools[name].scheduled_write).toBeUndefined();
});
