/** 새 메일 감시가 쓰는 읽기를 본다. 검색 선언대로 부른 목록, Gmail 이 받은 시각, 본문을 한 쪽씩 읽는 `get_message` 다. */
import type { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { describe, expect, test } from "bun:test";
import manifest from "../assistant.json";
import { BODY_CHUNK_CHARS, BODY_CHUNKS_MAX } from "../src/constants.ts";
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

function setup() {
  const fake = new FakeGoogle();
  fake.on("POST", "/token", { access_token: accessToken });
  return {
    fake,
    server: createGmailServer({
      tokenUrl: `${fake.url}/token`,
      apiBase: `${fake.url}/gmail`,
      env: credentials,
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

describe("감시 선언대로 부른 목록", () => {
  const watch = manifest.event_watch;

  test("부탁한 메일의 검색은 광고함과 소셜함도 찾고, 끝 시각과 보낸 사람을 더할 수 있다", () => {
    expect(watch.args.query).toContain("-category:promotions");
    expect(watch.requested_args.query).toBe("in:inbox after:{since}");
    expect(watch.terms).toEqual({
      arg: "query",
      until: "before:{until}",
      sender: "from:{sender}",
    });
  });

  test("받은 시각은 보낸 쪽이 쓴 Date 머리가 아니라 Gmail 의 internalDate 이고, 여러 쪽을 쪽 번호로 이어 읽는다", async () => {
    const { fake, server } = setup();
    const query = [
      watch.requested_args.query.replace("{since}", "1798300000"),
      watch.terms.until.replace("{until}", "1798300900"),
    ].join(" ");
    fake.routes.set("GET /gmail/messages", (request) =>
      request.query.get("pageToken") === "p2"
        ? json({ messages: [{ id: "m2" }] })
        : json({ messages: [{ id: "m1" }], nextPageToken: "p2" }),
    );
    for (const [id, internalDate] of [
      ["m1", "1798300800123"],
      ["m2", "1798300100000"],
    ])
      fake.on("GET", `/gmail/messages/${id}`, {
        id,
        internalDate,
        labelIds: ["INBOX", "CATEGORY_SOCIAL"],
        payload: {
          headers: [{ name: "Date", value: "Tue, 14 Nov 2023 22:13:20 +0000" }],
        },
      });
    try {
      await withMcp(server, async (client) => {
        const received: unknown[] = [];
        let page: Record<string, unknown> = {};
        do {
          const { body } = await tool(client, watch.tool, {
            ...watch.requested_args,
            query,
            ...(page.next_page_token
              ? { [watch.page_token.arg]: page.next_page_token }
              : {}),
          });
          page = body;
          for (const item of body[watch.items] as Record<string, unknown>[]) {
            expect(item.date).toBe("Tue, 14 Nov 2023 22:13:20 +0000");
            received.push([item[watch.id], item[watch.received_at]]);
          }
        } while (page[watch.page_token.result]);
        expect(received).toEqual([
          ["m1", 1798300800123],
          ["m2", 1798300100000],
        ]);
      });
      expect(
        fake
          .seen("GET", "/gmail/messages")
          .map((request) => request.query.get("q")),
      ).toEqual([query, query]);
    } finally {
      fake.stop();
    }
  });

  test("Gmail 이 받은 시각을 주지 않거나 모양이 틀리면 Date 머리로 채우지 않고 null 로 둔다", async () => {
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
        const { body } = await tool(client, "search_messages");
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
