/**
 * 도구 호출 하나의 읽기 상한을 본다. 시계를 넣어 주고 요청마다 걸린 시간을 흉내 내므로 실제로 기다리지 않는다.
 * 읽다가 상한에 닿으면 아무것도 바꾸지 않아야 하고, 쓰기는 자기 요청 상한을 모두 받아야 한다.
 */
import { afterEach, beforeEach, describe, expect, spyOn, test } from "bun:test";
import { fetchWithRetry } from "../../core/runtime/retry.ts";
import { Gmail } from "../src/gmail-client.ts";
import type { GmailError } from "../src/errors.ts";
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

const BATCH = "POST /gmail/messages/batchModify";
const SEND_FILE = "POST /upload/messages/send";
const DEADLINE = { code: "gmail_unavailable", reason: "deadline" };

let stderr: ReturnType<typeof spyOn<typeof process.stderr, "write">>;
beforeEach(() => {
  stderr = spyOn(process.stderr, "write").mockImplementation(() => true);
});
afterEach(() => {
  stderr.mockRestore();
});

/** 도구가 남긴 진단 줄이다. */
const diagnostics = () =>
  stderr.mock.calls
    .map(([chunk]) => String(chunk))
    .filter((line) => line.includes("gmail_diagnostic"))
    .map((line) => JSON.parse(line).gmail_diagnostic);

/**
 * `took` 은 요청마다 걸릴 시간(밀리초)을 정한다. 받은 상한보다 길면 상한만큼 시계를 돌리고 시간 초과로 끝낸다.
 * `sent` 에는 보낸 요청과 그 요청이 받은 상한이 차례로 남는다.
 */
function setup(took: (call: string, nth: number) => number = () => 0) {
  const fake = new FakeGoogle();
  const clock = { now: 0 };
  const sent: Array<{ call: string; timeoutMs: number }> = [];
  fake.on("POST", "/token", { access_token: accessToken, expires_in: 3599 });
  fake.on("POST", "/gmail/messages/batchModify", {});
  fake.on("POST", "/upload/messages/send", { id: "sent" });
  fake.on("GET", "/gmail/profile", { emailAddress: "me@example.com" });
  const server = createGmailServer({
    tokenUrl: `${fake.url}/token`,
    apiBase: `${fake.url}/gmail`,
    uploadBase: `${fake.url}/upload`,
    env: credentials,
    now: () => clock.now,
    send: async (url, options) => {
      const call = `${options.method} ${new URL(url).pathname}`;
      sent.push({ call, timeoutMs: options.timeoutMs });
      const nth = sent.filter((item) => item.call === call).length;
      const spent = took(call, nth);
      clock.now += Math.min(spent, options.timeoutMs);
      if (spent >= options.timeoutMs)
        throw new DOMException("timed out", "TimeoutError");
      return fetchWithRetry(url, options);
    },
  });
  const calls = (call: string) => sent.filter((item) => item.call === call);
  return { fake, server, clock, sent, calls };
}

function addMail(fake: FakeGoogle, count: number) {
  const ids = Array.from({ length: count }, (_, index) => `m${index}`);
  for (const id of ids)
    fake.on("GET", `/gmail/messages/${id}`, {
      id,
      labelIds: ["INBOX"],
      payload: {
        headers: [
          { name: "From", value: "shop@example.com" },
          { name: "Subject", value: `제목 ${id}` },
        ],
      },
    });
  return {
    ids,
    input: {
      message_ids: ids.join(","),
      subjects: ids.map((id) => `제목 ${id}`).join("\n"),
    },
  };
}

/** 검색에는 모든 메일을, 라벨 목록에는 빈 결과를 준다. */
function listMail(fake: FakeGoogle, ids: string[]) {
  fake.routes.set("GET /gmail/messages", (request) =>
    json(
      request.query.has("labelIds")
        ? {}
        : { messages: ids.map((id) => ({ id })) },
    ),
  );
}

const file = {
  name: "메모.txt",
  type: "text/plain",
  content_base64: Buffer.from("내용").toString("base64"),
  address: "me@example.com",
};

describe("도구 호출 하나의 읽기 상한", () => {
  test.each([
    ["trash_messages", {}],
    ["restore_messages", {}],
    ["modify_labels", { remove_labels: "INBOX" }],
  ])(
    "%s 는 제목을 읽다가 40초에 닿으면 바꾸는 요청을 보내지 않는다",
    async (name, extra) => {
      const { fake, server, clock, sent, calls } = setup((call) =>
        call.startsWith("GET /gmail/messages/") ? 9_000 : 0,
      );
      const { input } = addMail(fake, 25);
      try {
        await withMcp(server, (client) =>
          expectFailure(client, "GMAIL_UNAVAILABLE", name, {
            ...input,
            ...extra,
          }),
        );
        expect(calls(BATCH)).toHaveLength(0);
        // 다섯 번째 읽기는 남은 4초만 받고, 그 뒤로는 아무것도 보내지 않는다.
        expect(sent.at(-1)).toEqual({
          call: "GET /gmail/messages/m4",
          timeoutMs: 4_000,
        });
        expect(clock.now).toBe(40_000);
        expect(diagnostics()).toEqual([
          { tool: name, stage: "api", ...DEADLINE },
        ]);
      } finally {
        fake.stop();
      }
    },
  );

  test("읽기를 상한 직전에 마치면 쓰기는 요청 상한 15초를 모두 받는다", async () => {
    const { fake, server, clock, calls } = setup((call) => {
      if (call === BATCH) return 14_999;
      return call.startsWith("GET /gmail/messages/") ? 13_333 : 0;
    });
    const { input } = addMail(fake, 3);
    try {
      await withMcp(server, async (client) => {
        const { body } = await tool(client, "trash_messages", input);
        expect(body).toMatchObject({ moved: true, count: 3 });
      });
      expect(calls(BATCH)).toEqual([{ call: BATCH, timeoutMs: 15_000 }]);
      expect(clock.now).toBe(39_999 + 14_999);
    } finally {
      fake.stop();
    }
  });

  test("본문 조각을 받다가 상한에 닿으면 빈 본문으로 답하지 않고 오류로 끝낸다", async () => {
    const { fake, server } = setup((call) =>
      call.endsWith("/attachments/part") ? 15_000 : 14_000,
    );
    fake.on("GET", "/gmail/messages/m1", {
      id: "m1",
      payload: { mimeType: "text/plain", body: { attachmentId: "part" } },
    });
    try {
      await withMcp(server, (client) =>
        expectFailure(client, "GMAIL_UNAVAILABLE", "get_message", {
          message_id: "m1",
        }),
      );
      expect(diagnostics()).toMatchObject([DEADLINE]);
    } finally {
      fake.stop();
    }
  });

  test("본문 조각의 재시도 대기가 남은 읽기 시간보다 길면 빈 본문으로 답하지 않고 오류로 끝낸다", async () => {
    // 토큰과 메일에 28초를 써 조각에는 12초만 남는다. 13초 뒤에 다시 하라는 답은 요청 상한 15초 안이다.
    const { fake, server, calls } = setup((call) =>
      call.endsWith("/attachments/part") ? 0 : 14_000,
    );
    const part = "/gmail/messages/m1/attachments/part";
    fake.on("GET", "/gmail/messages/m1", {
      id: "m1",
      payload: { mimeType: "text/plain", body: { attachmentId: "part" } },
    });
    fake.routes.set(`GET ${part}`, json({}, 429, { "retry-after": "13" }));
    try {
      await withMcp(server, async (client) => {
        const { result, body } = await tool(client, "get_message", {
          message_id: "m1",
        });
        expect(result.isError).toBe(true);
        expect(body).toEqual({
          error: {
            code: "GMAIL_UNAVAILABLE",
            reason: "retry_exhausted",
            remaining_attempts: 0,
            retry_after_seconds: 13,
            changed_count: 0,
          },
        });
      });
      expect(calls(`GET ${part}`)).toEqual([
        { call: `GET ${part}`, timeoutMs: 12_000 },
      ]);
      expect(fake.seen("GET", part)).toHaveLength(1);
      expect(diagnostics()).toMatchObject([{ ...DEADLINE, status: "429" }]);
    } finally {
      fake.stop();
    }
  });

  test("요청 하나가 자기 상한 15초에 끊긴 것은 읽기 상한으로 적지 않는다", async () => {
    const { fake, server } = setup((call) =>
      call === "GET /gmail/profile" ? 15_000 : 0,
    );
    try {
      await withMcp(server, (client) =>
        expectFailure(client, "GMAIL_UNAVAILABLE", "get_profile"),
      );
      expect(diagnostics()).toMatchObject([{ reason: "transport" }]);
    } finally {
      fake.stop();
    }
  });

  test("동시에 부른 두 호출은 서로의 남은 시간을 쓰지 않는다", async () => {
    const { fake, server, clock, calls } = setup();
    const { input } = addMail(fake, 1);
    const reached = Promise.withResolvers<void>();
    const release = Promise.withResolvers<void>();
    let reads = 0;
    const answer = fake.routes.get("GET /gmail/messages/m0") as Response;
    fake.routes.set("GET /gmail/messages/m0", async () => {
      // 먼저 시작한 호출만 읽는 도중에 붙잡아 둔다.
      if (++reads === 1) {
        reached.resolve();
        await release.promise;
      }
      return answer.clone();
    });
    try {
      await withMcp(server, async (client) => {
        const first = expectFailure(
          client,
          "GMAIL_UNAVAILABLE",
          "trash_messages",
          input,
        );
        await reached.promise;
        // 먼저 시작한 호출의 상한은 지났고, 나중 호출은 40초를 새로 받는다.
        clock.now = 41_000;
        const { body } = await tool(client, "trash_messages", input);
        expect(body).toMatchObject({ moved: true, count: 1 });
        release.resolve();
        await first;
      });
      expect(calls(BATCH)).toHaveLength(1);
      expect(diagnostics()).toMatchObject([DEADLINE]);
    } finally {
      release.resolve();
      fake.stop();
    }
  });
});

describe("검색식으로 휴지통에 옮기기의 상한", () => {
  const NAME = "trash_messages_by_query";
  const search = { query: "older_than:1y", expected_count: "250" };

  test("40초가 지나도 읽고, 150초에 닿으면 하나도 옮기지 않는다", async () => {
    const { fake, server, clock, calls } = setup((call) =>
      call === "GET /gmail/messages" ? 14_000 : 14_500,
    );
    const { ids } = addMail(fake, 250);
    // 보낸 사람 목록에 자기 메일이 없어 메일마다 다시 읽게 한다.
    fake.routes.set("GET /gmail/messages", (request) =>
      json(
        request.query.has("labelIds") ||
          request.query.get("q")?.includes("from:")
          ? {}
          : { messages: ids.map((id) => ({ id })) },
      ),
    );
    try {
      await withMcp(server, (client) =>
        expectFailure(client, "GMAIL_UNAVAILABLE", NAME, search),
      );
      expect(clock.now).toBe(150_000);
      expect(calls(BATCH)).toHaveLength(0);
      expect(diagnostics()).toMatchObject([DEADLINE]);
    } finally {
      fake.stop();
    }
  });

  test("여러 묶음을 옮기다 답이 없으면 옮긴 것, 모르는 것, 옮기지 않은 것을 나눠 답한다", async () => {
    // 읽기를 149초에 마쳐 두 번째 묶음은 읽기 상한이 지난 뒤에 나간다.
    const { fake, server, clock, calls } = setup((call, nth) => {
      if (call === BATCH) return nth === 1 ? 10_000 : 15_000;
      return 0;
    });
    const { ids } = addMail(fake, 250);
    listMail(fake, ids);
    const first = fake.routes.get("GET /gmail/messages/m0") as Response;
    fake.routes.set("GET /gmail/messages/m0", () => {
      clock.now = 149_000;
      return first.clone();
    });
    try {
      await withMcp(server, async (client) => {
        const { result, body } = await tool(client, NAME, search);
        expect(result.isError).toBeFalsy();
        expect(body).toMatchObject({
          moved: true,
          complete: false,
          count: 100,
          message_ids: ids.slice(0, 100).join(","),
          unconfirmed_count: 100,
          unconfirmed_message_ids: ids.slice(100, 200).join(","),
          not_moved_count: 50,
        });
      });
      expect(calls(BATCH).map((item) => item.timeoutMs)).toEqual([
        15_000, 15_000,
      ]);
    } finally {
      fake.stop();
    }
  });
});

describe("파일을 자신에게 보내기의 상한", () => {
  test("앞의 두 요청이 합쳐 15초를 넘으면 보내지 않는다", async () => {
    const { fake, server, clock, calls } = setup(() => 8_000);
    try {
      await withMcp(server, (client) =>
        expectFailure(client, "GMAIL_UNAVAILABLE", "send_file_to_self", file),
      );
      expect(clock.now).toBe(15_000);
      expect(calls(SEND_FILE)).toHaveLength(0);
      expect(diagnostics()).toMatchObject([DEADLINE]);
    } finally {
      fake.stop();
    }
  });

  test("내 주소를 읽다가 503 을 거듭 받으면 상태와 재시도 정보를 남기고 보내지 않는다", async () => {
    const { fake, server, calls } = setup(() => 1);
    fake.on("GET", "/gmail/profile", {}, 503);
    try {
      await withMcp(server, (client) =>
        expectFailure(
          client,
          "GMAIL_UNAVAILABLE",
          "send_file_to_self",
          file,
          true,
        ),
      );
      expect(fake.seen("GET", "/gmail/profile")).toHaveLength(2);
      expect(calls(SEND_FILE)).toHaveLength(0);
      expect(diagnostics()).toMatchObject([{ status: "503" }]);
    } finally {
      fake.stop();
    }
  });

  test("앞의 두 요청을 15초 안에 마치면 보내기는 40초를 모두 받는다", async () => {
    const { fake, server, calls } = setup((call) =>
      call === SEND_FILE ? 39_000 : 7_000,
    );
    try {
      await withMcp(server, async (client) => {
        const { body } = await tool(client, "send_file_to_self", file);
        expect(body).toEqual({ id: "sent", email: "me@example.com" });
      });
      expect(calls(SEND_FILE)).toEqual([
        { call: SEND_FILE, timeoutMs: 40_000 },
      ]);
    } finally {
      fake.stop();
    }
  });
});

describe("실제 요청을 끊는 읽기 상한", () => {
  /** 토큰을 받은 때 시계를 돌려 읽기에 `remaining` 밀리초만 남긴다. 그 뒤의 요청은 실제 시간으로 끊긴다. */
  function nearDeadline(remaining: number) {
    const setting = setup();
    setting.fake.routes.set("POST /token", () => {
      setting.clock.now = 40_000 - remaining;
      return json({ access_token: accessToken, expires_in: 3599 });
    });
    return setting;
  }

  test("답이 없는 읽기는 남은 시간까지만 기다린다", async () => {
    const { fake, server } = nearDeadline(50);
    const release = Promise.withResolvers<Response>();
    fake.routes.set("GET /gmail/profile", () => release.promise);
    try {
      await withMcp(server, (client) =>
        expectFailure(client, "GMAIL_UNAVAILABLE", "get_profile"),
      );
      expect(diagnostics()).toMatchObject([DEADLINE]);
    } finally {
      release.resolve(json({}));
      fake.stop();
    }
  });

  test("본문을 보내다 멈춘 읽기도 남은 시간까지만 기다린다", async () => {
    const { fake, server } = nearDeadline(200);
    fake.routes.set(
      "GET /gmail/profile",
      () =>
        new Response(
          new ReadableStream({
            start: (controller) =>
              controller.enqueue(new TextEncoder().encode("{")),
          }),
        ),
    );
    try {
      await withMcp(server, (client) =>
        expectFailure(client, "GMAIL_UNAVAILABLE", "get_profile"),
      );
      expect(diagnostics()).toMatchObject([DEADLINE]);
    } finally {
      fake.stop();
    }
  });

  test("다시 보내기까지의 대기가 남은 시간보다 길면 다시 보내지 않는다", async () => {
    const { fake, server } = nearDeadline(500);
    fake.routes.set(
      "GET /gmail/profile",
      json({}, 429, { "retry-after": "1" }),
    );
    try {
      await withMcp(server, async (client) => {
        const { body } = await tool(client, "get_profile");
        expect(body).toMatchObject({ error: { code: "GMAIL_UNAVAILABLE" } });
      });
      expect(fake.seen("GET", "/gmail/profile")).toHaveLength(1);
    } finally {
      fake.stop();
    }
  });

  test.each([
    ["거절된 첫 쓰기 뒤", 429, 0],
    ["된 쓰기 뒤", 200, undefined],
    ["답을 모르는 쓰기 뒤", 503, undefined],
  ])(
    "%s의 읽기 실패에는 메일함이 그대로일 때만 바뀐 메일 0통을 적는다",
    async (_when, status, expected) => {
      const fake = new FakeGoogle();
      fake.routes.set("POST /gmail/messages/batchModify", json({}, status));
      fake.on("GET", "/gmail/profile", {}, 429);
      const gmail = new Gmail({
        apiBase: `${fake.url}/gmail`,
        env: credentials,
      });
      const call = (path: string, method: string) =>
        gmail
          .api(
            path,
            method,
            undefined,
            method === "POST" ? {} : undefined,
            accessToken,
          )
          .catch((error: unknown) => gmail.failure(error));
      try {
        await call("/messages/batchModify", "POST");
        const failed = (await call("/profile", "GET")) as GmailError;
        expect(failed.code).toBe("GMAIL_UNAVAILABLE");
        expect(failed.extra?.changed_count).toBe(expected);
      } finally {
        fake.stop();
      }
    },
  );
});
