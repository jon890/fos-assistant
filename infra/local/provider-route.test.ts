import assert from "node:assert/strict";
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  statSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test, type TestContext } from "node:test";

import { LOCAL_MODEL_TIERS, withRootModel } from "./local-stack.ts";
import {
  LOCAL_PROVIDERS,
  describeRoute,
  providerStates,
  readModelSection,
  readRoute,
  routeModel,
  routeStatus,
  syncRoute,
  stopWatch,
  watchAlive,
  watchRoute,
  withModelSection,
  type RoutePaths,
} from "./provider-route.ts";

const [FIRST, SECOND] = LOCAL_PROVIDERS;
const NOW = Date.parse("2026-12-18T10:00:00Z");
const RESET = Date.parse("2026-12-21T22:30:05Z");

const limited = (resetAt: number) => ({
  last_status: "exhausted",
  last_status_at: NOW / 1000 - 60,
  last_error_reset_at: resetAt / 1000,
});
const pool = (first: object[], second: object[]) => ({
  credential_pool: { [FIRST.provider]: first, [SECOND.provider]: second },
});

test("로그인 파일의 한도 기록으로 provider 가 한도인지, 쓸 수 있는지, 로그인이 없는지 나눈다", () => {
  const kinds = (auth: object, now = NOW) =>
    [...providerStates(auth, now).values()].map((state) => state.kind);
  assert.deepEqual(kinds(pool([limited(RESET)], [{ last_status: "ok" }])), [
    "limited",
    "ready",
  ]);
  assert.deepEqual(kinds(pool([limited(RESET)], []), RESET), [
    "ready",
    "login",
  ]);
  assert.deepEqual(kinds({}), ["login", "login"]);
  assert.deepEqual(kinds(pool([{ last_status: "dead" }], [{}])), [
    "login",
    "ready",
  ]);
  // 계정이 둘이면 하나만 남아도 쓸 수 있다
  assert.deepEqual(kinds(pool([limited(RESET), {}], [])), ["ready", "login"]);
  // 계정 목록 없이 로그인 상태만 적힌 provider 도 쓸 수 있다
  assert.deepEqual(kinds({ providers: { [SECOND.provider]: {} } }), [
    "login",
    "ready",
  ]);
});

test("풀리는 시각이 없는 한도 기록은 한 시간 뒤 다시 써 본다", () => {
  const entry = { last_status: "exhausted", last_status_at: NOW / 1000 };
  const at = (now: number) =>
    providerStates(pool([entry], []), now).get(FIRST.provider)?.kind;
  assert.equal(at(NOW + 59 * 60_000), "limited");
  assert.equal(at(NOW + 60 * 60_000), "ready");
});

test("사람이 고른 다른 provider 와 전환 중에 사람이 고친 모델은 건드리지 않는다", () => {
  const states = providerStates(pool([limited(RESET)], [{}]), NOW);
  const own = { provider: "openrouter", model: "x" };
  assert.deepEqual(routeModel(own, undefined, states), { model: own });

  const before = { provider: FIRST.provider, model: "old" };
  const written = { provider: SECOND.provider, model: SECOND.model };
  const edited = { provider: SECOND.provider, model: "사람이 고른 모델" };
  const open = providerStates(pool([{}], [{}]), NOW);
  assert.deepEqual(routeModel(edited, { before, written }, open), {
    model: edited,
  });
  assert.deepEqual(routeModel(written, { before, written }, open), {
    model: before,
  });
});

test("Hermes 설정은 최상위 model 절의 provider 와 모델만 바꾼다", () => {
  const text =
    "# 머리말\nmodel:\n  default: old\n  provider: openai-codex\n  context_length: 1\nproviders:\n  x:\n    provider: keep\n    default: keep\n";
  assert.deepEqual(readModelSection(text), {
    provider: "openai-codex",
    model: "old",
  });
  assert.equal(
    withModelSection(text, { provider: "p", model: "m" }),
    text
      .replace("default: old", "default: m")
      .replace("provider: openai-codex", "provider: p"),
  );
  assert.equal(readModelSection("plugins: {}\n"), undefined);
  // 처음 만드는 root 설정도 이 절을 읽을 수 있는 꼴이어야 전환된다
  assert.equal(readModelSection(withRootModel(""))?.provider, FIRST.provider);
});

test("status 한 줄에 지금 쓰는 모델과 한도가 풀리는 한국 시각을 보이고, 쓸 곳이 없으면 할 일을 알린다", () => {
  const line = describeRoute(providerStates(pool([limited(RESET)], [{}]), NOW));
  assert.match(line, new RegExp(`^${SECOND.provider}/${SECOND.model} `));
  assert.match(line, /2026-12-22 07:30 KST/);
  assert.match(
    describeRoute(providerStates(pool([limited(RESET)], []), NOW)),
    /쓸 수 있는 모델 계정이 없다.*login grok/,
  );
});

/** 슬롯 폴더와 단계표를 흉내 낸다. 단계표는 저장한 값을 다시 읽는다. */
function slot(t: TestContext, profiles: string[]) {
  const dir = mkdtempSync(join(tmpdir(), "provider-route-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const paths: RoutePaths = {
    auth: join(dir, "auth.json"),
    hermesHome: join(dir, "home"),
    run: join(dir, "run"),
  };
  mkdirSync(paths.run);
  const config = (name: string) =>
    join(paths.hermesHome, name === "root" ? "" : `profiles/${name}`);
  const addProfile = (name: string, text: string) => {
    mkdirSync(config(name), { recursive: true });
    writeFileSync(join(config(name), "config.yaml"), text, { mode: 0o600 });
  };
  for (const name of ["root", ...profiles])
    addProfile(name, `${withRootModel("")}plugins: {}\n`);
  const server = {
    table: { tiers: [] as object[], groupDefaultTier: null as string | null },
    puts: 0,
    putStatus: 204,
  };
  const request = async (
    _token: string,
    method: string,
    _route: string,
    body?: unknown,
  ) => {
    if (method === "GET") return Response.json(server.table);
    if (server.putStatus !== 204)
      return new Response(null, { status: server.putStatus });
    const saved = body as { tiers: object[]; defaultTier: string };
    server.puts += 1;
    server.table = { tiers: saved.tiers, groupDefaultTier: saved.defaultTier };
    return new Response(null, { status: 204 });
  };
  const logs: string[] = [];
  return {
    paths,
    server,
    logs,
    addProfile,
    text: (name: string) =>
      readFileSync(join(config(name), "config.yaml"), "utf-8"),
    mode: (name: string) =>
      statSync(join(config(name), "config.yaml")).mode & 0o777,
    auth: (value: object) => writeFileSync(paths.auth, JSON.stringify(value)),
    sync: (defaults?: typeof LOCAL_MODEL_TIERS) =>
      syncRoute(
        paths,
        (line) => logs.push(line),
        defaults,
        request,
        () => "token",
      ),
    tierModels: () =>
      (
        server.table.tiers as {
          provider?: string;
          model?: string;
          reasoningEffort?: string;
        }[]
      )
        .filter((it) => it.provider)
        .map((it) => `${it.provider}/${it.model}/${it.reasoningEffort}`),
  };
}

const inAnHour = () => Date.now() + 3_600_000;
const tiersOf = ({ provider, model }: { provider: string; model: string }) =>
  ["low", "medium", "high"].map((effort) => `${provider}/${model}/${effort}`);

test("한도에 걸리면 단계표와 모든 Hermes 설정을 바꾸고, 풀리면 원래 모델로 되돌린다", async (t) => {
  const s = slot(t, ["local-admin"]);
  const original = s.text("root");
  s.auth(pool([{}], [{}]));
  await s.sync(LOCAL_MODEL_TIERS);
  assert.deepEqual(s.tierModels(), tiersOf(FIRST));
  assert.equal(s.text("root"), original);

  s.auth(pool([limited(inAnHour())], [{}]));
  await s.sync();
  assert.deepEqual(s.tierModels(), tiersOf(SECOND));
  for (const name of ["root", "local-admin"])
    assert.equal(readModelSection(s.text(name))?.provider, SECOND.provider);
  assert.equal(s.mode("local-admin"), 0o600);

  // 같은 상태로 다시 돌면 저장도 로그도 하지 않는다
  const [puts, lines] = [s.server.puts, s.logs.length];
  await s.sync();
  assert.deepEqual([s.server.puts, s.logs.length], [puts, lines]);

  // 바꾼 동안 만든 profile 은 바꾼 root 를 물려받는다. 함께 되돌아와야 한다
  s.addProfile("made-later", s.text("root"));
  s.auth(pool([{}], [{}]));
  await s.sync();
  assert.deepEqual(s.tierModels(), tiersOf(FIRST));
  for (const name of ["root", "local-admin", "made-later"])
    assert.equal(s.text(name), original);
  const { tiers, files } = readRoute(s.paths);
  assert.deepEqual({ tiers, files }, { tiers: {}, files: {} });
  assert.equal(s.logs.length, 3);
});

test("처음 띄울 때 이미 한도면 빈 단계표를 남은 provider 로 채우고, 풀리면 기본 모델이 된다", async (t) => {
  const s = slot(t, []);
  s.auth(pool([limited(inAnHour())], [{}]));
  await s.sync(LOCAL_MODEL_TIERS);
  assert.deepEqual(s.tierModels(), tiersOf(SECOND));
  s.auth(pool([{}], [{}]));
  await s.sync();
  assert.deepEqual(s.tierModels(), tiersOf(FIRST));
});

test("쓸 수 있는 provider 가 없으면 아무것도 바꾸지 않고 할 일을 로그로 남긴다", async (t) => {
  const s = slot(t, []);
  s.auth(pool([{}], []));
  await s.sync(LOCAL_MODEL_TIERS);
  s.auth(pool([limited(inAnHour())], []));
  await s.sync();
  assert.deepEqual(s.tierModels(), tiersOf(FIRST));
  assert.equal(readModelSection(s.text("root"))?.provider, FIRST.provider);
  assert.match(s.logs.at(-1) ?? "", /login grok/);
});

test("쓸 수 있는 계정이 없으면 빈 단계표를 두고, 로그인하면 채운다", async (t) => {
  const s = slot(t, []);
  s.auth(pool([limited(inAnHour())], []));
  await s.sync(LOCAL_MODEL_TIERS);
  assert.equal(s.server.puts, 0);
  s.auth(pool([limited(inAnHour())], [{}]));
  await s.sync(LOCAL_MODEL_TIERS);
  assert.deepEqual(s.tierModels(), tiersOf(SECOND));
});

test("단계표 저장이 실패해도 원래 모델의 기록을 잃지 않고 다음에 바꾸고 되돌린다", async (t) => {
  const s = slot(t, []);
  s.auth(pool([{}], [{}]));
  await s.sync(LOCAL_MODEL_TIERS);
  s.auth(pool([limited(inAnHour())], [{}]));
  s.server.putStatus = 503;
  await assert.rejects(s.sync(), /HTTP 503/);
  assert.deepEqual(s.tierModels(), tiersOf(FIRST));
  assert.equal(routeStatus(s.paths).length, 2, "맞추지 못한 것을 알린다");
  s.server.putStatus = 204;
  await s.sync();
  assert.equal(routeStatus(s.paths).length, 1);
  assert.deepEqual(s.tierModels(), tiersOf(SECOND));
  s.auth(pool([{}], [{}]));
  await s.sync();
  assert.deepEqual(s.tierModels(), tiersOf(FIRST));
});

test("감시는 실패해도 이어 돌고, 표식을 지우면 끝나며 다시 만들지 않는다", async (t) => {
  const { paths } = slot(t, []);
  const logs: string[] = [];
  let rounds = 0;
  await watchRoute(
    paths,
    (line) => logs.push(line),
    async () => {
      rounds += 1;
      assert.ok(watchAlive(paths));
      if (rounds < 3) throw new Error("응답 없음");
    },
    async () => {
      if (rounds === 3) stopWatch(paths);
    },
  );
  assert.equal(rounds, 3);
  assert.equal(logs.length, 1, "같은 실패는 한 번만 적는다");
  assert.equal(watchAlive(paths), false);
  assert.ok(!existsSync(join(paths.run, "provider-route.pid")));
});

test("Control Plane 이 오래 답하지 않으면 감시가 스스로 끝난다", async (t) => {
  const { paths } = slot(t, []);
  const logs: string[] = [];
  await watchRoute(
    paths,
    (line) => logs.push(line),
    async () => {
      throw new Error("응답 없음");
    },
    async () => {},
  );
  assert.match(logs.at(-1) ?? "", /감시를 끝낸다/);
  assert.equal(watchAlive(paths), false);
});
