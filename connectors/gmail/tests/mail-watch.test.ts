/** 새 메일 감시가 쓰는 읽기를 본다. 번호와 시각만 주는 목록, 본문을 한 쪽씩 읽는 `get_message` 다. */
import type { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { describe, expect, test } from "bun:test";
import manifest from "../assistant.json";
import {
  BODY_CHUNK_CHARS,
  BODY_CHUNKS_MAX,
  BODY_KEEP_MAX,
  BODY_KEEP_MS,
  LIST_QUOTA_UNITS,
  READ_QUOTA_UNITS,
} from "../src/constants.ts";
import type { GmailOptions } from "../src/gmail-client.ts";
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

function setup(options: Partial<GmailOptions> = {}) {
  const fake = new FakeGoogle();
  fake.on("POST", "/token", { access_token: accessToken });
  return {
    fake,
    server: createGmailServer({
      tokenUrl: `${fake.url}/token`,
      apiBase: `${fake.url}/gmail`,
      env: credentials,
      ...options,
    }),
  };
}

const raw = (value: string) => Buffer.from(value).toString("base64url");
const mail = (...parts: unknown[]) => ({
  id: "m1",
  threadId: "t1",
  payload: { mimeType: "multipart/alternative", headers: [], parts },
});
const text = (value: string, mimeType = "text/plain") => ({
  mimeType,
  body: { data: raw(value) },
});
const separate = (mimeType: string, attachmentId: string, size = 10) => ({
  mimeType,
  body: { attachmentId, size },
});

/** 다음 위치가 없을 때까지 읽는다. */
async function readAll(client: Client) {
  const pages: Record<string, unknown>[] = [];
  let start: unknown = 0;
  while (start !== null) {
    const { body } = await tool(client, "get_message", {
      message_id: "m1",
      body_start: start,
    });
    pages.push(body);
    start = body.next_body_start;
  }
  return pages;
}

async function readAllOf(content: string) {
  const { fake, server } = setup();
  fake.on("GET", "/gmail/messages/m1", mail(text(content)));
  let pages: Record<string, unknown>[] = [];
  try {
    await withMcp(server, async (client) => {
      pages = await readAll(client);
    });
  } finally {
    fake.stop();
  }
  return pages;
}

/** 받은 시각을 초 단위로 정한 메일이다. 목록 도구가 내면 안 되는 제목, 보낸 사람, 요약도 담는다. */
const received = (id: string, internalDate?: string, labelIds = ["INBOX"]) => ({
  id,
  threadId: `t-${id}`,
  internalDate,
  labelIds,
  snippet: "비밀 요약",
  payload: {
    headers: [
      { name: "Subject", value: "비밀 제목" },
      { name: "From", value: "secret-sender@example.com" },
    ],
  },
});

/** 새 메일 목록을 다음 쪽이 없을 때까지 읽는다. */
async function listAll(client: Client, args: Record<string, unknown>) {
  const pages: Record<string, unknown>[] = [];
  let page_token: unknown = "";
  do {
    const { body } = await tool(client, "list_new_messages", {
      ...args,
      page_token,
    });
    pages.push(body);
    page_token = body.next_page_token;
  } while (page_token);
  return pages;
}
const idsOf = (pages: Record<string, unknown>[]) =>
  pages.flatMap((page) =>
    (page.messages as { id: string }[]).map((item) => item.id),
  );

describe("새 메일의 번호와 시각만 주는 list_new_messages", () => {
  const since = 1_798_300_000_500;
  const until = 1_798_300_900_500;

  test("감시 선언이 이 도구를 부르고, 도구는 대화에 보이지 않으며, 알리는 건수가 선언과 같다", () => {
    const watch = manifest.event_watch;
    expect(watch.tool).toBe("list_new_messages");
    expect(watch.args).toEqual({ since: "{since}" });
    expect(manifest.tools.list_new_messages).toMatchObject({
      risk: "READ",
      control_plane_only: true,
    });
    expect(watch.quota.unanswered).toEqual({
      list: LIST_QUOTA_UNITS,
      read: READ_QUOTA_UNITS,
    });
    expect(
      new RegExp(watch.quota.project.pattern).exec(
        "123456-abc.apps.googleusercontent.com",
      )?.[1],
    ).toBe("123456");
  });

  test("번호, 받은 시각, 라벨만 주고 제목과 보낸 사람, 요약은 달라고 하지도 않는다", async () => {
    const { fake, server } = setup();
    fake.on("GET", "/gmail/messages", { messages: [{ id: "m1" }] });
    fake.on(
      "GET",
      "/gmail/messages/m1",
      received("m1", String(since), ["INBOX", "UNREAD"]),
    );
    try {
      await withMcp(server, async (client) => {
        const { body } = await tool(client, "list_new_messages", { since });
        expect(body).toEqual({
          messages: [
            {
              id: "m1",
              thread_id: "t-m1",
              internal_date: since,
              labels: ["INBOX", "UNREAD"],
            },
          ],
          next_page_token: null,
          quota_units: 10,
        });
      });
      const query = fake.seen("GET", "/gmail/messages/m1")[0]!.query;
      expect(Object.fromEntries(query)).toEqual({
        format: "minimal",
        fields: "id,threadId,internalDate,labelIds",
      });
    } finally {
      fake.stop();
    }
  });

  test("여러 쪽을 이어 읽어도 빠지거나 겹치지 않고, 정한 시각 밖의 메일은 밀리초까지 가려 뺀다", async () => {
    const { fake, server } = setup();
    const mails = [
      received("late", String(until)),
      received("last", String(until - 1)),
      ...Array.from({ length: 28 }, (_, index) =>
        received(`m${index}`, String(until - 1000 * (index + 1))),
      ),
      received("first", String(since)),
      received("early", String(since - 1)),
    ];
    for (const item of mails)
      fake.on("GET", `/gmail/messages/${item.id}`, item);
    fake.routes.set("GET /gmail/messages", ({ query }) => {
      const start = Number(query.get("pageToken") ?? 0);
      const end = start + Number(query.get("maxResults"));
      return json({
        messages: mails.slice(start, end).map(({ id }) => ({ id })),
        ...(end < mails.length ? { nextPageToken: String(end) } : {}),
      });
    });
    try {
      await withMcp(server, async (client) => {
        const pages = await listAll(client, { since, until });
        expect(pages).toHaveLength(2);
        expect(idsOf(pages)).toEqual(mails.slice(1, -1).map(({ id }) => id));
      });
    } finally {
      fake.stop();
    }
  });

  test("광고함과 소셜함은 달라고 할 때만 찾고, 시각의 끝을 비우면 지금까지 찾는다", async () => {
    const { fake, server } = setup();
    fake.on("GET", "/gmail/messages", {});
    try {
      await withMcp(server, async (client) => {
        await tool(client, "list_new_messages", { since });
        await tool(client, "list_new_messages", {
          since,
          until,
          include_tabs: true,
        });
      });
      expect(
        fake.seen("GET", "/gmail/messages").map(({ query }) => query.get("q")),
      ).toEqual([
        "in:inbox -category:promotions -category:social after:1798299999",
        "in:inbox after:1798299999 before:1798300902",
      ]);
    } finally {
      fake.stop();
    }
  });

  test("시각의 앞뒤가 바뀌었거나 음수이면 Gmail 을 부르지 않는다", async () => {
    const { fake, server } = setup();
    try {
      await withMcp(server, async (client) => {
        for (const args of [{ since: -1 }, { since, until: since }])
          await expectFailure(
            client,
            "GMAIL_INVALID_INPUT",
            "list_new_messages",
            args,
          );
      });
      expect(fake.requests).toEqual([]);
    } finally {
      fake.stop();
    }
  });

  test("Gmail 이 받은 시각을 주지 않거나 모양이 틀리면 메일을 빼지 않고 시각을 null 로 둔다", async () => {
    const { fake, server } = setup();
    fake.on("GET", "/gmail/messages", {
      messages: [{ id: "m1" }, { id: "m2" }],
    });
    const payload = {
      headers: [{ name: "Date", value: "Tue, 14 Nov 2023 22:13:20 +0000" }],
    };
    fake.on("GET", "/gmail/messages/m1", { id: "m1", payload });
    fake.on("GET", "/gmail/messages/m2", {
      id: "m2",
      internalDate: "내일",
      payload,
    });
    try {
      await withMcp(server, async (client) => {
        const { body } = await tool(client, "list_new_messages", { since });
        expect(body.messages).toMatchObject([
          { internal_date: null },
          { internal_date: null },
        ]);
      });
    } finally {
      fake.stop();
    }
  });
});

describe("본문을 한 쪽씩 읽는 get_message", () => {
  test("단위와 길이가 정확히 같은 본문은 한 번에 끝까지 읽은 것이다", async () => {
    const content = "가".repeat(BODY_CHUNK_CHARS);
    expect(await readAllOf(content)).toMatchObject([
      {
        body: content,
        body_truncated: false,
        body_complete: true,
        next_body_start: null,
        body_unread: null,
      },
    ]);
  });

  test("단위보다 한 글자 긴 본문은 다음 위치를 주고, 그 쪽에서야 끝까지 읽은 것이 된다", async () => {
    const pages = await readAllOf(`${"가".repeat(BODY_CHUNK_CHARS)}끝`);
    expect(pages).toMatchObject([
      { body_complete: false, next_body_start: BODY_CHUNK_CHARS },
      { body: "끝", body_complete: true, next_body_start: null },
    ]);
  });

  test("한글과 그림 문자가 경계에 걸려도 깨지지 않고, 쪽을 이으면 원래 본문과 같다", async () => {
    const content = `${"가".repeat(BODY_CHUNK_CHARS - 1)}📮${"👩‍👩‍👧나".repeat(400)}`;
    const pages = await readAllOf(content);
    expect(pages.length).toBeGreaterThan(2);
    expect(String(pages[0]?.body).endsWith("가📮")).toBe(true);
    for (const page of pages)
      expect(String(page.body).isWellFormed()).toBe(true);
    expect(pages.map((page) => page.body).join("")).toBe(content);
  });

  test("쪽 수의 상한까지 읽고도 남으면 끝까지 읽었다고 하지 않고 까닭을 limit 으로 적는다", async () => {
    const limit = BODY_CHUNK_CHARS * BODY_CHUNKS_MAX;
    const over = await readAllOf("가".repeat(limit + 1));
    expect(over).toHaveLength(BODY_CHUNKS_MAX);
    expect(over.at(-1)).toMatchObject({
      body_complete: false,
      next_body_start: null,
      body_unread: "limit",
    });
    const exact = await readAllOf("가".repeat(limit));
    expect(exact).toHaveLength(BODY_CHUNKS_MAX);
    expect(exact.at(-1)).toMatchObject({
      body_complete: true,
      body_unread: null,
    });
  });

  test("빈 본문은 끝까지 읽은 것이다", async () => {
    expect(await readAllOf("")).toMatchObject([
      { body: "", body_complete: true, body_unread: null },
    ]);
  });

  test.each([
    [
      "글 조각",
      [separate("text/plain", "broken"), text("<p>HTML</p>", "text/html")],
    ],
    ["HTML 조각", [text(" "), separate("text/html", "broken")]],
    ["상한보다 큰 조각", [separate("text/plain", "big", 3 * 1024 * 1024)]],
  ])(
    "%s을 읽지 못하면 빈 본문을 끝까지 읽었다고 하지 않는다",
    async (_name, parts) => {
      const { fake, server } = setup();
      fake.on("GET", "/gmail/messages/m1", mail(...parts));
      fake.on("GET", "/gmail/messages/m1/attachments/broken", {}, 503);
      try {
        await withMcp(server, async (client) => {
          expect(await readAll(client)).toMatchObject([
            {
              body: "",
              body_complete: false,
              next_body_start: null,
              body_unread: "missing",
            },
          ]);
        });
      } finally {
        fake.stop();
      }
    },
  );

  test("HTML 본문은 글로 바꾼 뒤 나눈다", async () => {
    const { fake, server } = setup();
    const content = "가".repeat(BODY_CHUNK_CHARS + 5);
    fake.on(
      "GET",
      "/gmail/messages/m1",
      mail(text(`<p>${content}</p>`, "text/html")),
    );
    try {
      await withMcp(server, async (client) => {
        const pages = await readAll(client);
        expect(pages).toHaveLength(2);
        expect(
          pages
            .map((page) => page.body)
            .join("")
            .trim(),
        ).toBe(content);
      });
    } finally {
      fake.stop();
    }
  });

  test.each([
    [
      "글 꼴에 안내만 있고 내용은 HTML 에만 있으면 HTML 을 읽는다",
      [
        text("HTML 로 보세요"),
        text("<p>계약서를 오늘 6시까지 회신해 주세요</p>", "text/html"),
      ],
      ["계약서를 오늘 6시까지 회신해 주세요"],
      ["HTML 로 보세요"],
    ],
    [
      "안내에 긴 링크가 있어도 링크 길이는 세지 않고 내용이 있는 짧은 HTML 을 읽는다",
      [
        text(`HTML 로 보세요: https://example.com/${"a".repeat(300)}`),
        text("<p>계약서를 오늘 6시까지 회신해 주세요</p>", "text/html"),
      ],
      ["계약서를 오늘 6시까지 회신해 주세요"],
      ["HTML 로 보세요"],
    ],
    [
      "보이지 않는 글자로 채운 HTML 이 내용이 있는 글 꼴을 이기지 않는다",
      [
        text("오늘 6시까지 회신해 주세요"),
        text(
          `<div>${"&zwnj;&nbsp;&#847;&shy;".repeat(100)}</div><p>로고</p>`,
          "text/html",
        ),
      ],
      ["오늘 6시까지 회신해 주세요"],
      ["로고"],
    ],
    [
      "링크 주소만 있는 본문도 버리지 않는다",
      [text("https://example.com/only")],
      ["https://example.com/only"],
      ["undefined"],
    ],
    [
      "HTML 이 그림과 함께 묶여 있어도 더 긴 쪽을 읽는다",
      [
        text("HTML 로 보세요"),
        {
          mimeType: "multipart/related",
          parts: [
            text("<p>계약서를 오늘 6시까지 회신해 주세요</p>", "text/html"),
            separate("image/png", "logo"),
          ],
        },
      ],
      ["계약서를 오늘 6시까지 회신해 주세요"],
      ["HTML 로 보세요"],
    ],
    [
      "일정 조각은 본문을 밀어내지 않고 뒤에 이어 읽는다",
      [
        text("회의에 초대합니다"),
        text("<p>회의에 초대합니다</p>", "text/html"),
        text("BEGIN:VCALENDAR\nDTSTART:20270105T010000Z", "text/calendar"),
      ],
      ["회의에 초대합니다\nBEGIN:VCALENDAR", "DTSTART:20270105T010000Z"],
      ["<p>"],
    ],
  ])("%s", async (_name, parts, shown, hidden) => {
    const { fake, server } = setup();
    fake.on("GET", "/gmail/messages/m1", mail(...parts));
    try {
      await withMcp(server, async (client) => {
        const [page] = await readAll(client);
        expect(page).toMatchObject({ body_complete: true, body_unread: null });
        for (const value of shown) expect(page!.body).toContain(value);
        for (const value of hidden) expect(page!.body).not.toContain(value);
      });
    } finally {
      fake.stop();
    }
  });

  test("일정 조각을 읽지 못하면 끝까지 읽었다고 하지 않는다", async () => {
    const { fake, server } = setup();
    fake.on(
      "GET",
      "/gmail/messages/m1",
      mail(text("회의에 초대합니다"), separate("text/calendar", "broken")),
    );
    fake.on("GET", "/gmail/messages/m1/attachments/broken", {}, 503);
    try {
      await withMcp(server, async (client) => {
        expect(await readAll(client)).toMatchObject([
          { body_complete: false, body_unread: "missing" },
        ]);
      });
    } finally {
      fake.stop();
    }
  });

  test("글 조각이 여럿이면 뒤 조각의 글까지 이어 읽고, 같은 글의 HTML 과 이름 있는 첨부는 넣지 않는다", async () => {
    const { fake, server } = setup();
    fake.on("GET", "/gmail/messages/m1", {
      ...mail(),
      payload: {
        mimeType: "multipart/mixed",
        headers: [],
        parts: [
          {
            mimeType: "multipart/alternative",
            parts: [text("앞의 글"), text("<p>앞의 글</p>", "text/html")],
          },
          { ...text("첨부의 글"), filename: "note.txt" },
          text("오늘 6시까지 회신해 주세요"),
        ],
      },
    });
    try {
      await withMcp(server, async (client) => {
        expect(await readAll(client)).toMatchObject([
          {
            body: "앞의 글\n오늘 6시까지 회신해 주세요",
            body_complete: true,
            attachments: [{ filename: "note.txt" }],
          },
        ]);
      });
    } finally {
      fake.stop();
    }
  });

  test("시작 위치가 음수이거나 상한 밖이면 Gmail 을 부르지 않고, 본문 밖이면 읽은 뒤 거절한다", async () => {
    const { fake, server } = setup();
    fake.on("GET", "/gmail/messages/m1", mail(text("짧은 글")));
    try {
      await withMcp(server, async (client) => {
        for (const body_start of [-1, BODY_CHUNK_CHARS * BODY_CHUNKS_MAX])
          await expectFailure(client, "GMAIL_INVALID_INPUT", "get_message", {
            message_id: "m1",
            body_start,
          });
        expect(fake.requests).toEqual([]);
        await expectFailure(client, "GMAIL_INVALID_INPUT", "get_message", {
          message_id: "m1",
          body_start: 4,
        });
      });
    } finally {
      fake.stop();
    }
  });

  test("시작 위치를 넣지 않으면 지금처럼 20,000자까지 한 번에 읽고 나눠 읽기의 칸을 넣지 않는다", async () => {
    const { fake, server } = setup();
    fake.on("GET", "/gmail/messages/m1", mail(text("가".repeat(20_001))));
    try {
      await withMcp(server, async (client) => {
        const { body } = await tool(client, "get_message", {
          message_id: "m1",
        });
        expect(String(body.body)).toHaveLength(20_000);
        expect(body.body_truncated).toBe(true);
        for (const key of ["body_complete", "next_body_start", "body_unread"])
          expect(body).not.toHaveProperty(key);
      });
    } finally {
      fake.stop();
    }
  });
});

describe("나눠 읽는 본문을 잠시 두기", () => {
  const content = `${"가".repeat(BODY_CHUNK_CHARS)}끝`;
  const page = (client: Client, message_id: string, body_start?: number) =>
    tool(client, "get_message", { message_id, body_start });
  const reads = (fake: FakeGoogle, id = "m1") =>
    fake.seen("GET", `/gmail/messages/${id}`).length;

  test("다음 쪽은 둔 본문에서 답해 0건이고, 처음 읽은 쪽과 통째로 읽은 메일은 1건이다", async () => {
    const { fake, server } = setup();
    fake.on("GET", "/gmail/messages/m1", mail(text(content)));
    try {
      await withMcp(server, async (client) => {
        expect((await page(client, "m1", 0)).body.quota_units).toBe(1);
        expect((await page(client, "m1", BODY_CHUNK_CHARS)).body).toMatchObject(
          { body: "끝", body_complete: true, quota_units: 0 },
        );
        expect(reads(fake)).toBe(1);
        expect((await page(client, "m1")).body.quota_units).toBe(1);
        expect(reads(fake)).toBe(2);
      });
    } finally {
      fake.stop();
    }
  });

  test("첫 쪽은 둔 본문이 있어도 새로 받아 그 사이 바뀐 라벨을 준다", async () => {
    const { fake, server } = setup();
    const first = mail(text(content));
    fake.on("GET", "/gmail/messages/m1", { ...first, labelIds: ["UNREAD"] });
    try {
      await withMcp(server, async (client) => {
        expect((await page(client, "m1", 0)).body.labels).toEqual(["UNREAD"]);
        fake.on("GET", "/gmail/messages/m1", { ...first, labelIds: ["INBOX"] });
        expect((await page(client, "m1", 0)).body).toMatchObject({
          labels: ["INBOX"],
          quota_units: 1,
        });
        expect((await page(client, "m1", 1)).body).toMatchObject({
          labels: ["INBOX"],
          quota_units: 0,
        });
      });
    } finally {
      fake.stop();
    }
  });

  test("상한보다 긴 본문은 둔 것에서 답해도 끝까지 읽었다고 하지 않는다", async () => {
    const { fake, server } = setup();
    const limit = BODY_CHUNK_CHARS * BODY_CHUNKS_MAX;
    fake.on("GET", "/gmail/messages/m1", mail(text("가".repeat(limit + 1))));
    try {
      await withMcp(server, async (client) => {
        await page(client, "m1", 0);
        const { body } = await page(client, "m1", limit - BODY_CHUNK_CHARS);
        expect(body).toMatchObject({
          body_complete: false,
          body_unread: "limit",
          quota_units: 0,
        });
      });
    } finally {
      fake.stop();
    }
  });

  test("다른 메일에는 쓰지 않고, 정한 수를 넘으면 오래된 것부터 버린다", async () => {
    const { fake, server } = setup();
    const ids = Array.from({ length: BODY_KEEP_MAX + 1 }, (_, i) => `m${i}`);
    for (const id of ids)
      fake.on("GET", `/gmail/messages/${id}`, {
        ...mail(text(`${id} 의 본문`)),
        id,
      });
    try {
      await withMcp(server, async (client) => {
        for (const id of ids)
          expect((await page(client, id, 0)).body).toMatchObject({
            body: `${id} 의 본문`,
            quota_units: 1,
          });
        expect((await page(client, "m1", 1)).body.quota_units).toBe(0);
        expect((await page(client, "m0", 1)).body.quota_units).toBe(1);
      });
    } finally {
      fake.stop();
    }
  });

  test("정한 시간이 지나면 버리고 다시 받는다", async () => {
    let now = 0;
    const { fake, server } = setup({ now: () => now });
    fake.on("GET", "/gmail/messages/m1", mail(text(content)));
    try {
      await withMcp(server, async (client) => {
        await page(client, "m1", 0);
        now = BODY_KEEP_MS - 1;
        expect((await page(client, "m1", 1)).body.quota_units).toBe(0);
        now = BODY_KEEP_MS;
        expect((await page(client, "m1", 1)).body.quota_units).toBe(1);
      });
    } finally {
      fake.stop();
    }
  });

  test("붙여 넣은 연결의 값이 바뀌면 둔 본문을 쓰지 않는다", async () => {
    const env = { ...credentials };
    const { fake, server } = setup({ env });
    fake.on("GET", "/gmail/messages/m1", mail(text(content)));
    try {
      await withMcp(server, async (client) => {
        await page(client, "m1", 0);
        expect((await page(client, "m1", 1)).body.quota_units).toBe(0);
        env.GMAIL_OAUTH_REFRESH_TOKEN = "another-refresh-token-for-tests";
        expect((await page(client, "m1", 1)).body.quota_units).toBe(1);
      });
    } finally {
      fake.stop();
    }
  });

  test("단추로 만든 연결은 통로가 같은 토큰을 줄 때만 쓰고, 연결이 끊기면 둔 본문이 있어도 거절한다", async () => {
    const env: Record<string, string> = {};
    const { fake, server } = setup({ env });
    const passage = "/internal/connector-token/mark";
    env.GMAIL_OAUTH_TOKEN_URL = `${fake.url}${passage}`;
    fake.on("GET", passage, { access_token: accessToken });
    fake.on("GET", "/gmail/messages/m1", mail(text(content)));
    try {
      await withMcp(server, async (client) => {
        await page(client, "m1", 0);
        expect((await page(client, "m1", 1)).body.quota_units).toBe(0);
        fake.on("GET", passage, { access_token: "another-access-token" });
        expect((await page(client, "m1", 1)).body.quota_units).toBe(1);
        fake.on("GET", passage, {}, 404);
        await expectFailure(client, "GMAIL_UNAUTHORIZED", "get_message", {
          message_id: "m1",
          body_start: 1,
        });
      });
    } finally {
      fake.stop();
    }
  });

  test("읽지 못한 본문은 두지 않아 다시 부르면 다시 받는다", async () => {
    const { fake, server } = setup();
    fake.on("GET", "/gmail/messages/m1", mail(separate("text/plain", "part")));
    fake.on("GET", "/gmail/messages/m1/attachments/part", {}, 503);
    try {
      await withMcp(server, async (client) => {
        expect((await page(client, "m1", 0)).body.body_unread).toBe("missing");
        fake.on("GET", "/gmail/messages/m1/attachments/part", {
          data: raw("다시 받은 글"),
        });
        expect((await page(client, "m1", 1)).body).toMatchObject({
          body: "시 받은 글",
          body_complete: true,
          quota_units: 1,
        });
      });
    } finally {
      fake.stop();
    }
  });
});

describe("하루 한도와 그 밖의 호출 한도", () => {
  const limited = (reason: string) => ({
    error: { errors: [{ domain: "usageLimits", reason, message: "limit" }] },
  });

  test.each([
    [403, "dailyLimitExceeded", "GMAIL_DAILY_LIMIT", false],
    [429, "dailyLimitExceeded", "GMAIL_DAILY_LIMIT", false],
    [403, "userRateLimitExceeded", "GMAIL_UNAVAILABLE", false],
    [429, "rateLimitExceeded", "GMAIL_UNAVAILABLE", true],
  ] as const)(
    "%i 의 까닭이 %s 이면 %s 로 알린다",
    async (status, reason, code, exhausted) => {
      const { fake, server } = setup();
      fake.on("GET", "/gmail/messages", limited(reason), status);
      try {
        await withMcp(server, async (client) => {
          await expectFailure(
            client,
            code,
            "list_new_messages",
            { since: 0 },
            exhausted,
          );
        });
      } finally {
        fake.stop();
      }
    },
  );

  test("쓰기가 429 로 거절돼도 하루 한도를 가르고, 바뀐 메일이 없다고 알린다", async () => {
    const { fake, server } = setup();
    fake.on("POST", "/gmail/labels", limited("dailyLimitExceeded"), 429);
    fake.on("GET", "/gmail/labels", { labels: [] });
    try {
      await withMcp(server, async (client) => {
        await expectFailure(client, "GMAIL_DAILY_LIMIT", "create_label", {
          name: "새 라벨",
        });
      });
    } finally {
      fake.stop();
    }
  });

  test("본문 조각을 받다가 하루 한도에 닿으면 읽지 못한 메일로 세지 않고 한도로 끝낸다", async () => {
    const { fake, server } = setup();
    fake.on("GET", "/gmail/messages/m1", mail(separate("text/plain", "part")));
    fake.on(
      "GET",
      "/gmail/messages/m1/attachments/part",
      limited("dailyLimitExceeded"),
      403,
    );
    try {
      await withMcp(server, async (client) => {
        await expectFailure(client, "GMAIL_DAILY_LIMIT", "get_message", {
          message_id: "m1",
          body_start: 0,
        });
      });
    } finally {
      fake.stop();
    }
  });
});
