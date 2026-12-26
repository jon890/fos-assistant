import assert from "node:assert/strict";
import { spawn, spawnSync } from "node:child_process";
import { once } from "node:events";
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { test, type TestContext } from "node:test";

import "../shared/test-slot.ts";
import { withRootModel } from "../stack/hermes-bundle.ts";
import { CONFIG_WRITE, LOCAL_MODEL_TIERS } from "../stack/model-route.ts";
import {
  PROFILE_TEMPLATE,
  readModelSection,
  withModelSection,
} from "./hermes-config.ts";
import { CLAUDE_TIERS, SUBSCRIPTION } from "./personal-subscription.ts";
import {
  LOCAL_PROVIDERS,
  describeRoute,
  providerStates,
  routeConfigModels,
  routeModel,
  usesSubscription,
} from "./provider-route.ts";
import {
  readRested,
  readRoute,
  setRested,
  type RoutePaths,
} from "./route-state.ts";
import {
  restBlocker,
  restProblem,
  routeBlocker,
  routeStatus,
  syncPastStaleList,
  syncRoute,
} from "./route-sync.ts";
import {
  restSlotReport,
  routeCheck,
  stopWatch,
  watchAlive,
  watchRoute,
} from "./route-watch.ts";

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
    [...providerStates(auth, now).values()]
      .map((state) => state.kind)
      .slice(0, 2);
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
  assert.deepEqual(routeModel(edited, { before, written: [written] }, open), {
    model: edited,
  });
  assert.deepEqual(routeModel(written, { before, written: [written] }, open), {
    model: before,
  });
});

test("설정 파일마다 바꿀 모델과 원래 모델의 기록을 정한다", () => {
  const model = { provider: FIRST.provider, model: FIRST.model };
  const claude = { provider: SUBSCRIPTION.provider, model: SUBSCRIPTION.model };
  const config = { origin: "config.yaml", subscribable: true };
  const blocked = providerStates(pool([limited(RESET)], []), NOW, true);
  const record = { before: model, written: [claude] };
  // 토큰을 받지 못한 자리는 Claude 로 바꾸지 않는다
  assert.deepEqual(
    routeConfigModels(
      {
        "config.yaml": { ...config, model },
        group: { ...config, model, subscribable: false },
      },
      {},
      blocked,
      false,
    ),
    { models: { "config.yaml": claude }, replaced: { "config.yaml": record } },
  );
  // 바꾼 동안 만든 자리는 기록이 없어도 물려받은 파일의 원래 모델로 되돌린다
  assert.deepEqual(
    routeConfigModels(
      { later: { ...config, model: claude } },
      { "config.yaml": record },
      providerStates(pool([{}], []), NOW, true),
      false,
    ),
    { models: { later: model }, replaced: {} },
  );
  // 이름만 있는 기본 제공자는 단계표가 비었을 때만 바꾼다
  const unselected = { provider: "fos-unselected", model: "fos-unselected" };
  for (const empty of [true, false])
    assert.deepEqual(
      routeConfigModels(
        { agent: { ...config, model: unselected } },
        {},
        providerStates(pool([{}], []), NOW),
        empty,
      ).models,
      empty ? { agent: model } : {},
    );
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
    /쓸 수 있는 모델 계정이 없다.*login grok.*AI 구독/,
  );
  const subscribed = describeRoute(
    providerStates(pool([limited(RESET)], []), NOW, true),
  );
  assert.match(
    subscribed,
    new RegExp(`^${SUBSCRIPTION.provider}/${SUBSCRIPTION.model} `),
  );
});

/** 슬롯 폴더와 단계표를 흉내 낸다. 단계표는 저장한 값을 다시 읽는다. */
function slot(t: TestContext, profiles: string[]) {
  const dir = mkdtempSync(join(tmpdir(), "provider-route-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const paths: RoutePaths = {
    auth: join(dir, "auth.json"),
    hermesHome: join(dir, "home"),
    sourceHome: join(dir, "source"),
    run: join(dir, "run"),
    rest: join(dir, "shared", "rest.json"),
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
    table: {
      tiers: [] as object[],
      groupDefaultTier: null as string | null,
      groupDefaultCategory: null as string | null,
      personal: undefined as object[] | undefined,
    },
    puts: 0,
    putStatus: 204,
    /** 계정마다 넣은 구독 토큰이다. 없는 계정은 로그인할 수 없다. */
    subscriptions: { admin: null, evaluation: null } as Record<
      string,
      string | null
    >,
    subscriptionPuts: 0,
    /** 요청을 보낸 계정들이다. */
    callers: new Set<string>(),
    /** 참이면 토큰을 넣은 뒤 응답하지 않는다. */
    loseAnswer: false,
    /** Hermes 모델 목록에 없는 모델이다. 이 모델이 든 단계표는 400 으로 거절한다. */
    refused: undefined as string | undefined,
    refusals: 0,
    /** 단계표를 읽은 바로 뒤에 부른다. 그 사이 관리자가 저장한 것을 흉내 낸다. */
    onRead: undefined as (() => void) | undefined,
    /** 설정 파일을 바꾸기 바로 앞에 부른다. 그 사이 대시보드가 쓴 것을 흉내 낸다. */
    onWrite: undefined as (() => void) | undefined,
    /** 단계를 모두 비운 표를 저장하기 바로 앞에 부른다. */
    onClear: undefined as (() => void) | undefined,
    enabled: undefined as unknown,
  };
  /** 새 에이전트 profile 이 받는 설치 묶음의 설정 틀이다. 실제 틀을 쓴다. */
  const template = join(paths.hermesHome, PROFILE_TEMPLATE);
  const judgeCalls: [string, Record<string, string>][] = [];
  /** 토큰을 받은 profile 에 대시보드 plugin 이 남기는 표식이다. */
  const mark = (name: string, on: boolean) => {
    const file = join(
      config(name),
      `.fos-model-provider-${SUBSCRIPTION.id}.json`,
    );
    if (!on) rmSync(file, { force: true });
    else if (existsSync(config(name))) writeFileSync(file, "{}");
  };
  const judge = (method: "PUT" | "DELETE", body: Record<string, string>) => {
    mark("fos-mid-turn-judge", method === "PUT");
    judgeCalls.push([method, body]);
    writeFileSync(
      join(config("fos-mid-turn-judge"), ".env"),
      method === "PUT" ? `CLAUDE_CODE_OAUTH_TOKEN=${body.value}\n` : "",
    );
  };
  const request = async (
    who: string,
    method: string,
    route: string,
    body?: unknown,
  ) => {
    server.callers.add(who);
    if (route.startsWith("/ai-subscriptions")) {
      if (!(who in server.subscriptions))
        return new Response(null, { status: 401 });
      if (method === "GET")
        return Response.json([
          {
            provider: SUBSCRIPTION.id,
            // 실제 응답은 토큰을 넣지 않은 줄도 보이고, 넣었으면 credential 에 앞부분과 상태를 담는다
            credential: server.subscriptions[who]
              ? {
                  prefix: server.subscriptions[who].slice(0, 4),
                  state: "ACTIVE",
                }
              : null,
          },
        ]);
      server.subscriptionPuts += 1;
      if (who === "admin") mark("local-admin", method === "PUT");
      server.subscriptions[who] =
        method === "PUT" ? (body as { value: string }).value : null;
      if (server.loseAnswer) throw new Error("응답 없음");
      return Response.json({});
    }
    if (route === "/admin/quality/evaluation-user")
      return Response.json({
        missing: "evaluation" in server.subscriptions ? [] : ["USER"],
      });
    if (method === "GET") {
      const answer = Response.json(server.table);
      server.onRead?.();
      return answer;
    }
    if (server.putStatus !== 204)
      return new Response(null, { status: server.putStatus });
    const saved = body as {
      tiers: object[];
      defaultTier: string;
      defaultCategory?: string | null;
      personal?: object;
    };
    if (
      server.refused &&
      JSON.stringify(saved.tiers).includes(server.refused)
    ) {
      server.refusals += 1;
      return new Response(null, { status: 400 });
    }
    if (!saved.tiers.some((it) => "model" in it)) server.onClear?.();
    server.puts += 1;
    server.enabled = saved.personal ?? server.enabled;
    server.table = {
      tiers: saved.tiers,
      groupDefaultTier: saved.defaultTier,
      groupDefaultCategory: saved.defaultCategory ?? null,
      personal: undefined,
    };
    return new Response(null, { status: 204 });
  };
  const logs: string[] = [];
  return {
    paths,
    server,
    logs,
    judgeCalls,
    addProfile,
    /** 설치 묶음을 두고 틀의 원문을 돌려준다. `up` 이 묶음을 다시 두는 것도 이것이다. */
    installTemplate: () => {
      const source = join(
        import.meta.dirname,
        "../../../hermes/profile-template/config.yaml.template",
      );
      const text = readFileSync(source, "utf-8");
      mkdirSync(dirname(template), { recursive: true });
      writeFileSync(template, text);
      return text;
    },
    /** 대시보드 plugin 처럼 틀을 그대로 써서 새 에이전트를 만든다. */
    createAgent: (name: string) =>
      addProfile(name, readFileSync(template, "utf-8")),
    /** 사용자가 기본 슬롯에 넣거나 지운 토큰이다. */
    source: (value: string | undefined) => {
      const admin = join(paths.sourceHome, "profiles/local-admin");
      mkdirSync(admin, { recursive: true });
      writeFileSync(
        join(admin, ".env"),
        `OTHER=1\n${value ? `CLAUDE_CODE_OAUTH_TOKEN=${value}\n` : ""}`,
      );
    },
    text: (name: string) =>
      readFileSync(join(config(name), "config.yaml"), "utf-8"),
    auth: (value: object) => writeFileSync(paths.auth, JSON.stringify(value)),
    sync: (defaults?: typeof LOCAL_MODEL_TIERS, share = false) =>
      syncRoute(paths, (line) => logs.push(line), {
        defaults,
        share,
        judge,
        // 컨테이너 안에서 도는 실제 스크립트를 임시 폴더에 돌린다
        writeConfigs: (files) => {
          server.onWrite?.();
          const result = spawnSync("python3", ["-c", CONFIG_WRITE], {
            input: JSON.stringify({ root: paths.hermesHome, files }),
            encoding: "utf-8",
          });
          if (result.status !== 0) throw new Error(result.stderr);
        },
        request,
        admin: () => "admin",
        evaluation: () => "evaluation",
      }),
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

test("모델이 목록에 없어 저장이 거절되면 단계를 비워 기본 모델로 돌고, 목록에 돌아오면 채운다", async (t) => {
  const s = slot(t, []);
  s.auth(pool([{}], [{}]));
  await s.sync(LOCAL_MODEL_TIERS);

  // 넘어갈 모델이 거절되면 한도에 걸린 모델을 단계에 남기지 않는다
  s.auth(pool([limited(inAnHour())], [{}]));
  s.server.refused = SECOND.model;
  await s.sync(LOCAL_MODEL_TIERS);
  assert.deepEqual(s.tierModels(), []);
  assert.equal(readModelSection(s.text("root"))?.model, SECOND.model);

  // 되돌릴 모델이 거절돼도 멈추지 않고, 거절된 표를 주기마다 다시 보내지 않는다
  s.auth(pool([{}], [{}]));
  s.server.refused = FIRST.model;
  await s.sync(LOCAL_MODEL_TIERS);
  assert.deepEqual(s.tierModels(), []);
  assert.equal(readModelSection(s.text("root"))?.model, FIRST.model);
  const refusals = s.server.refusals;
  await s.sync(LOCAL_MODEL_TIERS);
  assert.equal(s.server.refusals, refusals);

  s.server.refused = undefined;
  t.mock.timers.enable({ apis: ["Date"], now: Date.now() + 11 * 60_000 });
  await s.sync(LOCAL_MODEL_TIERS);
  assert.deepEqual(s.tierModels(), tiersOf(FIRST));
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

const TOKEN = "fake-subscription-0123456789";

test("공용 계정이 모두 막히면 토큰을 나눠 넣고 단계를 비워 Claude 구독으로 돌고, 풀리면 단계와 강도를 되돌린다", async (t) => {
  const s = slot(t, ["local-admin", "fos-mid-turn-judge"]);
  const original = s.text("root");
  s.auth(pool([{}], []));
  s.source(TOKEN);
  await s.sync(LOCAL_MODEL_TIERS);
  assert.equal(s.server.subscriptionPuts, 0, "한도가 남았으면 넣지 않는다");

  s.auth(pool([limited(inAnHour())], []));
  await s.sync(LOCAL_MODEL_TIERS);
  assert.deepEqual(s.server.subscriptions, { admin: TOKEN, evaluation: TOKEN });
  assert.equal(s.judgeCalls.length, 1);
  assert.deepEqual(s.tierModels(), []);
  assert.equal(s.server.table.groupDefaultTier, "MEDIUM");
  for (const name of ["root", "local-admin", "fos-mid-turn-judge"])
    assert.deepEqual(readModelSection(s.text(name)), {
      provider: SUBSCRIPTION.provider,
      model: SUBSCRIPTION.model,
    });

  // 다시 돌아도 쓰지 않는다. 비운 단계표를 기본값으로 채우지도 않는다
  const before = [s.server.puts, s.server.subscriptionPuts];
  await s.sync(LOCAL_MODEL_TIERS);
  assert.deepEqual([s.server.puts, s.server.subscriptionPuts], before);
  assert.equal(s.judgeCalls.length, 1);

  s.auth(pool([{}], []));
  await s.sync(LOCAL_MODEL_TIERS);
  assert.deepEqual(s.tierModels(), tiersOf(FIRST));
  assert.equal(s.text("root"), original);
});

test("구독 토큰은 로그와 상태 파일에 남지 않는다", async (t) => {
  const s = slot(t, ["fos-mid-turn-judge"]);
  s.auth(pool([limited(inAnHour())], []));
  s.source(TOKEN);
  await s.sync(LOCAL_MODEL_TIERS);
  const kept =
    s.logs.join("\n") +
    readFileSync(join(s.paths.run, "provider-route.json"), "utf-8");
  assert.ok(!kept.includes(TOKEN.slice(0, 16)));
});

test("사용자가 토큰을 바꾸면 다시 넣고, 지우면 나눠 넣은 것도 모두 지운다", async (t) => {
  const s = slot(t, ["fos-mid-turn-judge"]);
  s.auth(pool([limited(inAnHour())], []));
  s.source(TOKEN);
  await s.sync();
  s.source(`${TOKEN}x`);
  await s.sync();
  assert.equal(s.server.subscriptions.evaluation, `${TOKEN}x`);
  s.source(undefined);
  await s.sync();
  assert.deepEqual(s.server.subscriptions, { admin: null, evaluation: null });
  assert.equal(s.judgeCalls.at(-1)?.[0], "DELETE");
  assert.deepEqual(readRoute(s.paths).shared, {});
});

test("토큰을 넣다가 응답을 받지 못해도, 사용자가 토큰을 지우면 그 사본까지 지운다", async (t) => {
  const s = slot(t, []);
  s.auth(pool([limited(inAnHour())], []));
  s.source(TOKEN);
  s.server.loseAnswer = true;
  await assert.rejects(s.sync(), /응답 없음/);
  assert.equal(s.server.subscriptions.admin, TOKEN, "서버에는 이미 들어갔다");
  s.server.loseAnswer = false;
  s.source(undefined);
  await s.sync();
  assert.deepEqual(s.server.subscriptions, { admin: null, evaluation: null });
});

test("기본 슬롯에서는 사용자가 넣은 관리자 토큰을 건드리지 않고, 아직 없는 평가 사용자는 생긴 뒤에 넣는다", async (t) => {
  const s = slot(t, []);
  s.paths.sourceHome = s.paths.hermesHome;
  s.auth(pool([limited(inAnHour())], []));
  s.source(TOKEN);
  delete s.server.subscriptions.evaluation;
  await s.sync();
  assert.equal(s.server.subscriptionPuts, 0);
  assert.ok(
    !s.server.callers.has("evaluation"),
    "없는 평가 사용자의 토큰으로 부르면 기본 비서 없는 사용자가 생긴다",
  );
  s.server.subscriptions.evaluation = null;
  await s.sync();
  assert.deepEqual(s.server.subscriptions, { admin: null, evaluation: TOKEN });
});

const claudeModels = (...ids: string[]) =>
  ids.map((id) => ({ id, source: "LISTED" }));

test("한 번도 정하지 않은 Claude 범주만 켜고, 관리자가 정해 둔 범주는 두고, 공용 단계는 그대로 보낸다", async (t) => {
  const s = slot(t, []);
  s.auth(pool([{}], []));
  await s.sync(LOCAL_MODEL_TIERS);
  const category = {
    id: SUBSCRIPTION.id,
    installable: true,
    enabled: false,
    models: [] as object[],
    tiers: LOCAL_MODEL_TIERS.tiers.map(({ tier }) => ({ tier, model: null })),
  };
  s.server.table.personal = [category];
  await s.sync();
  assert.equal(s.server.enabled, undefined, "목록을 읽기 전에는 켜지 않는다");

  category.models = claudeModels("claude-haiku-5-5", "claude-sonnet-5-6");
  s.server.table.personal = [category];
  await s.sync();
  assert.deepEqual(s.server.enabled, {
    [SUBSCRIPTION.id]: {
      enabled: true,
      tiers: LOCAL_MODEL_TIERS.tiers.map(({ tier }) => ({
        tier,
        ...CLAUDE_TIERS[tier],
      })),
    },
  });
  assert.equal(routeBlocker(s.paths), undefined);
  assert.deepEqual(s.tierModels(), tiersOf(FIRST));

  s.server.enabled = undefined;
  s.server.table.personal = [
    { ...category, tiers: [{ tier: "MEDIUM", model: "claude-opus-5-5" }] },
  ];
  await s.sync();
  assert.equal(s.server.enabled, undefined);
});

test("Claude 범주의 처음 값은 운영처럼 INSTANT 가 Haiku 5.5 high, MEDIUM 이 Sonnet 5.6 medium 이다", () => {
  assert.deepEqual(CLAUDE_TIERS.INSTANT, {
    model: "claude-haiku-5-5",
    reasoningEffort: "high",
  });
  assert.deepEqual(CLAUDE_TIERS.MEDIUM, {
    model: "claude-sonnet-5-6",
    reasoningEffort: "medium",
  });
});

test("처음 값의 모델이 목록에 없으면 다른 모델로 채우지 않고 까닭을 남겨 멈추고, 목록에 생기면 켜고 풀린다", async (t) => {
  const s = slot(t, []);
  s.auth(pool([limited(inAnHour())], [{}]));
  const category = (...models: string[]) => [
    {
      id: SUBSCRIPTION.id,
      installable: true,
      enabled: false,
      models: claudeModels(...models),
      tiers: LOCAL_MODEL_TIERS.tiers.map(({ tier }) => ({ tier })),
    },
  ];
  s.server.table.personal = category("claude-sonnet-5-6");
  await s.sync();
  assert.equal(s.server.enabled, undefined);
  assert.match(routeBlocker(s.paths) ?? "", /목록에 claude-haiku-5-5 이 없다/);
  assert.ok(routeStatus(s.paths).some((it) => /claude-haiku-5-5/.test(it)));
  assert.equal(
    readModelSection(s.text("root"))?.provider,
    SECOND.provider,
    "한도 전환은 이어 간다",
  );
  const lines = s.logs.length;
  await s.sync();
  assert.equal(s.logs.length, lines, "같은 까닭을 주기마다 적지 않는다");

  s.server.table.personal = category("claude-haiku-5-5", "claude-sonnet-5-6");
  await s.sync();
  assert.match(JSON.stringify(s.server.enabled), /claude-haiku-5-5/);
  assert.equal(routeBlocker(s.paths), undefined);
});

test("켜지 못한 까닭이 남았으면 감시가 살아 있어도 다시 맞추고, 옛 목록이 오면 선언을 다시 물을 때까지 기다려 풀린다", async (t) => {
  const s = slot(t, []);
  s.auth(pool([{}], []));
  const category = (...models: string[]) => [
    {
      id: SUBSCRIPTION.id,
      installable: true,
      enabled: false,
      models: claudeModels(...models),
      tiers: LOCAL_MODEL_TIERS.tiers.map(({ tier }) => ({ tier })),
    },
  ];
  let watching = true;
  await watchRoute(
    s.paths,
    () => {},
    async () => {},
    async () => {
      if (!watching) return;
      watching = false;
      assert.equal(routeCheck(s.paths), undefined, "문제가 없으면 그대로 둔다");
      s.server.table.personal = category("claude-sonnet-5-6");
      await s.sync();
      assert.equal(routeCheck(s.paths), "restart");
      stopWatch(s.paths);
    },
  );

  const waits: number[] = [];
  const settle = (after: string[]) =>
    syncPastStaleList(
      s.paths,
      () => {},
      () => s.sync(),
      async (ms) => {
        waits.push(ms);
        s.server.table.personal = category(...after);
      },
    );
  await settle(["claude-sonnet-5-6"]);
  assert.match(
    routeBlocker(s.paths) ?? "",
    /claude-haiku-5-5/,
    "새 목록에도 없으면 그대로 멈춘다",
  );
  await settle(["claude-haiku-5-5", "claude-sonnet-5-6"]);
  assert.equal(routeBlocker(s.paths), undefined);
  assert.equal(waits.length, 2);
  assert.ok(
    waits.every((ms) => ms > 30_000),
    "Control Plane 이 선언을 들고 있는 30초보다 오래 기다린다",
  );
  await settle([]);
  assert.equal(waits.length, 2, "문제가 없으면 기다리지 않는다");
});

test("Control Plane 이 Claude 범주의 처음 값을 거절하면 조용히 넘기지 않고 까닭을 남겨 멈춘다", async (t) => {
  const s = slot(t, []);
  s.auth(pool([{}], []));
  await s.sync(LOCAL_MODEL_TIERS);
  s.server.table.personal = [
    {
      id: SUBSCRIPTION.id,
      installable: true,
      enabled: false,
      models: claudeModels("claude-haiku-5-5", "claude-sonnet-5-6"),
      tiers: [{ tier: "INSTANT" }],
    },
  ];
  s.server.putStatus = 400;
  await s.sync();
  assert.match(routeBlocker(s.paths) ?? "", /저장을 거절했다/);
});

test("Claude 로 도는 동안 설치된 Claude Code 의 Sonnet 이 바뀌면 따라 바꾸고, 풀리면 원래 모델로 되돌린다", async (t) => {
  const s = slot(t, ["local-admin"]);
  const original = s.text("root");
  const list = (id: string) => {
    s.server.table.personal = [
      {
        id: SUBSCRIPTION.id,
        installable: true,
        enabled: true,
        models: [{ id, source: "LISTED" }],
        tiers: [],
      },
    ];
  };
  const model = () => readModelSection(s.text("root"))?.model;
  s.source(TOKEN);
  s.auth(pool([limited(inAnHour())], []));
  await s.sync();
  assert.equal(model(), SUBSCRIPTION.model, "목록이 없으면 별칭으로 돈다");
  list("claude-sonnet-5-6");
  await s.sync();
  assert.equal(model(), "claude-sonnet-5-6");
  list("claude-sonnet-5-7");
  await s.sync();
  assert.equal(model(), "claude-sonnet-5-7");
  assert.match(routeStatus(s.paths)[0], /\/claude-sonnet-5-7 /);
  s.server.table.personal = undefined;
  await s.sync();
  assert.equal(model(), "claude-sonnet-5-7", "읽지 못하면 앞서 찾은 모델이다");

  s.auth(pool([{}], []));
  await s.sync();
  assert.equal(s.text("root"), original);
});

test("맞추는 사이 관리자가 단계표를 바꾸면 덮어쓰지 않고, 다음 주기에 새 표로 맞춘다", async (t) => {
  const s = slot(t, []);
  s.auth(pool([{}], [{}]));
  await s.sync(LOCAL_MODEL_TIERS);
  s.auth(pool([limited(inAnHour())], [{}]));
  s.server.onRead = () => {
    s.server.onRead = undefined;
    s.server.table = { ...s.server.table, groupDefaultTier: "HIGH" };
  };
  await assert.rejects(s.sync(), /관리자가 단계표를 바꿨다/);
  assert.deepEqual(s.tierModels(), tiersOf(FIRST));
  await s.sync();
  assert.equal(s.server.table.groupDefaultTier, "HIGH");
  assert.deepEqual(s.tierModels(), tiersOf(SECOND));
  s.auth(pool([{}], [{}]));
  await s.sync();
  assert.deepEqual(s.tierModels(), tiersOf(FIRST));
});

test("맞추는 사이 대시보드가 설정에 더한 값을 지우지 않고, 다음 주기에 그 위에서 모델만 바꾼다", async (t) => {
  const s = slot(t, ["local-admin"]);
  s.auth(pool([{}], [{}]));
  await s.sync(LOCAL_MODEL_TIERS);
  s.auth(pool([limited(inAnHour())], [{}]));
  const added = `${s.text("local-admin")}mcp_servers:\n  새로: {}\n`;
  s.server.onWrite = () => {
    s.server.onWrite = undefined;
    s.addProfile("local-admin", added);
  };
  await assert.rejects(s.sync(), /맞추는 사이 바뀐 설정.*local-admin/);
  assert.equal(s.text("local-admin"), added);
  await s.sync();
  assert.match(s.text("local-admin"), /mcp_servers:\n {2}새로: \{\}/);
  assert.equal(
    readModelSection(s.text("local-admin"))?.provider,
    SECOND.provider,
  );
  s.auth(pool([{}], [{}]));
  await s.sync();
  assert.equal(s.text("local-admin"), added);
});

test("Codex 에서 Grok, Claude 로 연달아 넘어가다 쓰기가 실패해도 Codex 로 되돌아온다", async (t) => {
  const s = slot(t, ["local-admin"]);
  const original = s.text("root");
  s.source(TOKEN);
  s.auth(pool([{}], [{}]));
  await s.sync(LOCAL_MODEL_TIERS);
  s.auth(pool([limited(inAnHour())], [{}]));
  await s.sync();
  assert.deepEqual(s.tierModels(), tiersOf(SECOND));

  s.auth(pool([limited(inAnHour())], [limited(inAnHour())]));
  s.server.onWrite = () => {
    throw new Error("설정 쓰기 실패");
  };
  await assert.rejects(s.sync(), /설정 쓰기 실패/);
  await assert.rejects(s.sync(), /설정 쓰기 실패/);
  s.server.onWrite = undefined;
  s.server.putStatus = 503;
  await assert.rejects(s.sync(), /HTTP 503/);
  await assert.rejects(s.sync(), /HTTP 503/);
  s.server.putStatus = 204;
  await s.sync();
  assert.deepEqual(s.tierModels(), []);

  s.auth(pool([{}], [{}]));
  await s.sync();
  assert.deepEqual(s.tierModels(), tiersOf(FIRST));
  for (const name of ["root", "local-admin"])
    assert.equal(s.text(name), original);
  const { tiers, files } = readRoute(s.paths);
  assert.deepEqual({ tiers, files }, { tiers: {}, files: {} });
});

test("평가를 Claude 로 고정하면 공용 계정이 남아 있어도 토큰을 넣고, 공용 모델은 그대로 둔다", async (t) => {
  const s = slot(t, []);
  s.source(TOKEN);
  s.auth(pool([{}], [{}]));
  await s.sync(LOCAL_MODEL_TIERS);
  assert.equal(s.server.subscriptions.evaluation, null);
  await s.sync(undefined, true);
  assert.equal(s.server.subscriptions.evaluation, TOKEN);
  assert.deepEqual(s.tierModels(), tiersOf(FIRST));
  assert.equal(readModelSection(s.text("root"))?.provider, FIRST.provider);
});

test("토큰을 받지 못하는 그룹 에이전트는 Claude 로 바꾸지 않고, root 에서 물려받았으면 원래 모델을 쓸 수 있을 때 돌린다", async (t) => {
  const s = slot(t, ["local-admin", "group-agent"]);
  const original = s.text("group-agent");
  s.source(TOKEN);
  s.auth(pool([limited(inAnHour())], [{}]));
  await s.sync(LOCAL_MODEL_TIERS);
  assert.equal(
    readModelSection(s.text("group-agent"))?.provider,
    SECOND.provider,
    "공용 계정으로는 바꾼다",
  );

  s.auth(pool([limited(inAnHour())], [limited(inAnHour())]));
  await s.sync();
  const provider = (name: string) => readModelSection(s.text(name))?.provider;
  assert.equal(provider("local-admin"), SUBSCRIPTION.provider);
  assert.equal(provider("group-agent"), SECOND.provider);

  // 공용 계정이 모두 막혔으면 물려받은 설정에 둔다. 막힌 모델로 돌려도 실행은 실패한다
  s.addProfile("group-later", s.text("root"));
  await s.sync();
  assert.equal(provider("group-later"), SUBSCRIPTION.provider);

  // 둘째 계정만 풀리면 그 계정으로, 모두 풀리면 원래 모델로 간다
  s.auth(pool([limited(inAnHour())], [{}]));
  await s.sync();
  assert.equal(provider("group-later"), SECOND.provider);

  s.auth(pool([{}], [{}]));
  await s.sync();
  for (const name of ["root", "local-admin", "group-agent", "group-later"])
    assert.equal(s.text(name), original);
});

test("설정 틀의 이름만 있는 기본 제공자는 공용 계정이 없을 때만 토큰이 있는 profile 에서 Claude 로 바꾸고, 풀리면 되돌린다", async (t) => {
  const s = slot(t, ["local-admin", "group-agent"]);
  const unselected = withModelSection(s.text("root"), {
    provider: "fos-unselected",
    model: "fos-unselected",
  });
  for (const name of ["local-admin", "group-agent"])
    s.addProfile(name, unselected);
  const provider = (name: string) => readModelSection(s.text(name))?.provider;
  s.source(TOKEN);
  s.auth(pool([limited(inAnHour())], [{}]));
  await s.sync(LOCAL_MODEL_TIERS);
  assert.equal(provider("local-admin"), "fos-unselected");

  s.auth(pool([limited(inAnHour())], [limited(inAnHour())]));
  await s.sync();
  assert.equal(provider("local-admin"), SUBSCRIPTION.provider);
  assert.equal(provider("group-agent"), "fos-unselected");

  s.auth(pool([{}], [{}]));
  await s.sync();
  for (const name of ["local-admin", "group-agent"])
    assert.equal(s.text(name), unselected);
});

test("방금 만든 에이전트에 구독 토큰이 도착하기 전에는 로그인 없는 공용 모델로 바꾸지 않는다", async (t) => {
  // 로그인한 공용 계정이 없고 구독 토큰만 있는 슬롯이다. root 는 Claude 로 바뀐다
  const s = slot(t, ["local-admin"]);
  s.source(TOKEN);
  s.auth(pool([], []));
  await s.sync(LOCAL_MODEL_TIERS);
  const provider = (name: string) => readModelSection(s.text(name))?.provider;
  assert.equal(provider("root"), SUBSCRIPTION.provider);

  // 새 profile 은 root 를 물려받고, 토큰은 몇 초 뒤에 온다. 그 사이 감시가 돈다
  s.addProfile("new-agent", s.text("root"));
  await s.sync();
  assert.equal(provider("new-agent"), SUBSCRIPTION.provider);

  writeFileSync(
    join(
      s.paths.hermesHome,
      "profiles/new-agent",
      `.fos-model-provider-${SUBSCRIPTION.id}.json`,
    ),
    "{}",
  );
  await s.sync();
  assert.equal(provider("new-agent"), SUBSCRIPTION.provider);
});

test("단계표 저장이 거절돼 비면 새 에이전트도 처음부터 공용 모델을 갖고, 단계가 채워지면 틀의 기본값으로 되돌린다", async (t) => {
  const s = slot(t, []);
  const original = s.installTemplate();
  const section = (name: string) => readModelSection(s.text(name));
  const first = { provider: FIRST.provider, model: FIRST.model };
  s.createAgent("before-refusal");
  s.auth(pool([{}], []));
  s.server.refused = FIRST.model;
  await s.sync(LOCAL_MODEL_TIERS);
  assert.deepEqual(s.tierModels(), []);
  assert.deepEqual(section("before-refusal"), first);
  s.createAgent("after-refusal");
  assert.deepEqual(section("after-refusal"), first);

  // 거절된 표를 다시 보내지 않는 주기와 up 이 묶음을 다시 둔 뒤에도 같다
  s.installTemplate();
  await s.sync(LOCAL_MODEL_TIERS);
  s.createAgent("after-up");
  await s.sync(LOCAL_MODEL_TIERS);
  for (const name of ["before-refusal", "after-refusal", "after-up"])
    assert.deepEqual(section(name), first);

  // 단계가 채워지면 틀과, 틀에서 받은 profile 을 모두 되돌린다
  s.server.refused = undefined;
  t.mock.timers.enable({ apis: ["Date"], now: Date.now() + 11 * 60_000 });
  s.createAgent("just-before-fill");
  await s.sync(LOCAL_MODEL_TIERS);
  assert.deepEqual(s.tierModels(), tiersOf(FIRST));
  s.createAgent("after-fill");
  for (const name of [
    "before-refusal",
    "after-refusal",
    "after-up",
    "just-before-fill",
    "after-fill",
  ])
    assert.equal(s.text(name), original);
});

test("쓰던 단계표를 비울 때는 새 에이전트가 쓸 모델을 먼저 넣는다", async (t) => {
  const s = slot(t, []);
  s.installTemplate();
  s.auth(pool([{}], [{}]));
  await s.sync(LOCAL_MODEL_TIERS);
  s.auth(pool([limited(inAnHour())], [{}]));
  s.server.refused = SECOND.model;
  let seen: string | undefined;
  s.server.onClear = () => {
    s.createAgent("during-clear");
    seen = readModelSection(s.text("during-clear"))?.provider;
  };
  await s.sync(LOCAL_MODEL_TIERS);
  assert.deepEqual(s.tierModels(), []);
  assert.equal(seen, SECOND.provider);
});

test("구독으로 도는 차례에 만든 비공개 에이전트는 감시를 기다리지 않고 Claude 로 시작하고, 풀리면 틀의 기본값으로 되돌린다", async (t) => {
  const s = slot(t, ["local-admin"]);
  const original = s.installTemplate();
  const provider = (name: string) => readModelSection(s.text(name))?.provider;
  s.source(TOKEN);
  s.auth(pool([limited(inAnHour())], []));
  await s.sync(LOCAL_MODEL_TIERS);
  s.createAgent("new-agent");
  assert.equal(provider("new-agent"), SUBSCRIPTION.provider);
  // 토큰의 표식이 오기 전에 감시가 돌아도 모델을 잃지 않는다
  await s.sync(LOCAL_MODEL_TIERS);
  assert.equal(provider("new-agent"), SUBSCRIPTION.provider);

  s.auth(pool([{}], []));
  await s.sync(LOCAL_MODEL_TIERS);
  assert.deepEqual(s.tierModels(), tiersOf(FIRST));
  s.createAgent("after-fill");
  for (const name of ["new-agent", "after-fill"])
    assert.equal(s.text(name), original);
  assert.equal(provider("local-admin"), FIRST.provider);
});

test("Claude 구독은 앞선 공용 계정이 모두 막혔을 때만 쓰는 차례다", () => {
  const uses = (auth: object, token: boolean) =>
    usesSubscription(providerStates(auth, NOW, token));
  assert.equal(uses(pool([limited(RESET)], []), true), true);
  assert.equal(uses(pool([limited(RESET)], []), false), false);
  assert.equal(uses(pool([{}], []), true), false);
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

const rest = (s: ReturnType<typeof slot>, ...names: string[]) =>
  setRested(s.paths.rest, names, true);
const resume = (s: ReturnType<typeof slot>, ...names: string[]) =>
  setRested(s.paths.rest, names, false);

test("Codex 만 쉬게 하면 한도가 남아도 Grok 으로 가고, 풀면 Codex 로 되돌아온다", async (t) => {
  const s = slot(t, ["local-admin"]);
  const original = s.text("root");
  s.auth(pool([{}], [{}]));
  await s.sync(LOCAL_MODEL_TIERS);
  rest(s, "codex");
  await s.sync();
  assert.deepEqual(s.tierModels(), tiersOf(SECOND));
  assert.equal(readModelSection(s.text("root"))?.provider, SECOND.provider);
  const lines = routeStatus(s.paths).join("\n");
  assert.match(lines, /Codex 쉬게 함/);
  assert.match(lines, /쉬는 provider: Codex\..*resume codex/);
  resume(s, "codex");
  await s.sync();
  assert.deepEqual(s.tierModels(), tiersOf(FIRST));
  assert.equal(s.text("root"), original);
});

test("Codex 와 Grok 을 함께 쉬게 하면 Claude 구독으로 돌고, 처음 띄운 빈 단계표도 채우지 않는다", async (t) => {
  const s = slot(t, ["local-admin"]);
  s.source(TOKEN);
  s.auth(pool([{}], [{}]));
  rest(s, "codex", "grok");
  await s.sync(LOCAL_MODEL_TIERS);
  assert.deepEqual(s.tierModels(), []);
  assert.equal(
    readModelSection(s.text("local-admin"))?.provider,
    SUBSCRIPTION.provider,
  );
  assert.equal(restProblem(s.paths), undefined);
});

test("다 쉬게 했는데 Claude 토큰이 없으면 Codex 가 남은 채라 up 과 회귀를 멈출 안내를 내고, 토큰을 넣으면 풀린다", async (t) => {
  const s = slot(t, []);
  s.auth(pool([{}], [{}]));
  await s.sync(LOCAL_MODEL_TIERS);
  rest(s, "codex", "grok");
  await s.sync(LOCAL_MODEL_TIERS);
  // 바꿀 곳이 없어 단계표와 설정은 Codex 그대로다
  assert.deepEqual(s.tierModels(), tiersOf(FIRST));
  assert.equal(readModelSection(s.text("root"))?.provider, FIRST.provider);
  assert.match(
    restProblem(s.paths) ?? "",
    /쓸 수 있는 모델 계정이 없다.*"AI 구독" 에 Claude 구독 토큰.*resume codex grok/,
  );
  s.source(TOKEN);
  assert.equal(restProblem(s.paths), undefined);
});

test("쉬게 함 때문이 아니면 계정이 모두 막혀도 up 과 회귀를 멈추지 않는다", async (t) => {
  const s = slot(t, []);
  s.auth(pool([limited(inAnHour())], []));
  assert.equal(restBlocker(s.paths), undefined);
  // 로그인한 적 없는 Grok 을 쉬게 해도 풀어서 쓸 수 있는 계정이 생기지 않는다
  rest(s, "grok");
  assert.equal(restProblem(s.paths), undefined);
});

test("쉬게 한 뒤 단계표를 저장하지 못했으면 up 과 회귀를 멈추고, 맞추면 풀린다", async (t) => {
  const s = slot(t, []);
  s.auth(pool([{}], [{}]));
  await s.sync(LOCAL_MODEL_TIERS);
  rest(s, "codex");
  s.server.putStatus = 503;
  await assert.rejects(s.sync(), /HTTP 503/);
  assert.match(restBlocker(s.paths) ?? "", /아직 맞추지 못해/);
  s.server.putStatus = 204;
  await s.sync();
  assert.equal(restBlocker(s.paths), undefined);
});

test("쉬는 동안 사람이 고친 모델은 풀어도 그대로 둔다", async (t) => {
  const s = slot(t, ["local-admin"]);
  s.auth(pool([{}], [{}]));
  await s.sync(LOCAL_MODEL_TIERS);
  rest(s, "codex");
  await s.sync();
  const edited = withModelSection(s.text("local-admin"), {
    provider: SECOND.provider,
    model: "human-choice",
  });
  s.addProfile("local-admin", edited);
  resume(s, "codex");
  await s.sync();
  assert.equal(s.text("local-admin"), edited);
});

test("rest 는 공용 계정 이름만 받고, 잘못된 이름이 섞이면 아무것도 바꾸지 않는다", (t) => {
  const s = slot(t, []);
  assert.throws(() => rest(s, "codex", "claude"), /claude 은 쉬게 할 수 없다/);
  assert.throws(() => rest(s), /하나 이상/);
  assert.deepEqual(readRested(s.paths.rest), {});
  rest(s, "grok");
  resume(s, "codex");
  assert.deepEqual(Object.keys(readRested(s.paths.rest)), [SECOND.provider]);
});

test("rest 뒤 슬롯마다 다음 주기에 바뀌는지, 옛 감시인지, 감시가 멈췄는지 알린다", async (t) => {
  const { paths } = slot(t, []);
  const report = () => restSlotReport([{ name: "a", paths }])[0];
  assert.match(report(), /감시가 멈춰/);
  // 옛 코드의 감시는 pid 표식만 남긴다
  writeFileSync(join(paths.run, "provider-route.pid"), "1");
  assert.match(report(), /옛 코드/);
  setRested(paths.rest, ["codex"], true);
  assert.match(routeStatus(paths).join("\n"), /옛 코드/);
  let during = "";
  await watchRoute(
    paths,
    () => {},
    async () => {
      during = report();
    },
    async () => stopWatch(paths),
  );
  assert.match(during, /다음 주기/);
});

test("다른 슬롯이 쉬게 함을 저장하는 동안에는 기다렸다가 쓰고, 앞서 저장한 것을 지우지 않는다", async (t) => {
  const { paths } = slot(t, []);
  const lock = `${paths.rest}.lock`;
  mkdirSync(lock, { recursive: true });
  writeFileSync(join(lock, "pid"), String(process.pid));
  const stack = join(import.meta.dirname, "../stack/model-route.ts");
  const child = spawn(process.execPath, [
    "--input-type=module",
    "-e",
    `const { setRestedLocked } = await import(${JSON.stringify(stack)});
     setRestedLocked(${JSON.stringify(paths.rest)}, ["grok"], true);`,
  ]);
  t.after(() => child.kill());
  // 기다린다는 줄이 나온 뒤에 잠금을 쥔 쪽이 먼저 저장한다
  await once(child.stderr, "data");
  setRested(paths.rest, ["codex"], true);
  rmSync(lock, { recursive: true });
  const [code] = await once(child, "exit");
  assert.equal(code, 0);
  assert.deepEqual(
    Object.keys(readRested(paths.rest)).sort(),
    [FIRST.provider, SECOND.provider].sort(),
  );
});

test("resume 을 맞추다 중간에 실패한 뒤 다시 rest 하면, 옛 기록이 있어도 up 과 회귀를 멈춘다", async (t) => {
  const s = slot(t, []);
  s.auth(pool([{}], [{}]));
  await s.sync(LOCAL_MODEL_TIERS);
  rest(s, "codex");
  await s.sync();
  resume(s, "codex");
  s.server.putStatus = 503;
  await assert.rejects(s.sync(), /HTTP 503/);
  rest(s, "codex");
  assert.match(restBlocker(s.paths) ?? "", /아직 맞추지 못해/);
  s.server.putStatus = 204;
  await s.sync();
  assert.equal(restBlocker(s.paths), undefined);
});
