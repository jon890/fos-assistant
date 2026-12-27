// 사이트에서 내려받은 파일과 페이지가 부른 인쇄가 파일 하나로 나오는지 확인한다.
// 폴더 규칙은 파일만으로, 내려받기와 인쇄는 실제 Chromium 과 합성 화면으로 본다. TEST_CHROMIUM 이 없으면 뒤의 것은 건너뛴다.

import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { once } from "node:events";
import type { Readable } from "node:stream";
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  readdirSync,
  renameSync,
  rmSync,
  statSync,
  symlinkSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test, { type TestContext } from "node:test";
import { setTimeout as pause } from "node:timers/promises";
import {
  FRESH_MS,
  KEEP_FILES,
  KEEP_MS,
  PART_BYTES,
  QUIET_MS,
  ReceivedFiles,
  prepareFiles,
} from "../../service/act/files.ts";
import { ScreenFailure } from "../../service/server/sites.ts";
import { RULES } from "./dialog-desk.ts";
import { LiveBrowser, SHOP, until } from "../support/live-browser.ts";

interface Latest {
  file: {
    id: string;
    name: string;
    size: number;
    secondsAgo: number;
    earlier: boolean;
  } | null;
  downloading: boolean;
  remaining: number;
  others: number;
}

/** 이 테스트가 조작을 시키는 대화다. */
const CONVERSATION = "101";
/** 같은 사람의 다른 대화다. */
const OTHER = "102";

function folder(t: TestContext) {
  const directory = mkdtempSync(join(tmpdir(), "fos-files-"));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  // 방금 쓴 파일은 아직 쓰는 중으로 보므로 시계를 조금 앞세운다
  let ahead = QUIET_MS + 100;
  const files = new ReceivedFiles(directory, () => Date.now() + ahead);
  const signal = new AbortController().signal;
  // 앞세운 시계로 적으면 바로 뒤에 넣은 파일보다 늦은 조작이 되므로 조작한 때는 지금 시각으로 적는다
  const act = (conversation?: string) => {
    const before = ahead;
    ahead = -20;
    files.acted(conversation)();
    ahead = before;
  };
  act(CONVERSATION);
  return {
    directory,
    files,
    act,
    put: (name: string, body: string | Buffer) =>
      writeFileSync(join(directory, name), body),
    run: (operation: "file.latest" | "file.read" | "file.remove", body = {}) =>
      files.run(operation, { conversation: CONVERSATION, ...body }, signal, 0),
    latest: async (conversation = CONVERSATION) =>
      (await files.run(
        "file.latest",
        { conversation },
        signal,
        0,
      )) as unknown as Latest,
    later: (ms: number) => (ahead = ms),
  };
}

test("받은 파일이 없으면 파일 없음으로 답하고 기다리지 않은 파일을 지어내지 않는다", async (t) => {
  const { latest } = folder(t);
  assert.deepEqual(await latest(), {
    conversation: CONVERSATION,
    file: null,
    downloading: false,
    remaining: 0,
    others: 0,
  });
});

test("받는 중인 파일이 있으면 앞서 받은 파일을 이번 파일로 넘기지 않는다", async (t) => {
  const { latest, put } = folder(t);
  put("앞서 받은 문서.pdf", "%PDF-1.4 old");
  put("Unconfirmed 1.crdownload", "half");
  assert.deepEqual(await latest(), {
    conversation: CONVERSATION,
    file: null,
    downloading: true,
    remaining: 1,
    others: 0,
  });
});

test("방금 쓴 파일은 다 썼는지 알 수 없어 아직 넘기지 않는다", async (t) => {
  const { latest, put, later } = folder(t);
  put("문서.pdf", "%PDF-1.4");
  later(0);
  assert.equal((await latest()).downloading, true);
});

test("앞서 받은 파일이 남아 있으면 바로 주지 않고, 2초 뒤에 생긴 새 파일을 준다", async (t) => {
  for (const age of [FRESH_MS + 5_000, 1_000]) {
    const { files, put, later } = folder(t);
    put("앞 문서.pdf", "%PDF-1.4 old");
    later(age);
    // 받은 지 30초가 안 된 파일도 그 뒤에 비서가 다시 눌렀으면 이번 파일이 아니다
    if (age < FRESH_MS) files.acted(CONVERSATION);
    setTimeout(() => {
      put("새 문서.pdf", "%PDF-1.4 new");
      // 앞세운 시계를 되돌려 새 파일이 방금 받은 것으로 보이게 한다
      later(QUIET_MS + 100);
    }, 2_000);
    const { file, remaining } = (await files.run(
      "file.latest",
      { conversation: CONVERSATION },
      new AbortController().signal,
    )) as unknown as Latest;
    assert.equal(file?.name, "새 문서.pdf", `앞 파일의 나이 ${age}`);
    assert.equal(file?.earlier, false);
    assert.equal(remaining, 1);
  }
});

test("조작 전에 받기 시작해 조작 뒤에 끝난 파일은 앞서 받은 파일이고, 조작 뒤에 받은 파일을 먼저 준다", async (t) => {
  const { directory, files, latest, put } = folder(t);
  put("큰 문서.pdf.crdownload", "%PDF-1.4 old");
  files.acted(CONVERSATION);
  // 조작한 때(앞세운 시계)보다 뒤에 끝나야 다 받은 때로는 이번 파일처럼 보인다
  await pause(QUIET_MS + 300);
  put("새 문서.pdf", "%PDF-1.4 new");
  await pause(50);
  const finish = join(directory, "큰 문서.pdf");
  renameSync(`${finish}.crdownload`, finish);
  const { file } = await latest();
  assert.equal(file?.name, "새 문서.pdf");
  assert.equal(file?.earlier, false);
  rmSync(join(directory, "새 문서.pdf"));
  const left = (await latest()).file;
  assert.equal(left?.name, "큰 문서.pdf");
  assert.equal(left?.earlier, true);
});

test("앞서 시작한 내려받기가 아직 끝나지 않았어도 이번에 받은 파일을 기다리지 않고 주고, 오래되면 이번 조작의 파일부터 알린다", async (t) => {
  const { directory, files, latest, put, later } = folder(t);
  put("앞 문서.pdf.crdownload", "%PDF-1.4 old");
  files.acted(CONVERSATION);
  await pause(QUIET_MS + 300);
  put("새 문서.pdf", "%PDF-1.4 new");
  const { file, downloading } = await latest();
  assert.equal(file?.name, "새 문서.pdf");
  assert.equal(file?.earlier, false);
  assert.equal(downloading, false);
  await pause(50);
  const finish = join(directory, "앞 문서.pdf");
  renameSync(`${finish}.crdownload`, finish);
  later(FRESH_MS + 5_000);
  const left = (await latest()).file;
  assert.equal(left?.name, "새 문서.pdf");
  assert.equal(left?.earlier, true);
});

test("앞서 받은 파일뿐이면 앞서 받았다는 표시와 지난 시간을 함께 주고, 이름으로 고르면 기다리지 않고 준다", async (t) => {
  const { files, latest, put, later } = folder(t);
  put("앞 문서.pdf", "%PDF-1.4 old");
  later(FRESH_MS + 5_000);
  const { file } = await latest();
  assert.equal(file?.earlier, true);
  assert.equal(file?.secondsAgo, 35);
  const signal = new AbortController().signal;
  const started = Date.now();
  const chosen = (name: string) =>
    files.run(
      "file.latest",
      { conversation: CONVERSATION, name },
      signal,
    ) as Promise<unknown> as Promise<Latest>;
  assert.equal((await chosen("앞 문서.pdf")).file?.id, file?.id);
  assert.equal((await chosen("없는 문서.pdf")).file, null);
  assert.ok(Date.now() - started < 1_000);
});

test("같은 사람의 다른 대화는 받은 파일을 찾지도 읽지도 지우지도 못하고, 이름 없이 다른 파일이 있다는 것만 안다", async (t) => {
  const { directory, act, latest, put, run } = folder(t);
  put("명세서.pdf", "%PDF-1.4");
  const mine = (await latest()).file!;
  await pause(50);
  act(OTHER);
  const seen = await latest(OTHER);
  assert.deepEqual(seen, {
    conversation: OTHER,
    file: null,
    downloading: false,
    remaining: 0,
    others: 1,
  });
  const named = await run("file.latest", {
    conversation: OTHER,
    name: "명세서.pdf",
  });
  assert.equal(named.file, null);
  await assert.rejects(
    run("file.read", { conversation: OTHER, id: mine.id, offset: 0 }),
    ScreenFailure,
  );
  assert.deepEqual(
    await run("file.remove", { conversation: OTHER, id: mine.id }),
    { removed: false },
  );
  assert.deepEqual(readdirSync(directory), ["명세서.pdf"]);
  assert.equal((await latest()).file?.id, mine.id);
});

test("다른 대화가 받는 중인 파일을 이 대화가 받는 중이라고 알리지 않는다", async (t) => {
  const { act, latest, put } = folder(t);
  put("받는 중.pdf.crdownload", "half");
  await pause(50);
  act(OTHER);
  assert.equal((await latest(OTHER)).downloading, false);
  assert.equal((await latest()).downloading, true);
});

test("누구의 것인지 모르는 받는 중 파일도 수로 알린다", async (t) => {
  const { act, latest, put } = folder(t);
  act(OTHER);
  await pause(50);
  put("늦게 시작한 문서.pdf.crdownload", "half");
  const { file, downloading, others } = await latest();
  assert.equal(file, null);
  assert.equal(downloading, false);
  assert.equal(others, 1);
});

test("두 대화가 30초 안에 번갈아 조작한 뒤 받기 시작한 파일은 누구의 것인지 가릴 수 없어 어느 대화에도 주지 않는다", async (t) => {
  const { act, latest, put } = folder(t);
  act(OTHER);
  await pause(50);
  put("늦게 시작한 문서.pdf", "%PDF-1.4");
  for (const conversation of [CONVERSATION, OTHER]) {
    const { file, others } = await latest(conversation);
    assert.equal(file, null);
    assert.equal(others, 1);
  }
});

test("앞 대화의 조작에서 30초가 지났으면 뒤에 조작한 대화가 받은 파일이다", async (t) => {
  const directory = mkdtempSync(join(tmpdir(), "fos-files-turns-"));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  let now = Date.now() - FRESH_MS - 5_000;
  const files = new ReceivedFiles(directory, () => now);
  const signal = new AbortController().signal;
  const latest = async (conversation: string) =>
    (await files.run(
      "file.latest",
      { conversation },
      signal,
      0,
    )) as unknown as Latest;
  files.acted(CONVERSATION)();
  now = Date.now() - 20;
  const finished = files.acted(OTHER);
  writeFileSync(join(directory, "문서.pdf"), "%PDF-1.4");
  now = Date.now() + QUIET_MS + 100;
  finished();
  assert.equal((await latest(OTHER)).file?.name, "문서.pdf");
  assert.equal((await latest(CONVERSATION)).file, null);
});

/** 가짜 시계의 시각으로 조작하고, 파일은 지금 시각에 생긴다. at 은 지금으로부터 몇 밀리초인지다. */
function clocked(t: TestContext, born: number, restarted = false) {
  const directory = mkdtempSync(join(tmpdir(), "fos-files-clocked-"));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  const base = Date.now();
  let now = base + born;
  const files = new ReceivedFiles(directory, () => now, restarted);
  return {
    directory,
    sweep: (at: number) => {
      now = base + at;
      files.sweep();
    },
    /** 폴더의 목록을 읽은 뒤 파일 하나의 이름이 바뀐 때처럼, 목록에는 있고 찾으면 없는 이름을 더한다. */
    renamed: () => {
      const inside = files as unknown as { entries: () => string[] };
      const { entries } = inside;
      inside.entries = () => [...entries.call(files), "문서.pdf.crdownload"];
      return () => void (inside.entries = entries);
    },
    /** 남은 조작 기록의 대화다. */
    turns: () =>
      (files as unknown as { turns: { conversation: string }[] }).turns.map(
        ({ conversation }) => conversation,
      ),
    act: (conversation: string, at: number) => {
      now = base + at;
      const finished = files.acted(conversation);
      return (end: number) => {
        now = base + end;
        finished();
      };
    },
    put: () => writeFileSync(join(directory, "문서.pdf"), "%PDF-1.4"),
    owners: async () => {
      now = Date.now() + QUIET_MS + 100;
      const found: string[] = [];
      for (const conversation of [CONVERSATION, OTHER]) {
        const { file } = (await files.run(
          "file.latest",
          { conversation },
          new AbortController().signal,
          0,
        )) as unknown as Latest;
        if (file) found.push(conversation);
      }
      return found;
    },
  };
}

test("앞 대화가 내려받기를 누른 뒤 서비스만 다시 뜨고 다른 대화가 조작했으면, 뜬 지 30초 안에 시작한 파일은 어느 대화에도 주지 않는다", async (t) => {
  for (const [born, expected] of [
    [-FRESH_MS + 5_000, []],
    [-FRESH_MS - 5_000, [OTHER]],
  ] as const) {
    // 앞 대화의 조작은 다시 뜨기 전의 일이라 이 서비스에 기록이 없다
    const { act, put, owners } = clocked(t, born, true);
    act(OTHER, -2_000)(-1_000);
    put();
    assert.deepEqual(await owners(), expected, `뜬 때 ${born}`);
  }
});

test("브라우저를 처음 켠 직후 받은 파일은 조작한 대화의 것이고, 서비스만 다시 뜬 직후 받은 파일은 모르는 파일이다", async (t) => {
  for (const [restarted, expected] of [
    [false, [CONVERSATION]],
    [true, []],
  ] as const) {
    const { act, put, owners } = clocked(t, -1_000, restarted);
    act(CONVERSATION, -500)(-400);
    put();
    assert.deepEqual(await owners(), expected, `다시 떴는가 ${restarted}`);
  }
});

test("30초를 넘는 조작이 도는 중에 다른 대화가 조작했으면, 겹치는 동안과 그 뒤 30초에 시작한 파일은 어느 대화에도 주지 않는다", async (t) => {
  // 앞 대화의 긴 조작이 끝난 때(null 은 아직 도는 중)와 그사이 다른 대화가 조작한 때다
  for (const [ended, other, expected] of [
    [null, -10_000, []],
    [-15_000, -20_000, []],
    // 겹침이 끝난 지 30초가 지났으면 더 늦게까지 조작한 대화의 것이다
    [null, -60_000, [CONVERSATION]],
    [-FRESH_MS - 5_000, -60_000, [CONVERSATION]],
  ] as const) {
    const { act, put, owners } = clocked(t, -200_000);
    const long = act(CONVERSATION, -100_000);
    act(OTHER, other)(other + 1_000);
    if (ended !== null) long(ended);
    put();
    assert.deepEqual(await owners(), expected, `${ended}, ${other}`);
  }
});

test("조작이 겹친 뒤 받은 파일의 주인은 다른 대화가 나중에 다시 조작해도 바뀌지 않는다", async (t) => {
  // 앞 대화의 긴 조작이 아직 도는 중일 때와 35초 전에 끝났을 때다
  for (const ended of [null, -FRESH_MS - 5_000]) {
    const { act, put, owners } = clocked(t, -200_000);
    const long = act(CONVERSATION, -100_000);
    act(OTHER, -95_000)(-94_000);
    if (ended !== null) long(ended);
    put();
    assert.deepEqual(await owners(), [CONVERSATION], `조작 전 ${ended}`);
    act(OTHER, 5_000)(6_000);
    assert.deepEqual(await owners(), [CONVERSATION], `조작 뒤 ${ended}`);
  }
});

test("한 대화의 조작 둘이 겹쳐 하나가 먼저 끝나도 남은 조작은 도는 중으로 본다", async (t) => {
  const { act, put, owners } = clocked(t, -200_000);
  act(CONVERSATION, -100_000);
  act(CONVERSATION, -90_000)(-80_000);
  act(OTHER, -20_000)(-19_000);
  put();
  assert.deepEqual(await owners(), []);
});

/** 다른 두 대화가 1초마다 번갈아 조작하고, 1분마다 정리한다. */
function busy({ act, sweep }: ReturnType<typeof clocked>, seconds: number) {
  for (let second = 1; second <= seconds; second++) {
    act(second % 2 ? "103" : "104", second * 1000)(second * 1000 + 500);
    if (second % 60 === 0) sweep(second * 1000 + 600);
  }
}

test("파일을 받은 뒤 다른 대화들이 아무리 많이 조작해도 받은 대화가 그 파일을 저장한다", async (t) => {
  const service = clocked(t, -200_000);
  service.act(CONVERSATION, -2_000)(-1_000);
  service.put();
  busy(service, 500);
  assert.deepEqual(await service.owners(), [CONVERSATION]);
});

test("조작이 겹친 뒤 받은 파일의 주인은 다른 대화들이 아무리 많이 조작해도 바뀌지 않는다", async (t) => {
  const service = clocked(t, -200_000);
  const long = service.act(CONVERSATION, -100_000);
  service.act(OTHER, -95_000)(-94_000);
  service.put();
  long(900);
  busy(service, 500);
  assert.deepEqual(await service.owners(), [CONVERSATION]);
});

test("받는 데 오래 걸린 파일은 받기 시작할 무렵의 조작 기록을 지키고, 가릴 수 없던 주인을 나중에 정하지 않는다", async (t) => {
  const { directory, act, put, owners, sweep, turns } = clocked(t, -200_000);
  const base = Date.now();
  put();
  await pause(1_000);
  put();
  const { birthtimeMs, ctimeMs } = statSync(join(directory, "문서.pdf"));
  // 파일은 아직 남고, 받기 직전 30초의 조작은 끝난 지 10분 30초가 지난 때다
  const late = (birthtimeMs + ctimeMs) / 2 + KEEP_MS - base;
  const edge = birthtimeMs - FRESH_MS + 100 - base;
  act(CONVERSATION, edge - 1_000)(edge);
  act(OTHER, edge + 100)(edge + 200);
  sweep(late);
  assert.deepEqual(readdirSync(directory), ["문서.pdf"]);
  assert.deepEqual(turns(), [CONVERSATION, OTHER]);
  assert.deepEqual(await owners(), []);
});

test("파일이 없으면 10분 30초 뒤 조작 기록이 도는 중인 것과 마지막 하나만 남고, 그 뒤 받은 파일은 마지막 대화의 것이다", async (t) => {
  const end = -KEEP_MS - FRESH_MS;
  const { act, put, owners, sweep, turns } = clocked(t, end - 1_000_000);
  for (let index = 1000; index > 0; index--)
    act(
      index % 2 ? CONVERSATION : "103",
      end - index * 500,
    )(end - index * 500 + 100);
  sweep(end);
  assert.equal(turns().length, 1000);
  sweep(-300);
  assert.deepEqual(turns(), [CONVERSATION]);
  put();
  assert.deepEqual(await owners(), [CONVERSATION]);

  const running = clocked(t, end - 1_000_000);
  running.act(OTHER, end - 9_000);
  running.act("103", end - 8_000)(end - 7_000);
  running.act(CONVERSATION, end - 6_000)(end - 5_000);
  running.sweep(-300);
  assert.deepEqual(running.turns(), [OTHER, CONVERSATION]);
});

test("정리하는 사이에 파일의 이름이 바뀌었으면 조작 기록을 지우지 않고 다음 정리에 맡긴다", (t) => {
  const { act, sweep, turns, renamed } = clocked(t, -2 * KEEP_MS);
  const end = -KEEP_MS - FRESH_MS - 5_000;
  act(CONVERSATION, end - 2_000)(end - 1_000);
  act(OTHER, end - 500)(end);
  const restore = renamed();
  sweep(0);
  assert.deepEqual(turns(), [CONVERSATION, OTHER]);
  restore();
  sweep(0);
  assert.deepEqual(turns(), [OTHER]);
});

test("받는 중인 파일이 오래 남아도 같은 대화의 이어진 조작은 한 기록으로 합친다", (t) => {
  const { directory, act, sweep, turns } = clocked(t, -200_000);
  act(CONVERSATION, -2_000)(-1_000);
  writeFileSync(join(directory, "큰 문서.pdf.crdownload"), "x");
  for (let second = 1; second <= 500; second++)
    act(OTHER, second * 1000)(second * 1000 + 500);
  sweep(500_000);
  assert.deepEqual(turns(), [CONVERSATION, OTHER]);
});

test("서비스만 다시 떠 조작 기록이 없거나 대화를 모르는 조작이 받은 파일은 어느 대화에도 주지 않는다", async (t) => {
  const { directory, act, latest, put, later } = folder(t);
  put("앞서 받은 문서.pdf", "%PDF-1.4");
  const restarted = new ReceivedFiles(
    directory,
    () => Date.now() + QUIET_MS + 100,
  );
  const answer = (await restarted.run(
    "file.latest",
    { conversation: CONVERSATION },
    new AbortController().signal,
    0,
  )) as unknown as Latest;
  assert.equal(answer.file, null);
  assert.equal(answer.others, 1);

  later(QUIET_MS + 100);
  await pause(50);
  act(undefined);
  put("모르는 일이 받은 문서.pdf", "%PDF-1.4");
  const { file, others } = await latest();
  assert.equal(file?.name, "앞서 받은 문서.pdf");
  assert.equal(others, 1);
});

test("사람이나 로그인이 화면을 움직인 뒤 받은 파일은 한 대화만 조작했으면 그 대화의 것이고, 여러 대화가 조작했으면 모르는 파일이다", async (t) => {
  for (const several of [false, true]) {
    const { files, act, latest, put, later } = folder(t);
    if (several) act(OTHER);
    later(-20);
    files.touched();
    later(QUIET_MS + 100);
    put("사람이 받은 문서.pdf", "%PDF-1.4");
    const { file, others } = await latest();
    assert.equal(file?.name, several ? undefined : "사람이 받은 문서.pdf");
    assert.equal(others, several ? 1 : 0);
  }
});

test("대화 번호가 없거나 모양이 틀린 파일 요청은 거절한다", async (t) => {
  const { run } = folder(t);
  for (const conversation of [undefined, "", "0", "모름", 101])
    await assert.rejects(run("file.latest", { conversation }), ScreenFailure);
});

test("확장자 없이 내려온 PDF 는 이름에 확장자를 붙이고 다른 형식의 이름은 그대로 둔다", async (t) => {
  const { latest, put, run } = folder(t);
  put("download", "%PDF-1.4");
  const { file } = await latest();
  assert.equal(file?.name, "download.pdf");
  await run("file.remove", { id: file!.id });
  put("표.xlsx", "PK");
  assert.equal((await latest()).file?.name, "표.xlsx");
});

test("큰 파일을 조각으로 읽어 이으면 원본과 같고 지우면 폴더에 남지 않는다", async (t) => {
  const { directory, latest, put, run } = folder(t);
  const body = Buffer.alloc(PART_BYTES + 5, 7);
  put("큰 문서.pdf", body);
  const { file } = await latest();
  const parts: Buffer[] = [];
  for (let offset = 0; offset < file!.size; offset += PART_BYTES) {
    const part = await run("file.read", { id: file!.id, offset });
    parts.push(Buffer.from(part.dataBase64 as string, "base64"));
  }
  assert.ok(Buffer.concat(parts).equals(body));
  assert.deepEqual(await run("file.remove", { id: file!.id }), {
    removed: true,
  });
  assert.deepEqual(readdirSync(directory), []);
  assert.deepEqual(await run("file.remove", { id: file!.id }), {
    removed: false,
  });
});

test("폴더 밖을 가리키는 링크와 경로 모양의 번호로는 다른 파일을 읽지 못한다", async (t) => {
  const { directory, latest, run } = folder(t);
  symlinkSync("/etc/hosts", join(directory, "문서.pdf"));
  assert.equal((await latest()).file, null);
  for (const id of ["../../etc/hosts", "문서.pdf", undefined])
    await assert.rejects(run("file.read", { id, offset: 0 }), ScreenFailure);
});

test("넘기지 않은 파일은 시간이 지나거나 수를 넘으면 지운다", async (t) => {
  const { directory, files, put, later } = folder(t);
  for (let index = 0; index < KEEP_FILES + 2; index++) put(`${index}.pdf`, "x");
  files.sweep();
  assert.equal(readdirSync(directory).length, KEEP_FILES);
  later(KEEP_MS + 1000);
  files.sweep();
  assert.deepEqual(readdirSync(directory), []);
});

test("시작할 때 앞 실행의 파일을 지우고 다른 설정은 둔 채 저장 폴더만 프로필에 적는다", (t) => {
  const root = mkdtempSync(join(tmpdir(), "fos-files-profile-"));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  const directory = join(root, "files");
  const file = join(root, "Default", "Preferences");
  mkdirSync(directory);
  writeFileSync(join(directory, "앞 실행.pdf"), "%PDF-");
  prepareFiles(root, directory);
  assert.deepEqual(readdirSync(directory), []);
  assert.ok(existsSync(file));
  writeFileSync(
    file,
    JSON.stringify({ other: 1, download: { extensions: "a" } }),
  );
  prepareFiles(root, directory);
  assert.deepEqual(JSON.parse(readFileSync(file, "utf-8")), {
    other: 1,
    download: {
      extensions: "a",
      default_directory: directory,
      prompt_for_download: false,
    },
    savefile: { default_directory: directory },
  });
});

const live = process.env.TEST_CHROMIUM ? {} : { skip: "TEST_CHROMIUM 이 없다" };

/**
 * 이미지의 가상 디스플레이를 띄운다. headless Chromium 은 인쇄를 PDF 로 저장하지 않아 운영처럼 창이 있는 실행이 필요하다.
 * 이미지 밖(macOS)에서는 사람의 화면에 창을 띄우지 않게 null 을 준다.
 */
async function virtualDisplay() {
  if (process.platform !== "linux") return null;
  const child = spawn(
    "Xvfb",
    ["-displayfd", "3", "-screen", "0", "1280x800x24", "-nolisten", "tcp"],
    { stdio: ["ignore", "ignore", "ignore", "pipe"] },
  );
  const [number] = await once(child.stdio[3] as Readable, "data");
  return { name: `:${String(number).trim()}`, stop: () => void child.kill() };
}

test("실제 Chromium 에서 받은 파일", live, async (t) => {
  const display = await virtualDisplay();
  if (display) t.after(display.stop);
  const browser = await LiveBrowser.start(
    [],
    // 합성 화면은 http 다. Chromium 은 http 로 받은 파일을 사람이 허락할 때까지 붙잡으므로 https 처럼 다루게 한다
    [`--unsafely-treat-insecure-origin-as-secure=${new URL(SHOP).origin}`],
    display?.name,
  );
  t.after(() => browser.stop());
  // 내려받기 단추 없이 그림으로 그린 문서와 인쇄 단추만 있는 새 창 뷰어다
  browser.pages.set(
    "/",
    `<button onclick="window.open('/viewer','viewer','width=800,height=600')">문서출력</button><a href="/statement">명세서 받기</a><a href="/large">큰 문서 받기</a><button>아무 일 없음</button>`,
  );
  browser.pages.set(
    "/viewer",
    `<title>발급 문서</title><button onclick="window.print()">인쇄</button><button onclick="frames[0].print()">안쪽 인쇄</button>
       <canvas id="paper" width="600" height="300"></canvas><iframe src="/inner"></iframe>
       <script>const pen = paper.getContext("2d"); pen.font = "40px sans-serif"; pen.fillText("문서 그림", 20, 80);</script>`,
  );
  browser.pages.set("/inner", "<title>안쪽</title><h1>안쪽 문서</h1>");

  const read = async (label: string) => {
    const answer = await browser.call("screen.read", RULES);
    const element = answer.result?.page?.elements.find(
      (each) => each.label === label,
    );
    assert.ok(element, `${label} 단추: ${JSON.stringify(answer)}`);
    return { element, ...answer.result! };
  };
  const press = async (label: string, href?: string) => {
    const { element, tabId, page } = await read(label);
    return browser.call(
      "screen.act",
      {
        ...RULES,
        conversation: CONVERSATION,
        actId: crypto.randomUUID(),
        tabId,
        documentUrl: page.url,
        document: page.document,
        steps: [
          {
            action: href ? "goto" : "click",
            effect: href ? element.effect : "write",
            href,
            target: {
              ref: element.ref,
              kind: element.kind,
              label,
              human: false,
              state: "",
            },
          },
        ],
      },
      { deadline: 15_000 },
    );
  };
  const take = async () => {
    const latest = (await browser.call(
      "file.latest",
      { conversation: CONVERSATION },
      { deadline: 10_000 },
    )) as unknown as { result: Latest };
    const { file } = latest.result;
    assert.ok(file, JSON.stringify(latest));
    const part = (await browser.call("file.read", {
      conversation: CONVERSATION,
      id: file.id,
      offset: 0,
    })) as unknown as { result: { dataBase64: string } };
    await browser.call("file.remove", {
      conversation: CONVERSATION,
      id: file.id,
    });
    return { file, body: Buffer.from(part.result.dataBase64, "base64") };
  };

  await t.test(
    "내려받기 링크를 누르면 받은 파일이 원본 그대로 나오고 넘긴 뒤 지워진다",
    async () => {
      const body = Buffer.from("%PDF-1.4 합성 명세서");
      browser.attachments.set("/statement", { name: "명세서.pdf", body });
      await browser.call("screen.navigate", {
        ...RULES,
        conversation: CONVERSATION,
        url: SHOP,
      });
      // 비서는 링크를 누르기도 하고 그 주소로 바로 가기도 한다
      for (const href of [undefined, SHOP + "statement"]) {
        const { result } = await press("명세서 받기", href);
        assert.equal(result?.done, 1, String(result?.stopped));
        const taken = await take();
        assert.equal(taken.file.name, "명세서.pdf");
        assert.ok(taken.body.equals(body));
        assert.deepEqual(readdirSync(browser.files), []);
      }
    },
  );

  await t.test(
    "앞 문서가 남은 채 다른 단추를 누르면 앞서 받은 파일로 표시하고, 다시 받으면 새 파일을 준다",
    async () => {
      const latest = async () =>
        (
          (await browser.call(
            "file.latest",
            { conversation: CONVERSATION },
            { deadline: 12_000 },
          )) as unknown as { result: Latest }
        ).result;
      await press("명세서 받기");
      const first = (await latest()).file;
      assert.equal(first?.earlier, false);
      await press("아무 일 없음");
      const left = (await latest()).file;
      assert.equal(left?.id, first?.id);
      assert.equal(left?.earlier, true);
      await press("명세서 받기");
      const second = (await latest()).file;
      assert.notEqual(second?.id, first?.id);
      assert.equal(second?.earlier, false);
      for (const file of [first, second])
        await browser.call("file.remove", {
          conversation: CONVERSATION,
          id: file!.id,
        });
    },
  );

  await t.test(
    "다른 단추를 누르기 전에 받기 시작한 큰 파일이 그 뒤에 끝나면 앞서 받은 파일로 표시한다",
    async () => {
      const body = Buffer.concat([
        Buffer.from("%PDF-1.4 "),
        Buffer.alloc(400_000, 65),
      ]);
      const finish = Promise.withResolvers<void>();
      browser.attachments.set("/large", {
        name: "큰 문서.pdf",
        body,
        until: finish.promise,
      });
      await press("큰 문서 받기");
      await until(
        async () =>
          readdirSync(browser.files).some((name) =>
            name.endsWith("crdownload"),
          ),
        10_000,
        "받는 중인 파일",
      );
      await press("아무 일 없음");
      const pressed = Date.now();
      finish.resolve();
      const { result } = (await browser.call(
        "file.latest",
        { conversation: CONVERSATION },
        { deadline: 12_000 },
      )) as unknown as { result: Latest };
      const stat = statSync(join(browser.files, "큰 문서.pdf"));
      assert.ok(stat.ctimeMs >= pressed - 50, "누른 뒤에 다 받았다");
      assert.ok(stat.birthtimeMs < pressed, "누르기 전에 받기 시작했다");
      assert.equal(result.file?.size, body.length);
      assert.equal(result.file?.earlier, true);
      await browser.call("file.remove", {
        conversation: CONVERSATION,
        id: result.file!.id,
      });
    },
  );

  await t.test(
    "인쇄만 있는 새 창 뷰어에서 인쇄를 누르면 탭이 멈추지 않고 열리는 PDF 가 나온다",
    { skip: display ? false : "창이 있는 Chromium 은 이미지에서만 띄운다" },
    async () => {
      await press("문서출력");
      await until(async () => {
        const answer = await browser.call("screen.read", RULES);
        return answer.result?.page?.url?.endsWith("/viewer");
      });
      for (const label of ["인쇄", "안쪽 인쇄"]) {
        await press(label);
        const { file, body } = await take();
        assert.match(file.name, /\.pdf$/);
        assert.equal(body.subarray(0, 5).toString("latin1"), "%PDF-");
        assert.ok(body.includes("%%EOF"));
        assert.match(body.toString("latin1"), /\/Type\s*\/Page\b/);
        // 인쇄 뒤에도 같은 뷰어를 읽을 수 있어야 한다
        assert.match((await read("인쇄")).page.url, /\/viewer$/);
      }
      assert.deepEqual(readdirSync(browser.files), []);
    },
  );
  assert.ok(!browser.output.includes("명세서"), "로그에 파일 이름이 없다");
});
