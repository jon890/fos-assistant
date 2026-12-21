import { expect, test } from "bun:test";
import { createGmailServer } from "../src/server.ts";
import { BODY_PART_FETCH_MAX, BODY_PART_MAX_BYTES } from "../src/constants.ts";
import {
  FakeGoogle,
  accessToken,
  credentials,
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

function part(mimeType: string, body: Record<string, unknown>) {
  return {
    mimeType,
    headers: [{ name: "Content-Type", value: `${mimeType}; charset=utf-8` }],
    body,
  };
}

function mail(messageId: string, parts: unknown[]) {
  return {
    id: messageId,
    threadId: "t1",
    payload: { mimeType: "multipart/mixed", headers: [], parts },
  };
}

const attachmentRequests = (fake: FakeGoogle) =>
  fake.requests
    .filter((request) => request.path.includes("/attachments/"))
    .map((request) => request.path);

test("글 본문이 공백뿐이면 HTML 본문을 글로 바꿔 쓴다", async () => {
  const { fake, server } = setup();
  fake.on(
    "GET",
    "/gmail/messages/m1",
    mail("m1", [
      {
        mimeType: "multipart/alternative",
        parts: [
          part("text/plain", { data: raw(" \r\n\t \r\n") }),
          part("text/html", { data: raw("<p>HTML 안의 안내</p>") }),
        ],
      },
    ]),
  );
  try {
    await withMcp(server, async (client) => {
      const { body } = await tool(client, "get_message", { message_id: "m1" });
      expect(body.body).toContain("HTML 안의 안내");
      expect(body.body).not.toContain("<p>");
    });
  } finally {
    fake.stop();
  }
});

test("글 본문에 글자가 있으면 HTML 조각을 받지 않고 글 본문을 쓴다", async () => {
  const { fake, server } = setup();
  fake.on(
    "GET",
    "/gmail/messages/m1",
    mail("m1", [
      part("text/plain", { data: raw("글 본문") }),
      part("text/html", { attachmentId: "html-1", size: 100 }),
    ]),
  );
  try {
    await withMcp(server, async (client) => {
      const { body } = await tool(client, "get_message", { message_id: "m1" });
      expect(body.body).toBe("글 본문");
    });
    expect(attachmentRequests(fake)).toEqual([]);
  } finally {
    fake.stop();
  }
});

test("내용 없이 받을 번호만 있는 글 조각은 따로 받아 본문으로 쓰고 이름 있는 첨부는 받지 않는다", async () => {
  const { fake, server } = setup();
  fake.on(
    "GET",
    "/gmail/messages/m1",
    mail("m1", [
      part("text/plain", { attachmentId: "body-1", size: 30 }),
      {
        mimeType: "application/pdf",
        filename: "bill.pdf",
        body: { attachmentId: "file-1", size: 10 },
      },
    ]),
  );
  fake.on("GET", "/gmail/messages/m1/attachments/body-1", {
    size: 30,
    data: raw("따로 받은 본문"),
  });
  try {
    await withMcp(server, async (client) => {
      const { body } = await tool(client, "get_message", { message_id: "m1" });
      expect(body).toMatchObject({
        body: "따로 받은 본문",
        body_truncated: false,
        attachments: [{ filename: "bill.pdf" }],
      });
    });
    expect(attachmentRequests(fake)).toEqual([
      "/gmail/messages/m1/attachments/body-1",
    ]);
    const request = fake.seen(
      "GET",
      "/gmail/messages/m1/attachments/body-1",
    )[0]!;
    expect(request.headers.get("authorization")).toBe(`Bearer ${accessToken}`);
    expect(fake.seen("POST", "/token")).toHaveLength(1);
  } finally {
    fake.stop();
  }
});

test("이름 있는 글과 HTML 첨부는 받을 번호만 있어도 받지 않는다", async () => {
  const { fake, server } = setup();
  fake.on(
    "GET",
    "/gmail/messages/m1",
    mail("m1", [
      {
        ...part("text/plain", { attachmentId: "note-1", size: 10 }),
        filename: "note.txt",
      },
      {
        ...part("text/html", { attachmentId: "page-1", size: 10 }),
        filename: "page.html",
      },
    ]),
  );
  try {
    await withMcp(server, async (client) => {
      const { body } = await tool(client, "get_message", { message_id: "m1" });
      expect(body).toMatchObject({
        body: "",
        attachments: [{ filename: "note.txt" }, { filename: "page.html" }],
      });
    });
    expect(attachmentRequests(fake)).toEqual([]);
  } finally {
    fake.stop();
  }
});

test("응답에 이미 든 본문은 조각 크기 상한과 상관없이 잘라 쓴다", async () => {
  const { fake, server } = setup();
  fake.on(
    "GET",
    "/gmail/messages/m1",
    mail("m1", [
      part("text/plain", { data: raw("a".repeat(BODY_PART_MAX_BYTES + 1)) }),
    ]),
  );
  try {
    await withMcp(server, async (client) => {
      const { body } = await tool(client, "get_message", { message_id: "m1" });
      expect(body).toMatchObject({ body_truncated: true });
      expect((body.body as string).length).toBeGreaterThan(0);
    });
  } finally {
    fake.stop();
  }
});

test("글 조각이 없고 HTML 조각이 받을 번호만 가지면 받아 글로 바꾼다", async () => {
  const { fake, server } = setup();
  fake.on(
    "GET",
    "/gmail/messages/m1",
    mail("m1", [part("text/html", { attachmentId: "html-1", size: 40 })]),
  );
  fake.on("GET", "/gmail/messages/m1/attachments/html-1", {
    data: raw("<div>큰 HTML<script>ignore()</script></div>"),
  });
  try {
    await withMcp(server, async (client) => {
      const { body } = await tool(client, "get_message", { message_id: "m1" });
      expect(body.body).toContain("큰 HTML");
      expect(JSON.stringify(body)).not.toContain("ignore");
    });
  } finally {
    fake.stop();
  }
});

test("본문 조각을 받지 못하면 실패하지 않고 빈 본문으로 둔다", async () => {
  const { fake, server } = setup();
  fake.on(
    "GET",
    "/gmail/messages/m1",
    mail("m1", [
      part("text/plain", { attachmentId: "gone", size: 30 }),
      part("text/html", { attachmentId: "broken", size: 30 }),
    ]),
  );
  fake.routes.set(
    "GET /gmail/messages/m1/attachments/broken",
    json({ error: { message: "x" } }, 500),
  );
  try {
    await withMcp(server, async (client) => {
      const { result, body } = await tool(client, "get_message", {
        message_id: "m1",
      });
      expect(result.isError).toBeFalsy();
      expect(body).toMatchObject({ id: "m1", body: "", body_truncated: false });
    });
    expect(attachmentRequests(fake)).toEqual([
      "/gmail/messages/m1/attachments/gone",
      "/gmail/messages/m1/attachments/broken",
      "/gmail/messages/m1/attachments/broken",
    ]);
  } finally {
    fake.stop();
  }
});

test("조각 크기가 상한을 넘으면 받지 않는다", async () => {
  const { fake, server } = setup();
  fake.on(
    "GET",
    "/gmail/messages/m1",
    mail("m1", [
      part("text/plain", {
        attachmentId: "huge",
        size: BODY_PART_MAX_BYTES + 1,
      }),
    ]),
  );
  try {
    await withMcp(server, async (client) => {
      const { body } = await tool(client, "get_message", { message_id: "m1" });
      expect(body.body).toBe("");
    });
    expect(attachmentRequests(fake)).toEqual([]);
  } finally {
    fake.stop();
  }
});

test("받은 조각이 크기 상한을 넘으면 본문으로 쓰지 않는다", async () => {
  const { fake, server } = setup();
  fake.on(
    "GET",
    "/gmail/messages/m1",
    mail("m1", [part("text/plain", { attachmentId: "liar", size: 10 })]),
  );
  fake.on("GET", "/gmail/messages/m1/attachments/liar", {
    data: raw("a".repeat(BODY_PART_MAX_BYTES + 1)),
  });
  try {
    await withMcp(server, async (client) => {
      const { body } = await tool(client, "get_message", { message_id: "m1" });
      expect(body.body).toBe("");
    });
  } finally {
    fake.stop();
  }
});

test("스레드 하나에서 본문 조각은 상한 횟수까지만 받는다", async () => {
  const { fake, server } = setup();
  const count = BODY_PART_FETCH_MAX + 2;
  const messages = Array.from({ length: count }, (_, index) =>
    mail(`m${index}`, [
      part("text/plain", { attachmentId: `body-${index}`, size: 10 }),
    ]),
  );
  fake.on("GET", "/gmail/threads/t1", { id: "t1", messages });
  for (let index = 0; index < count; index += 1)
    fake.on("GET", `/gmail/messages/m${index}/attachments/body-${index}`, {
      data: raw(`본문 ${index}`),
    });
  try {
    await withMcp(server, async (client) => {
      const { body } = await tool(client, "get_thread", { thread_id: "t1" });
      const bodies = (body.messages as Array<{ body: string }>).map(
        (item) => item.body,
      );
      expect(bodies.filter(Boolean)).toHaveLength(BODY_PART_FETCH_MAX);
      expect(bodies.slice(0, BODY_PART_FETCH_MAX)).toEqual(
        Array.from(
          { length: BODY_PART_FETCH_MAX },
          (_, index) => `본문 ${index}`,
        ),
      );
    });
    expect(attachmentRequests(fake)).toHaveLength(BODY_PART_FETCH_MAX);
    expect(fake.seen("POST", "/token")).toHaveLength(1);
  } finally {
    fake.stop();
  }
});
