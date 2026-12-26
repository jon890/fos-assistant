import { describe, expect, test } from "bun:test";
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

const NAME = "trash_messages_by_query";
const BATCH = "/gmail/messages/batchModify";
const QUERY = "category:promotions older_than:1y";

interface Mail {
  id: string;
  from: string;
  subject: string;
  labels?: string[];
}

const mails = (count: number, from = "가게 <shop@example.com>"): Mail[] =>
  Array.from({ length: count }, (_, index) => ({
    id: `m${index}`,
    from,
    subject: `광고 ${index}`,
  }));

/** 검색식, 라벨, `from:` 을 가려 답하는 메일함 대역이다. 한 쪽에 `pageSize` 통씩 준다. */
function setup(mailbox: Mail[], pageSize = 500) {
  const fake = new FakeGoogle();
  fake.on("POST", "/token", { access_token: accessToken, expires_in: 3599 });
  fake.on("POST", BATCH, {});
  fake.routes.set("GET /gmail/messages", (request) => {
    const q = request.query.get("q") ?? "";
    const label = request.query.get("labelIds");
    const sender = / from:(\S+)$/.exec(q)?.[1];
    expect(q).toBe(sender ? `(${QUERY}) from:${sender}` : QUERY);
    const found = mailbox.filter(
      (mail) =>
        (!label || mail.labels?.includes(label)) &&
        (!sender || mail.from.includes(sender)),
    );
    const start = Number(request.query.get("pageToken") ?? 0);
    const end = start + pageSize;
    return json({
      ...(found.length
        ? { messages: found.slice(start, end).map(({ id }) => ({ id })) }
        : {}),
      ...(end < found.length ? { nextPageToken: String(end) } : {}),
    });
  });
  for (const mail of mailbox)
    fake.on("GET", `/gmail/messages/${mail.id}`, {
      id: mail.id,
      payload: {
        headers: [
          { name: "From", value: mail.from },
          { name: "Subject", value: mail.subject },
        ],
      },
    });
  const server = createGmailServer({
    tokenUrl: `${fake.url}/token`,
    apiBase: `${fake.url}/gmail`,
    env: credentials,
  });
  return { fake, server };
}

/** `failAt` 번째 묶음에서 `status` 로 답한다. */
function failBatch(fake: FakeGoogle, failAt: number, status: number) {
  let calls = 0;
  fake.routes.set(`POST ${BATCH}`, () =>
    ++calls === failAt ? json({ error: {} }, status) : json({}),
  );
}

const batches = (fake: FakeGoogle) =>
  fake.seen("POST", BATCH).map((request) => JSON.parse(request.body));

describe("검색식으로 휴지통에 옮기기", () => {
  test("센 수가 맞으면 옮기고 보낸 사람별 수와 제목, 되살릴 번호를 돌려준다", async () => {
    const mailbox = [
      ...mails(6),
      { id: "n1", from: "news@example.net", subject: "소식" },
    ];
    const { fake, server } = setup(mailbox);
    try {
      await withMcp(server, async (client) => {
        const { result, body } = await tool(client, NAME, {
          query: QUERY,
          expected_count: "7",
        });
        expect(result.isError).toBeFalsy();
        expect(body).toEqual({
          complete: true,
          count: 7,
          matched_count: 7,
          skipped_count: 0,
          skipped_by_label: {},
          senders: [
            { from: "가게 <shop@example.com>", count: 6 },
            { from: "news@example.net", count: 1 },
          ],
          other_senders_count: 0,
          sample_subjects: ["광고 0", "광고 1", "광고 2", "광고 3", "광고 4"],
          message_ids: "m0,m1,m2,m3,m4,m5,n1",
          notice: expect.any(String),
        });
      });
      expect(batches(fake)).toEqual([
        {
          ids: ["m0", "m1", "m2", "m3", "m4", "m5", "n1"],
          addLabelIds: ["TRASH"],
          removeLabelIds: [],
        },
      ]);
    } finally {
      fake.stop();
    }
  });

  test.each([
    ["센 수가 다르면", "2"],
    ["수를 몰라 0 을 넣으면", "0"],
  ])("%s 아무것도 옮기지 않고 지금 수를 알려 준다", async (_, expected) => {
    const { fake, server } = setup(mails(3));
    try {
      await withMcp(server, async (client) => {
        const { result, body } = await tool(client, NAME, {
          query: QUERY,
          expected_count: expected,
        });
        expect(result.isError).toBe(true);
        expect(body).toEqual({
          error: { code: "GMAIL_TARGET_COUNT_CHANGED", actual_count: 3 },
        });
      });
      expect(batches(fake)).toHaveLength(0);
    } finally {
      fake.stop();
    }
  });

  test("여러 쪽의 500통은 모두 옮기고 501통은 아무것도 옮기지 않는다", async () => {
    const exact = setup(mails(500), 200);
    try {
      await withMcp(exact.server, async (client) => {
        const { body } = await tool(client, NAME, {
          query: QUERY,
          expected_count: "500",
        });
        expect(body.complete).toBe(true);
        expect(body.count).toBe(500);
        expect(body.senders).toEqual([
          { from: "가게 <shop@example.com>", count: 500 },
        ]);
      });
      expect(batches(exact.fake).flatMap((batch) => batch.ids)).toEqual(
        mails(500).map((mail) => mail.id),
      );
      // 메일을 하나씩 읽으면 Gmail 의 분당 사용자 한도를 넘는다.
      expect(
        exact.fake.requests.filter((request) =>
          /^\/gmail\/messages\/m/.test(request.path),
        ),
      ).toHaveLength(5);
    } finally {
      exact.fake.stop();
    }

    const over = setup(mails(501), 200);
    try {
      await withMcp(over.server, (client) =>
        expectFailure(client, "GMAIL_INVALID_INPUT", NAME, {
          query: QUERY,
          expected_count: "500",
        }),
      );
      expect(batches(over.fake)).toHaveLength(0);
    } finally {
      over.fake.stop();
    }
  });

  test("별표, 중요, 보낸 메일, 임시보관 메일과 이미 휴지통이나 스팸에 있는 메일은 빼고 뺀 수를 돌려준다", async () => {
    const mailbox = mails(8);
    mailbox[1]!.labels = ["STARRED", "IMPORTANT"];
    mailbox[2]!.labels = ["IMPORTANT"];
    mailbox[3]!.labels = ["SENT"];
    mailbox[4]!.labels = ["DRAFT"];
    mailbox[5]!.labels = ["TRASH"];
    mailbox[6]!.labels = ["SPAM"];
    const { fake, server } = setup(mailbox);
    try {
      await withMcp(server, async (client) => {
        const { body } = await tool(client, NAME, {
          query: QUERY,
          expected_count: "8",
        });
        expect(body).toMatchObject({
          complete: true,
          count: 2,
          matched_count: 8,
          skipped_count: 6,
          skipped_by_label: {
            STARRED: 1,
            IMPORTANT: 1,
            SENT: 1,
            DRAFT: 1,
            TRASH: 1,
            SPAM: 1,
          },
          senders: [{ from: "가게 <shop@example.com>", count: 2 }],
          message_ids: "m0,m7",
        });
      });
      expect(batches(fake)[0].ids).toEqual(["m0", "m7"]);
    } finally {
      fake.stop();
    }
  });

  test("걸린 메일이 모두 뺄 메일이면 쓰기 없이 0통으로 끝난다", async () => {
    const { fake, server } = setup([{ ...mails(1)[0]!, labels: ["STARRED"] }]);
    try {
      await withMcp(server, async (client) => {
        const { body } = await tool(client, NAME, {
          query: QUERY,
          expected_count: "1",
        });
        expect(body).toMatchObject({
          complete: true,
          count: 0,
          skipped_count: 1,
          message_ids: "",
        });
      });
      expect(batches(fake)).toHaveLength(0);
    } finally {
      fake.stop();
    }
  });

  test("보낸 사람이 상한을 넘으면 남은 메일 수를 따로 돌려준다", async () => {
    const { fake, server } = setup(
      Array.from({ length: 33 }, (_, index) => ({
        id: `m${index}`,
        from: `s${index}@example.com`,
        subject: `광고 ${index}`,
      })),
    );
    try {
      await withMcp(server, async (client) => {
        const { body } = await tool(client, NAME, {
          query: QUERY,
          expected_count: "33",
        });
        expect(body.count).toBe(33);
        expect(body.senders).toHaveLength(30);
        expect(body.other_senders_count).toBe(3);
      });
    } finally {
      fake.stop();
    }
  });

  test.each([
    ["답을 모르면", 503, 100, 50],
    ["거절이 확실하면", 401, 0, 150],
  ])(
    "둘째 묶음이 실패하고 %s 옮긴 수와 모르는 수를 사실대로 돌려주고 멈춘다",
    async (_, status, unconfirmed, untouched) => {
      const { fake, server } = setup(mails(250));
      failBatch(fake, 2, status);
      try {
        await withMcp(server, async (client) => {
          const { result, body } = await tool(client, NAME, {
            query: QUERY,
            expected_count: "250",
          });
          expect(result.isError).toBeFalsy();
          expect(body).toMatchObject({
            complete: false,
            count: 100,
            senders: [{ from: "가게 <shop@example.com>", count: 100 }],
            unconfirmed_count: unconfirmed,
            not_moved_count: untouched,
          });
          expect(String(body.message_ids).split(",")).toHaveLength(100);
        });
        expect(batches(fake)).toHaveLength(2);
      } finally {
        fake.stop();
      }
    },
  );

  test("첫 묶음을 Gmail 이 거절하면 오류로 끝나고, 답을 모르면 0통과 모르는 수를 돌려준다", async () => {
    const refused = setup(mails(3));
    failBatch(refused.fake, 1, 403);
    try {
      await withMcp(refused.server, (client) =>
        expectFailure(client, "GMAIL_FORBIDDEN", NAME, {
          query: QUERY,
          expected_count: "3",
        }),
      );
    } finally {
      refused.fake.stop();
    }
    const unknown = setup(mails(3));
    failBatch(unknown.fake, 1, 500);
    try {
      await withMcp(unknown.server, async (client) => {
        const { body } = await tool(client, NAME, {
          query: QUERY,
          expected_count: "3",
        });
        expect(body).toMatchObject({
          complete: false,
          count: 0,
          senders: [],
          sample_subjects: [],
          unconfirmed_message_ids: "m0,m1,m2",
          not_moved_count: 0,
        });
      });
    } finally {
      unknown.fake.stop();
    }
  });

  test("옮기기 전의 읽기가 실패하면 아무것도 옮기지 않는다", async () => {
    const { fake, server } = setup(mails(3));
    fake.on("GET", "/gmail/messages/m1", {}, 403);
    try {
      await withMcp(server, (client) =>
        expectFailure(client, "GMAIL_FORBIDDEN", NAME, {
          query: QUERY,
          expected_count: "3",
        }),
      );
      expect(batches(fake)).toHaveLength(0);
    } finally {
      fake.stop();
    }
  });

  test.each([
    ["검색식이 비었다", { query: " ", expected_count: "1" }],
    ["센 수가 없다", { query: QUERY }],
    ["센 수가 상한을 넘는다", { query: QUERY, expected_count: "501" }],
  ])("입력이 틀리면(%s) 요청 없이 거절한다", async (_, args) => {
    const { fake, server } = setup([]);
    try {
      await withMcp(server, (client) =>
        expectFailure(client, "GMAIL_INVALID_INPUT", NAME, args),
      );
      expect(fake.requests).toHaveLength(0);
    } finally {
      fake.stop();
    }
  });
});

describe("검색식으로 옮긴 묶음 되살리기", () => {
  test("옮긴 결과의 번호와 수를 그대로 넣으면 제목 없이 같은 메일만 되살린다", async () => {
    const { fake, server } = setup(mails(250));
    try {
      await withMcp(server, async (client) => {
        const moved = await tool(client, NAME, {
          query: QUERY,
          expected_count: "250",
        });
        const { body } = await tool(client, "restore_messages", {
          message_ids: moved.body.message_ids,
          expected_count: String(moved.body.count),
        });
        expect(body).toEqual({ complete: true, count: 250 });
      });
      const sent = batches(fake);
      const restored = sent.slice(sent.length / 2);
      expect(restored.flatMap((batch) => batch.ids)).toEqual(
        mails(250).map((mail) => mail.id),
      );
      for (const batch of restored)
        expect(batch).toMatchObject({
          addLabelIds: [],
          removeLabelIds: ["TRASH"],
        });
    } finally {
      fake.stop();
    }
  });

  test("중간 묶음이 실패하면 남은 번호를 돌려준다", async () => {
    const ids = mails(150).map((mail) => mail.id);
    const { fake, server } = setup([]);
    failBatch(fake, 2, 503);
    try {
      await withMcp(server, async (client) => {
        const { body } = await tool(client, "restore_messages", {
          message_ids: ids.join(","),
          expected_count: "150",
        });
        expect(body).toEqual({
          complete: false,
          count: 100,
          unconfirmed_count: 50,
          remaining_count: 50,
          remaining_message_ids: ids.slice(100).join(","),
        });
      });
    } finally {
      fake.stop();
    }
  });

  test.each([
    ["번호가 빠졌다", { message_ids: "m1", expected_count: "2" }],
    ["번호가 겹친다", { message_ids: "m1,m1", expected_count: "2" }],
    ["번호가 없다", { message_ids: "", expected_count: "0" }],
    [
      "501통이다",
      {
        message_ids: mails(501)
          .map((mail) => mail.id)
          .join(","),
        expected_count: "501",
      },
    ],
    [
      "제목을 함께 넣었다",
      { message_ids: "m1", expected_count: "1", subjects: "광고" },
    ],
  ])("묶음이 온전하지 않으면(%s) 요청 없이 거절한다", async (_, args) => {
    const { fake, server } = setup([]);
    try {
      await withMcp(server, (client) =>
        expectFailure(client, "GMAIL_INVALID_INPUT", "restore_messages", args),
      );
      expect(fake.requests).toHaveLength(0);
    } finally {
      fake.stop();
    }
  });
});
