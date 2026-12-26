import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import { expect, test } from "bun:test";
import { createExampleServer } from "../src/server.ts";

const TOKEN = "fake-example-token-for-tests";

/** 로컬 대역에 붙은 서버의 도구를 한 번 부르고, 결과와 대역이 받은 요청을 돌려준다. */
async function listNotes(respond: () => Response, token = TOKEN) {
  const seen: Array<{ query: string | null; authorization: string | null }> =
    [];
  const fake = Bun.serve({
    hostname: "127.0.0.1",
    port: 0,
    fetch(request) {
      seen.push({
        query: new URL(request.url).searchParams.get("query"),
        authorization: request.headers.get("authorization"),
      });
      return respond();
    },
  });
  const server = createExampleServer({
    apiBase: fake.url.origin,
    env: { EXAMPLE_API_TOKEN: token },
  });
  const client = new Client({ name: "example-test", version: "1.0.0" });
  const [near, far] = InMemoryTransport.createLinkedPair();
  try {
    await Promise.all([server.connect(far), client.connect(near)]);
    const result = await client.callTool({
      name: "list_example_notes",
      arguments: { query: "장보기" },
    });
    const text = (result.content as Array<{ text: string }>)[0]!.text;
    return { isError: result.isError === true, text, seen };
  } finally {
    await client.close();
    fake.stop(true);
  }
}

test("메모를 찾아 돌려주고 token 은 요청에만 싣는다", async () => {
  const { isError, text, seen } = await listNotes(() =>
    Response.json([{ title: "장보기" }]),
  );
  expect(isError).toBe(false);
  expect(JSON.parse(text)).toEqual({ notes: [{ title: "장보기" }] });
  expect(seen).toEqual([{ query: "장보기", authorization: `Bearer ${TOKEN}` }]);
  expect(text).not.toContain(TOKEN);
});

test("거절된 token 은 선언한 코드로만 알리고 서비스의 글을 옮기지 않는다", async () => {
  const { isError, text } = await listNotes(() =>
    Response.json({ message: "upstream text" }, { status: 401 }),
  );
  expect(isError).toBe(true);
  expect(JSON.parse(text)).toEqual({ error: { code: "EXAMPLE_UNAUTHORIZED" } });
});

test("token 이 비었으면 요청을 보내지 않는다", async () => {
  const { text, seen } = await listNotes(() => Response.json([]), "");
  expect(JSON.parse(text).error.code).toBe("EXAMPLE_UNAUTHORIZED");
  expect(seen).toEqual([]);
});

test("일시 실패는 한 번 더 읽고, 그래도 실패하면 다시 시도할 정보를 준다", async () => {
  const { text, seen } = await listNotes(
    () => new Response(null, { status: 503 }),
  );
  expect(seen).toHaveLength(2);
  expect(JSON.parse(text).error).toMatchObject({
    code: "EXAMPLE_UNAVAILABLE",
    reason: "retry_exhausted",
  });
});
