import assert from "node:assert/strict";
import { join } from "node:path";
import test, { type TestContext } from "node:test";
import { loadAvatarPacks } from "../../scripts/generate-avatar-packs.mts";
import { DEFAULT_AVATAR_PACK } from "../../src/avatars/default-avatar-pack.ts";
import { loadScreenModule } from "./avatar-sheet.ts";
import { contractCalls } from "./contract-call.ts";

/** 고른 비서 아바타 팩의 저장을 본다(docs/features/chat/assistant-avatars/design.md 의 「저장」). Control Plane 과 네트워크만 바꾼다. */

const SRC = join(import.meta.dirname, "../../src");

type Answer = { status: number; body?: unknown } | "끊김";

const { saveAvatarPack } = loadScreenModule<{
  saveAvatarPack: (name: string) => Promise<string | null>;
}>(join(SRC, "lib/appearance-api.ts"));

/** 주소마다 정한 답을 주고 부른 순서를 돌려준다. */
function answer(t: TestContext, answers: Record<string, Answer>): string[] {
  const calls: string[] = [];
  t.mock.method(globalThis, "fetch", async (url: string) => {
    calls.push(url);
    const found = answers[url];
    if (found === undefined || found === "끊김") throw new TypeError("끊김");
    return found.body === undefined
      ? new Response(null, { status: found.status })
      : Response.json(found.body, { status: found.status });
  });
  return calls;
}

const SAVE = "/api/appearance/avatar-pack";
const ME = "/api/me";

test("저장했으면 고른 팩을, 거절당했으면 null 을 주고 계정을 다시 읽지 않는다", async (t) => {
  assert.deepEqual(answer(t, { [SAVE]: { status: 204 } }), []);
  assert.equal(await saveAvatarPack(DEFAULT_AVATAR_PACK), DEFAULT_AVATAR_PACK);
  t.mock.restoreAll();

  const calls = answer(t, { [SAVE]: { status: 409, body: {} } });
  assert.equal(await saveAvatarPack(DEFAULT_AVATAR_PACK), null);
  assert.deepEqual(calls, [SAVE]);
});

test("저장됐는지 모르면 계정의 팩에 맞추고, 그 팩이 목록에 없으면 기본 팩이다", async (t) => {
  for (const lost of ["끊김", { status: 502, body: {} }] as const)
    for (const [avatarPack, expected] of [
      [DEFAULT_AVATAR_PACK, DEFAULT_AVATAR_PACK],
      ["gone-pack", DEFAULT_AVATAR_PACK],
      [null, null],
    ]) {
      const calls = answer(t, {
        [SAVE]: lost,
        [ME]: { status: 200, body: { avatarPack, themePack: "apricot" } },
      });
      assert.equal(await saveAvatarPack(DEFAULT_AVATAR_PACK), expected);
      assert.deepEqual(calls, [SAVE, ME]);
      t.mock.restoreAll();
    }
});

test("라우트는 목록에 있는 팩만 계정에 저장하고, 답을 받지 못하면 5xx 로 답한다", async () => {
  const calls: unknown[] = [];
  let reply: () => unknown = () => ({ ok: true, status: 200, data: {} });
  const route = loadScreenModule<{
    PUT: (request: Request) => Promise<Response>;
  }>(join(SRC, "app/api/appearance/avatar-pack/route.ts"), {
    "@/lib/control-plane": contractCalls(async (path, init) => {
      calls.push([path, init]);
      return reply();
    }),
  });
  const put = (body: unknown) =>
    route.PUT(
      new Request(`https://web.example.test${SAVE}`, {
        method: "PUT",
        body: JSON.stringify(body),
      }),
    );

  for (const body of [{}, { avatarPack: "gone-pack" }, { avatarPack: 1 }])
    assert.equal((await put(body)).status, 400);
  assert.deepEqual(calls, []);

  for (const { name } of await loadAvatarPacks()) {
    const saved = await put({ avatarPack: name, userId: 2 });
    assert.equal(saved.status, 204);
    assert.equal(saved.headers.get("set-cookie"), null);
    assert.deepEqual(calls.splice(0), [
      ["/api/v1/me/avatar-pack", { method: "PUT", body: { avatarPack: name } }],
    ]);
  }

  reply = () => ({
    ok: false,
    status: 401,
    code: "UNAUTHENTICATED",
    message: "로그인이 필요해요.",
  });
  assert.equal((await put({ avatarPack: DEFAULT_AVATAR_PACK })).status, 401);
  reply = () => {
    throw new TypeError("끊김");
  };
  assert.equal((await put({ avatarPack: DEFAULT_AVATAR_PACK })).status, 502);
});
