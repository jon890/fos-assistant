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
/** 서버가 이미 휴지통이나 스팸에 있는 메일을 빼고 부르는 검색식이다. */
const SCOPED = `(${QUERY}) -in:trash -in:spam`;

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
    expect(q).toBe(sender ? `${SCOPED} from:${sender}` : SCOPED);
    const found = mailbox.filter(
      (mail) =>
        !mail.labels?.some((name) => name === "TRASH" || name === "SPAM") &&
        (!label || mail.labels?.includes(label)) &&
        (!sender || mail.from.toLowerCase().includes(sender)),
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

/** 수만 세라는 호출(`0`)은 결과로, 옮기라는 호출이 옮기지 않은 것은 오류로 답한다. */
function expectNotMoved(
  result: { [key: string]: unknown },
  body: unknown,
  expected: string,
  fields: Record<string, unknown>,
) {
  if (expected === "0") {
    expect(result.isError).toBeFalsy();
    expect(body).toEqual({ moved: false, ...fields });
    return;
  }
  expect(result.isError).toBe(true);
  expect(body).toEqual({ error: { code: "GMAIL_NOT_MOVED", ...fields } });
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
          moved: true,
          complete: true,
          count: 7,
          matched_count: 7,
          skipped_count: 0,
          skipped_by_label: {},
          senders: [
            { address: "shop@example.com", count: 6 },
            { address: "news@example.net", count: 1 },
          ],
          other_senders_count: 0,
          sample_subjects: ["광고 0", "광고 1", "광고 2", "광고 3", "광고 4"],
          message_ids: "m0,m1,m2,m3,m4,m5,n1",
          batch_hash: expect.stringMatching(/^[0-9a-f]{12}$/),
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
    ["수를 몰라 0 을 넣으면", 3, "0", "count_only"],
    ["0 을 넣었는데 걸린 메일이 없으면", 0, "0", "count_only"],
    ["센 수보다 늘었으면", 3, "2", "count_changed"],
    ["센 수보다 줄었으면", 3, "501", "count_changed"],
  ])(
    "%s 옮기지 않았다는 것과 지금 수를 답하고, 옮기라는 호출이었으면 오류다",
    async (_, found, expected, reason) => {
      const { fake, server } = setup(mails(found));
      try {
        await withMcp(server, async (client) => {
          const { result, body } = await tool(client, NAME, {
            query: QUERY,
            expected_count: expected,
          });
          // 번호와 해시가 없어 옮긴 결과로 착각하지 않는다.
          expectNotMoved(result, body, expected, {
            reason,
            matched_count: found,
            matched_count_is_minimum: false,
            over_limit: false,
            max_count: 500,
          });
        });
        expect(batches(fake)).toHaveLength(0);
      } finally {
        fake.stop();
      }
    },
  );

  test.each([
    ["0", 501, 501, false],
    ["501", 501, 501, false],
    ["500", 900, 600, true],
    ["1200", 900, 600, true],
  ])(
    "센 수가 %s 이고 대상이 %d통이면 상한을 넘었다고 답하고, 옮기라는 호출이었으면 오류다",
    async (expected, found, counted, minimum) => {
      const { fake, server } = setup(mails(found), 200);
      try {
        await withMcp(server, async (client) => {
          const { result, body } = await tool(client, NAME, {
            query: QUERY,
            expected_count: expected,
          });
          expectNotMoved(result, body, expected, {
            reason: "over_limit",
            matched_count: counted,
            matched_count_is_minimum: minimum,
            over_limit: true,
            max_count: 500,
          });
        });
        expect(batches(fake)).toHaveLength(0);
      } finally {
        fake.stop();
      }
    },
  );

  test("여러 쪽의 500통은 모두 옮긴다", async () => {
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
          { address: "shop@example.com", count: 500 },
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
  });

  test("별표, 중요, 보낸 메일, 임시보관 메일은 빼고 뺀 수를 돌려주며, 이미 휴지통이나 스팸에 있는 메일은 세지 않는다", async () => {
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
          expected_count: "6",
        });
        expect(body).toMatchObject({
          complete: true,
          count: 2,
          matched_count: 6,
          skipped_count: 4,
          skipped_by_label: {
            STARRED: 1,
            IMPORTANT: 1,
            SENT: 1,
            DRAFT: 1,
          },
          senders: [{ address: "shop@example.com", count: 2 }],
          message_ids: "m0,m7",
        });
      });
      expect(batches(fake)[0].ids).toEqual(["m0", "m7"]);
    } finally {
      fake.stop();
    }
  });

  test("걸린 메일이 모두 뺄 메일이면 쓰기 없이 옮기지 않았다고 답한다", async () => {
    const { fake, server } = setup([{ ...mails(1)[0]!, labels: ["STARRED"] }]);
    try {
      await withMcp(server, async (client) => {
        const { result, body } = await tool(client, NAME, {
          query: QUERY,
          expected_count: "1",
        });
        expectNotMoved(result, body, "1", {
          reason: "all_skipped",
          matched_count: 1,
          skipped_count: 1,
          skipped_by_label: { STARRED: 1 },
        });
      });
      expect(batches(fake)).toHaveLength(0);
    } finally {
      fake.stop();
    }
  });

  test.each([
    ["500통을 넘어도 센 메일과 겹치는 것만 뺀다", 600, true],
    ["읽는 상한을 넘으면 옮기지 않고 까닭을 답한다", 5_600, false],
  ])("라벨 조회가 %s", async (_, labeled, moves) => {
    const { fake, server } = setup(mails(3));
    const list = fake.routes.get("GET /gmail/messages")!;
    fake.routes.set("GET /gmail/messages", (request) => {
      if (request.query.get("labelIds") !== "STARRED")
        return typeof list === "function" ? list(request) : list;
      const start = Number(request.query.get("pageToken") ?? 0);
      const end = Math.min(start + 500, labeled);
      return json({
        // 마지막 한 통만 센 메일이고 나머지는 검색 결과에 없던 메일이다.
        messages: Array.from({ length: end - start }, (_, index) => ({
          id: start + index === labeled - 1 ? "m1" : `x${start + index}`,
        })),
        ...(end < labeled ? { nextPageToken: String(end) } : {}),
      });
    });
    try {
      await withMcp(server, async (client) => {
        const { result, body } = await tool(client, NAME, {
          query: QUERY,
          expected_count: "3",
        });
        if (moves)
          expect(body).toMatchObject({
            moved: true,
            count: 2,
            skipped_by_label: { STARRED: 1 },
            message_ids: "m0,m2",
          });
        else
          expectNotMoved(result, body, "3", {
            reason: "label_scan_limit",
            matched_count: 3,
          });
      });
      expect(batches(fake)).toHaveLength(moves ? 1 : 0);
    } finally {
      fake.stop();
    }
  });

  test("주소가 같고 표시 이름이 다른 메일은 이름 없이 주소 하나로 센다", async () => {
    const { fake, server } = setup([
      { id: "a1", from: "영화 소식 <Info@example.com>", subject: "하나" },
      { id: "a2", from: "도서 소식 <info@example.com>", subject: "둘" },
      { id: "a3", from: "주소 없는 머리", subject: "셋" },
    ]);
    try {
      await withMcp(server, async (client) => {
        const { body } = await tool(client, NAME, {
          query: QUERY,
          expected_count: "3",
        });
        expect(body.senders).toEqual([
          { address: "info@example.com", count: 2 },
        ]);
        expect(body.other_senders_count).toBe(1);
      });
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
    ["한도 초과로 거절되면", 429, 0, 150],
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
            senders: [{ address: "shop@example.com", count: 100 }],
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

  test("첫 묶음을 Gmail 이 거절하면 오류로 끝나고, 답을 모르면 됐는지 모른다는 오류와 확인할 번호를 돌려준다", async () => {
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
    const limited = setup(mails(3));
    failBatch(limited.fake, 1, 429);
    try {
      await withMcp(limited.server, (client) =>
        expectFailure(client, "GMAIL_UNAVAILABLE", NAME, {
          query: QUERY,
          expected_count: "3",
        }),
      );
    } finally {
      limited.fake.stop();
    }
    const unknown = setup(mails(3));
    failBatch(unknown.fake, 1, 500);
    try {
      await withMcp(unknown.server, async (client) => {
        const { result, body } = await tool(client, NAME, {
          query: QUERY,
          expected_count: "3",
        });
        expect(result.isError).toBe(true);
        expect(body).toEqual({
          error: {
            code: "GMAIL_WRITE_UNKNOWN",
            unconfirmed_count: 3,
            unconfirmed_message_ids: "m0,m1,m2",
            unconfirmed_batch_hash: expect.any(String),
            not_moved_count: 0,
          },
        });
        const restored = await tool(client, "restore_messages", {
          message_ids: "m0,m1,m2",
          batch_hash: (body.error as Record<string, unknown>)
            .unconfirmed_batch_hash,
        });
        expect(restored.body).toEqual({ complete: true, count: 3 });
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
    ["센 수가 숫자가 아니다", { query: QUERY, expected_count: "약 30" }],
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
  test("옮긴 결과의 번호와 해시를 그대로 넣으면 제목 없이 같은 메일만 되살린다", async () => {
    const { fake, server } = setup(mails(250));
    try {
      await withMcp(server, async (client) => {
        const moved = await tool(client, NAME, {
          query: QUERY,
          expected_count: "250",
        });
        const { body } = await tool(client, "restore_messages", {
          message_ids: moved.body.message_ids,
          batch_hash: moved.body.batch_hash,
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

  test("번호 하나를 바꾸거나 빼면 아무것도 바꾸지 않고 거절하고, 순서만 다르면 되살린다", async () => {
    const { fake, server } = setup(mails(30));
    try {
      await withMcp(server, async (client) => {
        const { body } = await tool(client, NAME, {
          query: QUERY,
          expected_count: "30",
        });
        const ids = String(body.message_ids).split(",");
        const restore = (message_ids: string[]) => ({
          message_ids: message_ids.join(","),
          batch_hash: body.batch_hash,
        });
        const before = batches(fake).length;
        // 개수는 같고 번호 하나만 다르다.
        for (const wrong of [ids.with(7, "m999"), ids.slice(1)])
          await expectFailure(
            client,
            "GMAIL_INVALID_INPUT",
            "restore_messages",
            restore(wrong),
          );
        expect(batches(fake)).toHaveLength(before);
        const again = await tool(
          client,
          "restore_messages",
          restore(ids.toReversed()),
        );
        expect(again.body).toEqual({ complete: true, count: 30 });
      });
    } finally {
      fake.stop();
    }
  });

  test("옮기기와 되살리기가 중간에 실패해도 돌려준 번호와 해시로 이어서 되살린다", async () => {
    const { fake, server } = setup(mails(250));
    failBatch(fake, 2, 503);
    try {
      await withMcp(server, async (client) => {
        const { body: moved } = await tool(client, NAME, {
          query: QUERY,
          expected_count: "250",
        });
        const unconfirmed = await tool(client, "restore_messages", {
          message_ids: moved.unconfirmed_message_ids,
          batch_hash: moved.unconfirmed_batch_hash,
        });
        expect(unconfirmed.body).toEqual({ complete: true, count: 100 });

        fake.on("POST", BATCH, {});
        const all = await tool(client, NAME, {
          query: QUERY,
          expected_count: "250",
        });
        failBatch(fake, 2, 503);
        const { body: partial } = await tool(client, "restore_messages", {
          message_ids: all.body.message_ids,
          batch_hash: all.body.batch_hash,
        });
        expect(partial).toEqual({
          complete: false,
          count: 100,
          unconfirmed_count: 100,
          remaining_count: 150,
          remaining_message_ids: mails(250)
            .slice(100)
            .map((mail) => mail.id)
            .join(","),
          remaining_batch_hash: expect.any(String),
        });
        const rest = await tool(client, "restore_messages", {
          message_ids: partial.remaining_message_ids,
          batch_hash: partial.remaining_batch_hash,
        });
        expect(rest.body).toEqual({ complete: true, count: 150 });
      });
    } finally {
      fake.stop();
    }
  });

  test.each([
    ["해시가 틀렸다", { message_ids: "m1", batch_hash: "000000000000" }],
    ["번호가 겹친다", { message_ids: "m1,m1", batch_hash: "000000000000" }],
    ["번호가 없다", { message_ids: "", batch_hash: "000000000000" }],
    [
      "제목을 함께 넣었다",
      { message_ids: "m1", batch_hash: "000000000000", subjects: "광고" },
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
