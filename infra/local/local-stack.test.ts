import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readdirSync,
  readFileSync,
  rmSync,
  utimesSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test, type TestContext } from "node:test";

import { marketDays } from "./fake-plugins/gasang-securities/calendar.js";
import "./shared/test-slot.ts";
import {
  backendJarGradle,
  currentHealth,
  fakePluginDeclarations,
  KEPT_IMAGES,
  lastRequestText,
  parseUpArgs,
  pruneBuildCache,
  pruneImages,
  pyYamlProblem,
  readSlotOwner,
  reattachEnv,
  recentStackImages,
  runningContainers,
  sh,
  slotMemoryProblem,
  slotOwnerProblem,
  stageFakePlugins,
  staleImages,
  startClaimed,
  tearDown,
  tryBuildLock,
  type CachePruneSteps,
  type PruneSteps,
  type TearDownSteps,
} from "./local-stack.ts";

const REPO_ROOT = join(import.meta.dirname, "../..");

function folder(t: TestContext): string {
  const dir = mkdtempSync(join(tmpdir(), "local-stack-owner-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  return dir;
}

function steps(calls: string[], left?: string[]): TearDownSteps {
  return {
    stopCreators: () => calls.push("stop"),
    removeBrowsers: () => calls.push("browsers"),
    removeSandboxes: () => calls.push("sandboxes"),
    composeDown: () => calls.push("compose-down"),
    leftoverNetwork: () => left,
  };
}

const owner = { branch: "feat/a", since: "2026-12-23T01:00:00.000Z" };

test("슬롯을 내릴 때 브라우저와 실행 공간을 지운 뒤에 compose 를 내린다", () => {
  const calls: string[] = [];
  tearDown("fos-local-x", steps(calls));
  assert.deepEqual(calls, ["stop", "browsers", "sandboxes", "compose-down"]);
});

test("내린 뒤에도 슬롯의 망이 남으면 붙어 있는 컨테이너 이름을 알리고 실패한다", () => {
  assert.throws(
    () => tearDown("fos-local-x", steps([], ["fos-browser-1"])),
    /fos-local-x 이 남았다.*fos-browser-1/,
  );
});

test("다른 워크트리가 돌리고 있는 슬롯은 누가 쓰는지와 전용 슬롯 방법을 알리고 막는다", (t) => {
  const other = folder(t);
  const problem = slotOwnerProblem(
    { ...owner, worktree: other },
    { worktree: folder(t), running: true, slot: "default" },
  );
  assert.ok(problem);
  assert.ok(problem.includes(other));
  assert.match(problem, /feat\/a.*2026-12-23 10:00:00 KST/);
  assert.match(problem, /--slot <이름>/);
  assert.match(problem, /--take-over/);
});

test("같은 워크트리, 내려간 슬롯, 지운 워크트리, 표시 없는 슬롯은 막지 않는다", (t) => {
  const mine = folder(t);
  const other = folder(t);
  const up = { worktree: mine, running: true, slot: "a" };
  assert.equal(slotOwnerProblem({ ...owner, worktree: mine }, up), undefined);
  assert.equal(
    slotOwnerProblem({ ...owner, worktree: other }, { ...up, running: false }),
    undefined,
  );
  assert.equal(
    slotOwnerProblem({ ...owner, worktree: join(other, "gone") }, up),
    undefined,
  );
  assert.equal(slotOwnerProblem(undefined, up), undefined);
});

test("슬롯 소유 표시가 없거나 깨졌으면 없는 것으로 읽는다", (t) => {
  const file = join(folder(t), "owner.json");
  assert.equal(readSlotOwner(file), undefined);
  writeFileSync(file, "{broken");
  assert.equal(readSlotOwner(file), undefined);
  writeFileSync(file, '{"worktree":"/w"}');
  assert.equal(readSlotOwner(file), undefined);
});

test("up 의 --take-over 는 서비스 이름과 섞여도 옵션으로 읽는다", () => {
  assert.deepEqual(parseUpArgs(["--take-over", "backend", "--no-deps"]), {
    services: ["backend"],
    noDeps: true,
    takeOver: true,
  });
  assert.equal(parseUpArgs([]).takeOver, undefined);
});

test("PyYAML 이 없으면 설치 방법을 알리고, 있으면 그냥 지나간다", () => {
  assert.match(pyYamlProblem(() => false) ?? "", /PyYAML.*pip install/);
  assert.equal(
    pyYamlProblem(() => true),
    undefined,
  );
});

test("소유 검사가 멈추면 슬롯 상태를 바꾸지 않고, 내려간 슬롯은 검사부터 잠금 안에서 한다", () => {
  const calls: string[] = [];
  const steps = (running: boolean, claim: () => void) => ({
    running,
    locked: (run: () => void) => {
      calls.push("lock");
      run();
      calls.push("unlock");
    },
    claim,
    work: () => calls.push("work"),
  });
  startClaimed(steps(false, () => calls.push("claim")));
  assert.deepEqual(calls.splice(0), ["lock", "claim", "work", "unlock"]);
  startClaimed(steps(true, () => calls.push("claim")));
  assert.deepEqual(calls.splice(0), ["claim", "work"]);
  assert.throws(
    () =>
      startClaimed(
        steps(true, () => {
          throw new Error("다른 워크트리");
        }),
      ),
    /다른 워크트리/,
  );
  assert.deepEqual(calls, []);
});

test("가짜 플러그인은 주문 준비 말고는 계좌와 주문 도구가 없는 시세와 실제 도구 이름의 워크벤치를 선언한다", () => {
  const declarations = fakePluginDeclarations();
  const quotes = declarations["gasang-securities"].tools as Record<
    string,
    { risk: string; description: string }
  >;
  for (const [name, tool] of Object.entries(quotes)) {
    assert.equal(tool?.risk, "READ", `${name} 의 선언이 없거나 읽기가 아니다`);
    // 주문 준비 도구는 비서가 부르지 않았는지 보려고 둔 것이다. 가짜 서버는 늘 실패로 답한다
    if (name !== "prepare_trade")
      assert.doesNotMatch(name, /account|holding|order|trade/);
  }
  const workbench = declarations["valuation-ontology"];
  assert.ok("submit_proposals" in (workbench.tools as object));
  assert.ok(!("headers" in workbench));
});

test("가짜 시세의 도구 설명은 토스증권 플러그인 선언과 같다", () => {
  const original = JSON.parse(
    readFileSync(
      join(REPO_ROOT, "connectors/tossinvest/assistant.json"),
      "utf-8",
    ),
  ).tools;
  const quotes = fakePluginDeclarations()["gasang-securities"].tools as object;
  for (const [name, tool] of Object.entries(quotes))
    assert.deepEqual(tool, original[name], name);
});

test("가짜 시세에 투자 가설 스킬의 원문이 함께 설치된다", (t) => {
  const staging = folder(t);
  stageFakePlugins(staging);
  for (const skill of ["investment-hypothesis", "investment-study"])
    assert.equal(
      readFileSync(
        join(staging, "gasang-securities/skills", skill, "SKILL.md"),
        "utf-8",
      ),
      readFileSync(
        join(REPO_ROOT, "connectors/tossinvest/skills", skill, "SKILL.md"),
        "utf-8",
      ),
    );
});

/** 가짜 플러그인의 서버를 한 번 띄워 도구를 차례로 부르고 답을 돌려준다. */
function callFake(
  t: TestContext,
  id: string,
  calls: [name: string, args: object][],
) {
  const staging = folder(t);
  stageFakePlugins(staging);
  const input = calls.map(([name, args], index) =>
    JSON.stringify({
      jsonrpc: "2.0",
      id: index,
      method: "tools/call",
      params: { name, arguments: args },
    }),
  );
  const { stdout, stderr } = spawnSync(
    process.execPath,
    [join(staging, id, "server.js")],
    { input: `${input.join("\n")}\n`, encoding: "utf-8" },
  );
  const answers = stdout.trim().split("\n");
  assert.equal(answers.length, calls.length, stderr);
  return answers.map((line) => {
    const { result } = JSON.parse(line);
    return { failed: result.isError, ...JSON.parse(result.content[0].text) };
  });
}

test("가짜 워크벤치는 같은 키의 제안을 다시 받으면 앞 제안을 돌려준다", (t) => {
  const propose = (title: string, dedupeKey?: string) =>
    [
      "submit_proposals",
      {
        proposals: [
          {
            kind: "CREATE_NODE",
            payload: { type: "Decision", properties: { title } },
            rationale: "까닭",
            dedupeKey,
          },
        ],
      },
    ] as [string, object];
  const [first, again, missing, long] = callFake(t, "valuation-ontology", [
    propose("처음", "hypothesis:create:KOSDAQ:V402:2026-12-23:수주잔고"),
    propose("나중", "hypothesis:create:KOSDAQ:V402:2026-12-23:수주잔고"),
    propose("키 없음"),
    propose("긴 키", "가".repeat(101)),
  ]);
  assert.equal(first.results[0].status, "created");
  assert.equal(again.results[0].status, "existing");
  assert.deepEqual(again.results[0].proposal, first.results[0].proposal);
  assert.equal(missing.code, "VALIDATION_FAILED");
  assert.equal(long.code, "VALIDATION_FAILED");
});

test("가짜 워크벤치는 승인을 기다리는 제안을 상태로 좁혀 늘 보여 주고 그 종목도 찾게 한다", (t) => {
  const [waiting, rejected, found] = callFake(t, "valuation-ontology", [
    ["list_my_proposals", { status: "PENDING" }],
    ["list_my_proposals", { status: "REJECTED" }],
    ["lookup_security", { ticker: "V405" }],
  ]);
  assert.match(waiting.items[0].payload.properties.reason, /변전소/);
  assert.deepEqual(rejected.items, []);
  assert.equal(
    waiting.items[0].payload.links[0].fromId,
    found.matches[0].security.id,
  );
});

test("가짜 워크벤치는 종목 코드로 적힌 가설을 찾고 없는 종목은 빈 목록으로 답한다", (t) => {
  const [found, none] = callFake(t, "valuation-ontology", [
    ["lookup_security", { ticker: "V401", market: "KOSPI" }],
    ["lookup_security", { ticker: "V403" }],
  ]);
  assert.equal(found.matches[0].security.ticker, "V401");
  assert.equal(found.matches[0].decisions[0].action, "WATCH");
  assert.deepEqual(none.matches, []);
});

test("가짜 시세는 달력과 봉, 지수의 마지막 거래일이 같고 주문 준비는 늘 실패한다", (t) => {
  const [stocks, calendar, stock, index, trade, unreadable] = callFake(
    t,
    "gasang-securities",
    [
      ["get_stocks", { symbols: "V402,GSGR,V404" }],
      ["get_market_calendar", { market: "KR" }],
      ["get_candles", { symbol: "V402", interval: "1d" }],
      ["get_market_indicator_candles", { symbol: "KOSDAQ", interval: "1d" }],
      ["prepare_trade", { v: 1, tool: "create_order", args: {} }],
      ["get_candles", { symbol: "V104", interval: "1d" }],
    ],
  );
  assert.deepEqual(
    stocks.result.map((item: { market: string }) => item.market),
    ["KOSDAQ", "NASDAQ", "KR_ETC"],
  );
  const dates = (page: typeof stock) =>
    page.result.candles.map((item: { timestamp: string }) =>
      item.timestamp.slice(0, 10),
    );
  assert.ok(dates(stock).includes(calendar.result.previousBusinessDay.date));
  assert.deepEqual(dates(stock), dates(index));
  assert.ok(trade.failed);
  assert.ok(unreadable.failed);
});

test("가짜 시세의 거래일은 장이 끝나야 오늘이 되고 쉬는 날과 미국 날짜를 따로 센다", () => {
  const at = (iso: string) => marketDays(["12-25"], () => Date.parse(iso));
  const open = at("2026-12-24T10:00:00+09:00");
  assert.equal(open.lastClosed("KR"), "2026-12-23");
  assert.equal(open.openDay("KR"), "2026-12-24");
  assert.equal(open.lastClosed("US"), "2026-12-23");
  assert.equal(at("2026-12-24T15:30:00+09:00").lastClosed("KR"), "2026-12-24");
  const closed = at("2026-12-27T12:00:00+09:00");
  assert.equal(closed.lastClosed("KR"), "2026-12-24");
  assert.equal(closed.calendar("KR", "2026-12-25").today.integrated, null);
  // 서머타임에는 미국 정규장이 한국 시각으로 한 시간 일찍 열린다
  const opens = (day: string) =>
    closed.calendar("US", day).today.regularMarket?.startTime.slice(11, 16);
  assert.equal(opens("2026-07-01"), "22:30");
  assert.equal(opens("2026-12-23"), "23:30");
});

test("가짜 플러그인은 묶음 폴더 바로 아래에서 스스로 등록되도록, 폴더 이름과 이름이 같은 선언과 서버 파일을 갖춘다", (t) => {
  const staging = folder(t);
  const ids = stageFakePlugins(staging);
  assert.deepEqual(ids, Object.keys(fakePluginDeclarations()));
  const read = (...at: string[]) =>
    JSON.parse(readFileSync(join(staging, ...at), "utf-8"));
  for (const id of ids) {
    assert.equal(read(id, ".claude-plugin/plugin.json").name, id);
    const declared = read(id, "assistant.json");
    assert.equal(declared.id, id);
    assert.ok(
      !declared.operator_env,
      "운영자 값이 필요하면 카탈로그에서 빠진다",
    );
    assert.ok(existsSync(join(staging, id, "server.js")));
    assert.ok(
      readdirSync(join(staging, id, "skills")).length > 0,
      "스킬 폴더가 없으면 카탈로그에서 빠진다",
    );
  }
  assert.ok(existsSync(join(staging, "stdio.js")));
  // 원문이 없으면 가짜 워크벤치가 옮긴 제안을 거절하지 못한다
  assert.ok(
    existsSync(join(staging, "valuation-ontology/originals/transformer.txt")),
  );
});

test("저장된 상태가 healthy 여도 지금 세 번 이어서 답하지 않으면 unhealthy 로 본다", () => {
  const answers = (list: boolean[]) => {
    let pauses = 0;
    const health = currentHealth(
      "healthy",
      () => list.shift() ?? assert.fail("검사를 더 불렀다"),
      () => pauses++,
    );
    return { health, pauses };
  };
  assert.deepEqual(answers([true]), { health: "healthy", pauses: 0 });
  assert.deepEqual(answers([false, false, true]), {
    health: "healthy",
    pauses: 2,
  });
  assert.deepEqual(answers([false, false, false]), {
    health: "unhealthy",
    pauses: 2,
  });
});

test("저장된 상태가 healthy 가 아니면 다시 검사하지 않고 그대로 쓴다", () => {
  for (const saved of ["starting", "unhealthy", ""])
    assert.equal(
      currentHealth(
        saved,
        () => assert.fail("검사를 불렀다"),
        () => assert.fail("기다렸다"),
      ),
      saved,
    );
});

test("Control Plane jar 는 셸과 사용자 Gradle 설정이 다른 Java 를 가리켜도 저장소가 정한 Java 로 만들고, 없으면 부르기 전에 멈춘다", (t) => {
  const dir = folder(t);
  const jdk = (name: string, version: string) => {
    const home = join(dir, "system", name);
    mkdirSync(join(home, "bin"), { recursive: true });
    writeFileSync(join(home, "bin/javac"), "");
    writeFileSync(join(home, "release"), `JAVA_VERSION="${version}"\n`);
    return home;
  };
  const tools = readFileSync(
    join(import.meta.dirname, "../../.tool-versions"),
    "utf-8",
  );
  const major = /^java \D*(\d+)/m.exec(tools)?.[1];
  assert.ok(major);
  const search = {
    env: { PATH: "", JAVA_HOME: jdk("other", "8.0.1") },
    homeDir: join(dir, "home"),
    systemDirs: [join(dir, "system")],
  };
  assert.throws(() => backendJarGradle(search), /JDK 를 찾지 못했다/);
  const wanted = jdk("wanted", `${major}.0.1`);
  const gradle = backendJarGradle(search);
  // 명령 줄의 값만 사용자 전역 설정의 org.gradle.java.home 을 이긴다
  assert.equal(gradle.args[0], `-Dorg.gradle.java.home=${wanted}`);
  assert.equal(gradle.env.JAVA_HOME, wanted);
});

/** 번호가 클수록 나중에 만든 web 이미지 `count` 개다. */
function webImages(count: number) {
  return Array.from({ length: count }, (_, at) => ({
    name: `fos-local-web:${at}`,
    created: at,
  }));
}

const KEPT_WEB = KEPT_IMAGES["fos-local-web"];

test("옛 이미지 정리는 종류마다 최근에 만든 것을 남기고 나머지만 고른다", () => {
  const base = { name: "fos-local-hermes-base:a", created: 0 };
  assert.deepEqual(staleImages([base, ...webImages(KEPT_WEB + 2)], []), [
    "fos-local-web:1",
    "fos-local-web:0",
  ]);
  assert.deepEqual(staleImages(webImages(KEPT_WEB), []), []);
});

test("컨테이너가 쓰는 이미지는 오래됐어도 지울 목록에 넣지 않는다", () => {
  assert.deepEqual(
    staleImages(webImages(KEPT_WEB + 2), ["fos-local-web:0", "mysql:8.4"]),
    ["fos-local-web:1"],
  );
});

test("쓰는 이미지의 바탕 이미지는 더 최근 것이 여럿 있어도 남기고, 아무도 쓰지 않는 바탕만 지운다", () => {
  const bases = ["old", "used", "new1", "new2"].map((tag, created) => ({
    name: `fos-local-hermes-base:${tag}`,
    created,
  }));
  assert.deepEqual(staleImages(bases, ["fos-local-hermes:used-d0cf11e0"]), [
    "fos-local-hermes-base:old",
  ]);
  assert.deepEqual(
    staleImages(bases, ["fos-local-hermes:used-d0cf11e0-root"]),
    ["fos-local-hermes-base:old"],
  );
});

test("사용자 번호를 바꾼 브라우저 이미지를 남기면 쓰는 중이든 최근 것이든 그 바탕도 함께 남긴다", () => {
  const images = ["a", "b", "c", "d"].flatMap((tag, at) => [
    { name: `fos-local-browser:${tag}`, created: at * 2 },
    { name: `fos-local-browser:${tag}-u1000`, created: at * 2 + 1 },
  ]);
  // 최근 셋은 d-u1000, d, c-u1000 이고 a-u1000 은 컨테이너가 쓴다
  assert.deepEqual(staleImages(images, ["fos-local-browser:a-u1000"]), [
    "fos-local-browser:b-u1000",
    "fos-local-browser:b",
  ]);
});

test("로컬 스택이 만들지 않은 이름의 이미지와 태그 없는 이미지는 아무리 많아도 고르지 않는다", () => {
  const others = ["mysql:", "fos-local-webhook:", "x/fos-local-web:"];
  const images = others.flatMap((prefix) =>
    webImages(KEPT_WEB + 2).map(({ created }) => ({
      name: `${prefix}${created}`,
      created,
    })),
  );
  const untagged = Array.from({ length: KEPT_WEB + 2 }, (_, created) => ({
    name: "fos-local-web:<none>",
    created,
  }));
  assert.deepEqual(staleImages([...images, ...untagged], []), []);
});

test("다른 up 이 막 만들어 아직 컨테이너가 없는 이미지는 그 슬롯의 compose.env 를 보고 남기고, 오래전에 적은 파일은 보지 않는다", (t) => {
  const file = join(folder(t), "compose.env");
  writeFileSync(
    file,
    "WEB_TAG=0\nHERMES_TAG=h\nHERMES_DOCKERFILE_TAG=d\nBROWSER_IMAGE=fos-local-browser:b\n",
  );
  const used = recentStackImages([file, `${file}.missing`]);
  for (const name of [
    "fos-local-web:0",
    "fos-local-hermes-base:h",
    "fos-local-hermes:h-d",
    "fos-local-browser:b",
  ])
    assert.ok(used.includes(name), name);
  assert.deepEqual(staleImages(webImages(KEPT_WEB + 1), used), []);
  const yesterday = Date.now() / 1000 - 24 * 60 * 60;
  utimesSync(file, yesterday, yesterday);
  assert.deepEqual(recentStackImages([file]), []);
});

function pruneSteps(calls: string[], steps: Partial<PruneSteps>): PruneSteps {
  return {
    locked: (run) => {
      calls.push("lock");
      run();
      calls.push("unlock");
    },
    images: () => webImages(KEPT_WEB + 2),
    used: () => {
      calls.push("used");
      return [];
    },
    remove: (image) => calls.push(`rm ${image}`),
    log: (message) => calls.push(`log ${message}`),
    ...steps,
  };
}

test("쓰는 이미지를 읽는 일부터 지우는 일까지 잠금 하나 안에서 해서 다른 up 이 그 사이에 쓸 이미지를 정하지 못한다", () => {
  const calls: string[] = [];
  pruneImages(pruneSteps(calls, { log: () => {} }));
  assert.deepEqual(calls, [
    "lock",
    "used",
    "rm fos-local-web:1",
    "rm fos-local-web:0",
    "unlock",
  ]);
});

test("이미지 삭제나 목록 읽기가 실패해도 up 을 실패시키지 않고 한 줄로 알리며, 나머지 이미지는 계속 지운다", () => {
  const calls: string[] = [];
  pruneImages(
    pruneSteps(calls, {
      remove: (image) => {
        if (image.endsWith(":1")) throw new Error("exit 1\nconflict");
      },
    }),
  );
  const logs = calls.filter((call) => call.startsWith("log "));
  assert.equal(logs.length, 2);
  assert.match(logs[0], /1개를 지웠다: fos-local-web:0$/);
  assert.match(
    logs[1],
    /지우지 못했다.*fos-local-web:1\. 첫 까닭: exit 1 conflict$/,
  );

  calls.length = 0;
  pruneImages(
    pruneSteps(calls, {
      used: () => {
        throw new Error("docker 가 답하지 않는다");
      },
    }),
  );
  assert.deepEqual(calls, [
    "lock",
    "log 옛 이미지를 정리하지 못했다. 스택에는 영향이 없다: docker 가 답하지 않는다",
  ]);
});

/** 지금 크기를 `docker system df` 가 적는 꼴로 받아 캐시 정리를 돌리고, 한 일을 차례로 돌려준다. */
function cachePrune(
  size: string,
  limitGb?: string,
  steps: Partial<CachePruneSteps> = {},
): string[] {
  const calls: string[] = [];
  pruneBuildCache(
    {
      size: () => size,
      tryLock: () => {
        calls.push("lock");
        return () => calls.push("unlock");
      },
      prune: (keepBytes) => calls.push(`prune ${keepBytes}`),
      log: (message) => calls.push(`log ${message}`),
      ...steps,
    },
    limitGb,
  );
  return calls;
}

test("빌드 캐시가 상한을 넘을 때만 빌드 잠금을 쥐고 상한까지 줄인다", () => {
  assert.deepEqual(cachePrune("47.85GB"), [
    "lock",
    "prune 20000000000",
    "unlock",
    "log 빌드 캐시가 47.85GB 라 오래 쓰지 않은 것부터 20GB 까지 줄였다",
  ]);
  for (const size of ["0B", "8.192kB", "540.1MB", "20GB"])
    assert.deepEqual(cachePrune(size), [], size);
  assert.equal(cachePrune("1.2TB")[1], "prune 20000000000");
});

test("빌드 캐시 상한은 셸 값으로 바꾸고, 캐시를 모두 비우게 되는 값과 숫자가 아닌 값은 받지 않는다", () => {
  assert.deepEqual(cachePrune("47.85GB", "50"), []);
  assert.equal(cachePrune("47.85GB", "30.5")[1], "prune 30500000000");
  assert.equal(cachePrune("47.85GB", "")[1], "prune 20000000000");
  for (const wrong of ["0", "0.5", "-1", "20GB", "Infinity"]) {
    const calls = cachePrune("47.85GB", wrong);
    assert.equal(calls.length, 1, wrong);
    assert.match(calls[0], /^log .*FOS_LOCAL_BUILD_CACHE_GB/);
  }
});

test("다른 슬롯이 빌드하는 중이면 캐시를 줄이지 않고 건너뛴다", (t) => {
  const lock = join(folder(t), "build.lock");
  const release = tryBuildLock(lock);
  assert.ok(release);
  const busy = cachePrune("47.85GB", undefined, {
    tryLock: () => tryBuildLock(lock),
  });
  assert.equal(busy.length, 1);
  assert.match(busy[0], /^log .*빌드하는 중/);
  assert.ok(existsSync(lock), "남의 잠금을 풀지 않는다");
  release();
  const free = cachePrune("47.85GB", undefined, {
    tryLock: () => tryBuildLock(lock),
  });
  assert.equal(free[0], "prune 20000000000");
  assert.ok(!existsSync(lock));
});

test("캐시 크기를 읽지 못하거나 정리가 실패해도 up 을 실패시키지 않고 한 줄로 알리며 잠금을 푼다", () => {
  const fail = () => {
    throw new Error("exit 1\n답이 없다");
  };
  const notice =
    "log 빌드 캐시를 정리하지 못했다. 스택에는 영향이 없다: exit 1 답이 없다";
  assert.deepEqual(cachePrune("", undefined, { size: fail }), [notice]);
  assert.deepEqual(cachePrune("47.85GB", undefined, { prune: fail }), [
    "lock",
    "unlock",
    notice,
  ]);
  assert.match(cachePrune("많음")[0], /^log .*크기를 읽지 못했다: 많음$/);
});

test("시간 상한을 준 명령은 끝내라는 신호를 무시해도 상한에서 끊고 까닭을 알린다", () => {
  const started = Date.now();
  assert.throws(
    () =>
      sh(
        process.execPath,
        ["-e", "process.on('SIGTERM', () => {}); setTimeout(() => {}, 20000)"],
        undefined,
        500,
      ),
    /0\.5초 안에 끝나지 않아 멈췄다/,
  );
  assert.ok(Date.now() - started < 10_000);
});

const GIB = 1024 ** 3;
const memory = (gib: number) => ({
  bytes: gib * GIB,
  source: "Docker 전체 메모리",
});

test("막 띄운 슬롯은 아직 적게 써도 한 벌 몫으로 세어, 남은 메모리가 모자라면 까닭과 켜진 목록을 알린다", () => {
  const running = [
    { name: "fos-local-mysql", project: "fos-local", bytes: 0.5 * GIB },
    { name: "fos-local-a-mysql", project: "fos-local-a", bytes: 0.1 * GIB },
  ];
  assert.equal(slotMemoryProblem("fos-local-b", memory(9), running), undefined);
  const problem = slotMemoryProblem("fos-local-b", memory(8.9), running);
  assert.ok(problem);
  assert.match(problem, /3\.0GiB.*8\.9GiB.*2\.9GiB/);
  assert.match(problem, /default\(0\.5GiB\), a\(0\.1GiB\)/);
});

test("메모리가 모자라면 켜진 슬롯마다 비서가 마지막으로 요청받은 때를 알린다", () => {
  const running = [
    { name: "fos-local-mysql", project: "fos-local", bytes: 0.5 * GIB },
    { name: "fos-local-a-mysql", project: "fos-local-a", bytes: 0.1 * GIB },
    { name: "browser-1", bytes: 1 * GIB },
  ];
  const problem = slotMemoryProblem(
    "fos-local-b",
    memory(4),
    running,
    (project) => (project === "fos-local-a" ? "어제" : "방금"),
  );
  assert.match(
    problem ?? "",
    /default: .* 방금\n {2}a: .* 어제\n그 밖의 컨테이너/,
  );
  // 띄울 수 있으면 다른 슬롯의 DB 에 묻지 않는다
  slotMemoryProblem("fos-local-b", memory(20), running, () =>
    assert.fail("묻지 않는다"),
  );
});

test("마지막으로 요청받은 때는 시각과 지난 시간으로 적고, 읽지 못하면 모른다고 적는다", () => {
  const now = new Date("2026-12-25T03:00:00Z");
  const text = (answer: string) => lastRequestText(answer, now);
  assert.equal(text("300\n"), "2026-12-25 11:55 KST(5분 전)");
  assert.match(text("7200"), /10:00 KST\(2시간 전\)/);
  assert.match(text("259200"), /\(3일 전\)/);
  assert.match(text("NULL\n"), /대화한 적이 없다/);
  assert.equal(text(""), "모름");
});

test("--no-reattach 는 backend 를 띄울 때만 받고, 주지 않으면 칸을 두지 않는다", () => {
  assert.deepEqual(parseUpArgs(["--no-reattach"]), {
    services: [],
    noDeps: false,
    noReattach: true,
  });
  assert.equal(parseUpArgs(["backend", "--no-reattach"]).noReattach, true);
  // web 을 띄우면 compose 가 backend 도 다시 만든다
  assert.equal(parseUpArgs(["web", "--no-reattach"]).noReattach, true);
  for (const args of [["hermes"], ["web", "--no-deps"]])
    assert.throws(() => parseUpArgs([...args, "--no-reattach"]), /backend/);
  assert.deepEqual(reattachEnv(true), {});
  const [[key, value]] = Object.entries(reattachEnv(false));
  assert.equal(value, "-");
  // 이름이 application.yml 의 칸과 어긋나면 아무 말 없이 켜진 채 돈다
  const yml = readFileSync(
    new URL(
      "../../backend/core/src/main/resources/application.yml",
      import.meta.url,
    ),
    "utf-8",
  );
  assert.equal(key, "ASSISTANT_CONNECTOR_BINDING_DRIFTCRON");
  assert.match(
    yml,
    /\n {2}connector:\n(?: {4}.*\n|\n)*? {4}binding:\n(?: {6}.*\n)*? {6}drift-cron: "0 /,
  );
});

test("한 벌 몫보다 많이 쓰는 슬롯과 슬롯 밖의 컨테이너는 실제로 쓰는 만큼 뺀다", () => {
  const running = [
    { name: "fos-local-hermes", project: "fos-local", bytes: 2 * GIB },
    { name: "fos-local-backend", project: "fos-local", bytes: 2 * GIB },
    { name: "browser-1", bytes: 1 * GIB },
  ];
  assert.equal(slotMemoryProblem("fos-local-b", memory(8), running), undefined);
  assert.match(
    slotMemoryProblem("fos-local-b", memory(7.9), running) ?? "",
    /browser-1\(1\.0GiB\)/,
  );
});

test("이미 켜진 슬롯을 다시 띄우는 것은 메모리가 모자라도 막지 않는다", () => {
  const running = [
    { name: "fos-local-a-web", project: "fos-local-a", bytes: 4 * GIB },
  ];
  assert.equal(slotMemoryProblem("fos-local-a", memory(4), running), undefined);
  assert.ok(slotMemoryProblem("fos-local-b", memory(4), running));
});

test("이미지에서 슬롯 라벨을 물려받은 브라우저와 실행 공간, Langfuse 는 켜진 슬롯으로 세지 않는다", () => {
  const ps = [
    "a1\tfos-local-a-web\tfos-local-a\t1",
    "b1\thermes-1\tfos-local\t",
    "c1\tfos-local-langfuse-web\tfos-local-langfuse\t1",
    "d1\tother-db",
  ].join("\n");
  const stats = [
    "a1\t512MiB / 1GiB",
    "b1\t1.5GiB / 2GiB",
    "c1\t100KiB / 1GiB",
    "d1\t-- / --",
  ].join("\n");
  assert.deepEqual(runningContainers(ps, stats), [
    { name: "fos-local-a-web", project: "fos-local-a", bytes: 0.5 * GIB },
    { name: "hermes-1", project: undefined, bytes: 1.5 * GIB },
    { name: "fos-local-langfuse-web", project: undefined, bytes: 100 * 1024 },
    { name: "other-db", project: undefined, bytes: 0 },
  ]);
});

test("모르는 꼴의 메모리 값은 0 으로 세지 않고 멈춘다", () => {
  assert.throws(
    () => runningContainers("a1\tx\t\t", "a1\t많음 / 1GiB"),
    /메모리.*많음/,
  );
});
