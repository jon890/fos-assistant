// 프로필 잠금, 앞 컨테이너가 남긴 Chrome 잠금, 언어 목록, 서비스의 열쇠 파일, 앞 이미지의 기록 폴더를 다루는지 확인한다.

import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import {
  closeSync,
  existsSync,
  mkdirSync,
  readdirSync,
  readFileSync,
  symlinkSync,
  writeFileSync,
} from "node:fs";
import { join } from "node:path";
import { createInterface } from "node:readline";
import test from "node:test";
import { KOREAN_LANGUAGES } from "../../entrypoint/constants.ts";
import {
  clearSingletons,
  holdProfile,
  preferKorean,
  readServiceKey,
  removeOldLogs,
} from "../../entrypoint/profile.ts";
import { SERVICE_HEAP_MB } from "../../entrypoint/supervisor.ts";
import {
  callMain,
  captureStderr,
  FakeChild,
  runMain,
  tempDir,
} from "../support/entrypoint-run.ts";

const PROFILE_MODULE = new URL("../../entrypoint/profile.ts", import.meta.url)
  .pathname;

test("이미 있는 프로필의 언어 목록이 Chromium 기본값이면 한국어를 앞에 두고 다른 설정은 그대로 둔다", (t) => {
  const profile = tempDir(t);
  mkdirSync(join(profile, "Default"));
  const file = join(profile, "Default", "Preferences");
  writeFileSync(
    file,
    JSON.stringify({ intl: { selected_languages: "en-US,en" }, other: 1 }),
  );
  preferKorean(profile);
  assert.deepEqual(JSON.parse(readFileSync(file, "utf-8")), {
    intl: {
      selected_languages: KOREAN_LANGUAGES,
      accept_languages: KOREAN_LANGUAGES,
    },
    other: 1,
  });
});

test("사람이 고른 언어 목록과 프로필 없는 새 자리는 건드리지 않는다", (t) => {
  const profile = tempDir(t);
  preferKorean(profile);
  assert.equal(existsSync(join(profile, "Default", "Preferences")), false);
  mkdirSync(join(profile, "Default"));
  const file = join(profile, "Default", "Preferences");
  writeFileSync(
    file,
    JSON.stringify({ intl: { selected_languages: "ja,en" } }),
  );
  preferKorean(profile);
  assert.equal(
    JSON.parse(readFileSync(file, "utf-8")).intl.selected_languages,
    "ja,en",
  );
});

test("이전 이미지가 만든 한국어 프로필에도 영어를 뒤에 붙인다", (t) => {
  const profile = tempDir(t);
  mkdirSync(join(profile, "Default"));
  const file = join(profile, "Default", "Preferences");
  writeFileSync(
    file,
    JSON.stringify({
      intl: {
        selected_languages: "ko-KR,ko",
        accept_languages: "ko-KR,ko,en-US,en",
      },
    }),
  );
  preferKorean(profile);
  assert.deepEqual(JSON.parse(readFileSync(file, "utf-8")).intl, {
    selected_languages: KOREAN_LANGUAGES,
    accept_languages: KOREAN_LANGUAGES,
  });
});

test("언어 목록 파일이 링크면 따라가지 않고 그대로 둔다", (t) => {
  const profile = tempDir(t);
  mkdirSync(join(profile, "Default"));
  const target = join(profile, "elsewhere.json");
  writeFileSync(
    target,
    JSON.stringify({ intl: { selected_languages: "en-US,en" } }),
  );
  symlinkSync(target, join(profile, "Default", "Preferences"));
  preferKorean(profile);
  assert.equal(
    JSON.parse(readFileSync(target, "utf-8")).intl.selected_languages,
    "en-US,en",
  );
});

test("다른 호스트 이름의 잠금 링크를 지우고 링크가 가리키는 파일과 다른 프로필 파일은 남긴다", (t) => {
  const directory = tempDir(t);
  const profile = join(directory, "profile");
  mkdirSync(profile);
  const target = join(directory, "outside");
  writeFileSync(target, "fixture");
  symlinkSync("previous-container-21", join(profile, "SingletonLock"));
  symlinkSync(target, join(profile, "SingletonSocket"));
  symlinkSync("1234567890", join(profile, "SingletonCookie"));
  writeFileSync(join(profile, "Local State"), "{}");

  clearSingletons(profile);

  assert.deepEqual(readdirSync(profile).sort(), ["Local State"]);
  assert.equal(readFileSync(target, "utf8"), "fixture");
});

test("지울 수 없는 잠금 자리는 이름만 알리고 나머지 잠금은 계속 지운다", (t) => {
  const profile = tempDir(t);
  mkdirSync(join(profile, "SingletonLock"));
  symlinkSync("1234567890", join(profile, "SingletonCookie"));
  const lines = captureStderr(t);

  clearSingletons(profile);

  assert.deepEqual(readdirSync(profile).sort(), ["SingletonLock"]);
  assert.equal(lines.length, 1);
  assert.match(lines[0], /^singleton cleanup failed: SingletonLock E[A-Z]+$/);
});

test("잠금이 없는 새 프로필은 그대로 둔다", (t) => {
  const profile = tempDir(t);
  clearSingletons(profile);
  assert.deepEqual(readdirSync(profile), []);
});

test("다른 프로세스가 프로필 잠금을 쥐고 있으면 거절되고, 그 프로세스가 SIGKILL 로 끝나면 잡힌다", async (t) => {
  const profile = tempDir(t);
  const script = `import { holdProfile } from ${JSON.stringify(PROFILE_MODULE)};
if (holdProfile(process.argv[1]) === null) process.exit(3);
console.log("held");
setInterval(() => {}, 1000);`;
  const holder = spawn(
    process.execPath,
    ["--input-type=module", "-e", script, profile],
    { stdio: ["ignore", "pipe", "inherit"] },
  );
  t.after(() => holder.kill("SIGKILL"));
  const [line] = await createInterface({ input: holder.stdout })
    [Symbol.asyncIterator]()
    .next()
    .then((result) => [result.value]);
  assert.equal(line, "held");

  assert.equal(holdProfile(profile), null);

  holder.kill("SIGKILL");
  await new Promise((resolve) => holder.once("exit", resolve));
  const fd = holdProfile(profile);
  assert.notEqual(fd, null);
  closeSync(fd!);
});

test("다른 컨테이너가 프로필을 쓰고 있으면 자식을 띄우지 않고 75 로 끝난다", async (t) => {
  const profile = tempDir(t);
  const script = `import { holdProfile } from ${JSON.stringify(PROFILE_MODULE)};
holdProfile(process.argv[1]); console.log("held"); setInterval(() => {}, 1000);`;
  const holder = spawn(
    process.execPath,
    ["--input-type=module", "-e", script, profile],
    { stdio: ["ignore", "pipe", "inherit"] },
  );
  t.after(() => holder.kill("SIGKILL"));
  await createInterface({ input: holder.stdout })
    [Symbol.asyncIterator]()
    .next();
  let displayStarted = false;
  const stderr = captureStderr(t);

  const code = await callMain(t, {
    env: {
      BROWSER_PROFILE_DIR: profile,
      BROWSER_CDP_PORT: "40000",
      BROWSER_BACKEND_ADDRESS: "127.0.0.1",
    },
    startDisplay: async () => {
      displayStarted = true;
      return { child: new FakeChild("xvfb", []), display: ":5" };
    },
    spawn: () => assert.fail("자식을 띄우면 안 된다"),
    spawnService: () => assert.fail("서비스를 띄우면 안 된다"),
    serviceHealthy: async () => true,
    now: () => 0,
    sleep: async () => {},
    onStopSignal: () => {},
  });

  assert.equal(code, 75);
  assert.equal(displayStarted, false);
  assert.deepEqual(stderr, ["browser profile is used by another container"]);
});

const KEY_TEXT = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=\n";

function writeKey(profile: string, text = KEY_TEXT): string {
  mkdirSync(join(profile, ".fos-service"), { recursive: true });
  const file = join(profile, ".fos-service", "key");
  writeFileSync(file, text, { mode: 0o600 });
  return file;
}

test("열쇠 파일을 Chromium 을 띄우기 전에 읽어 지우고 서비스에 넘긴다. 실행 인자와 환경 변수에는 열쇠가 없다", async (t) => {
  const profile = tempDir(t);
  const file = writeKey(profile);
  let keyAtChromium = true;

  const { services } = await runMain(t, {
    profile,
    beforeChromium: () => (keyAtChromium = existsSync(file)),
  });

  assert.equal(keyAtChromium, false);
  assert.equal(existsSync(file), false);
  assert.equal(services.length, 1);
  assert.equal(services[0].key, KEY_TEXT);
  const command = services[0].command;
  assert.ok(!command.join(" ").includes(KEY_TEXT.trim()));
  assert.ok(
    !Object.values(services[0].env).some((value) =>
      value?.includes(KEY_TEXT.trim()),
    ),
  );
  assert.equal(services[0].env.UV_THREADPOOL_SIZE, "1");
  assert.deepEqual(command.slice(1, 4), [
    "--v8-pool-size=1",
    `--max-old-space-size=${SERVICE_HEAP_MB}`,
    "/usr/local/lib/browser-service/server/server.ts",
  ]);
  assert.deepEqual(command.slice(4), [
    "--port",
    "40002",
    "--cdp-port",
    "40001",
    "--allow",
    "127.0.0.1",
  ]);
});

test("열쇠 파일이 없으면 열쇠 없이 서비스를 띄우고 다른 자식은 그대로 띄운다", async (t) => {
  const { services, started } = await runMain(t);
  assert.equal(services[0].key, null);
  assert.deepEqual(
    started.map((item) => item.command[0]),
    ["chromium"],
  );
});

test(".fos-service 가 링크이면 링크를 따라가지 않고 열쇠 없이 간다", (t) => {
  const profile = tempDir(t);
  const outside = tempDir(t);
  writeFileSync(join(outside, "key"), KEY_TEXT);
  symlinkSync(outside, join(profile, ".fos-service"));
  captureStderr(t);

  assert.equal(readServiceKey(profile), null);
  assert.equal(readFileSync(join(outside, "key"), "utf8"), KEY_TEXT);
});

test("열쇠 파일이 링크이면 가리키는 파일을 읽지 않고 링크만 지운다", (t) => {
  const profile = tempDir(t);
  const outside = tempDir(t);
  writeFileSync(join(outside, "secret"), "outside");
  mkdirSync(join(profile, ".fos-service"));
  symlinkSync(join(outside, "secret"), join(profile, ".fos-service", "key"));
  const lines = captureStderr(t);

  assert.equal(readServiceKey(profile), null);
  assert.equal(existsSync(join(profile, ".fos-service", "key")), false);
  assert.equal(readFileSync(join(outside, "secret"), "utf8"), "outside");
  assert.match(
    lines.join("\n"),
    /browser service key read failed kind=E[A-Z]+/,
  );
});

test("앞 이미지가 남긴 동작 기록 폴더만 지우고, 폴더가 링크이면 가리키는 곳은 그대로 둔다", (t) => {
  const profile = tempDir(t);
  const outside = tempDir(t);
  const log = join(profile, ".fos-service", "log");
  removeOldLogs(profile);
  mkdirSync(log, { recursive: true });
  writeFileSync(join(log, "actions-2026-12-09-001.jsonl"), "{}");
  writeFileSync(join(profile, ".fos-service", "keep"), "keep");
  removeOldLogs(profile);
  assert.equal(existsSync(log), false);
  assert.ok(existsSync(join(profile, ".fos-service", "keep")));

  writeFileSync(join(outside, "keep"), "keep");
  symlinkSync(outside, log);
  removeOldLogs(profile);
  assert.equal(existsSync(log), false);
  assert.ok(existsSync(join(outside, "keep")));

  const linked = tempDir(t);
  mkdirSync(join(outside, "log"));
  symlinkSync(outside, join(linked, ".fos-service"));
  removeOldLogs(linked);
  assert.ok(existsSync(join(outside, "log")));
});
