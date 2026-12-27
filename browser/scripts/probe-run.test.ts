// 이미지 검사(probe.ts)가 확인을 도는 순서와 내는 줄, 실패로 끝나는 조건을 Docker 대역으로 고정한다.
// 실제 이미지에서 확인이 통과하는지는 browser-image workflow 가 본다.

import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import {
  mkdirSync,
  mkdtempSync,
  readdirSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { join } from "node:path";
import { availableParallelism, tmpdir } from "node:os";
import { describe, test } from "node:test";
import { fileURLToPath } from "node:url";
import { OPERATIONS } from "../service/server/protocol.ts";

type Answers = Record<string, unknown[]>;

const here = (name: string) => fileURLToPath(new URL(name, import.meta.url));

// 검사가 기다리는 시간의 10배만큼 시계를 돌려 실제로는 기다리지 않게 한다. 준비를 되풀이해 묻는 자리가 마감까지
// 대역 프로세스를 수십 개 띄우지 않고 몇 번만 묻고 끝난다. 마감에 닿아야 끝나는 것은 그대로다.
const CLOCK = `data:text/javascript,${encodeURIComponent(
  "let now = 0; performance.now = () => now; Atomics.wait = (array, index, value, ms) => { now += ms * 10; return 'timed-out'; };",
)}`;

const MIB = 1024 ** 2;
const service = (pid: number) => ({ pid, heap: { live: 0, used: 0 } });
const signed = (result: unknown) => ({
  status: 200,
  body: { result },
  signed: true,
  verified: true,
});
const badAuth = { status: 401, body: { code: "bad_auth" }, signed: false };
const tabs = [{ id: "A", url: "http://site1.test:8080/set-cookie" }];
const cookies = [{ name: "probe_cookie", value: "x", domain: "site1.test" }];
const site = "site1.test";
const log = [
  { op: "startup.trim" },
  { op: "screen.stream", kind: "open" },
  { op: "screen.stream", kind: "stopped" },
  ...["open", "stopped", "open", "open", "stopped"].map((kind) => ({
    op: "screen.stream",
    kind,
  })),
  { op: "screen.read", site },
  { op: "screen.read", code: "secret_visible", site },
  { op: "screen.screenshot", code: "too_large", site },
  { op: "screen.act", steps: 5, site },
  { op: "screen.entry", steps: 1, site },
  { op: "screen.entry", steps: 0 },
  { op: "screen.navigate", code: "navigation_retryable" },
].map((row) => JSON.stringify(row));

/** 모든 확인이 통과하는 답이다. 이름은 fake-docker.mjs 가 붙인다. */
const PASSING: Answers = {
  create: ["first", "second", "third"],
  "run backend": ["backend"],
  "run web": ["web"],
  cgroup: [{ pids_current: 100, cpu_usec: 0 }],
  screen: [
    {
      identity: { userAgent: "Chrome", webdriver: false, brands: ["Chromium"] },
      screenshot_bytes: 1,
      screencast: { bytes: 1 },
      dialog_seen: true,
      pages: [{ brands: ["Chromium"] }, { brands: null }],
    },
  ],
  "denied backend": ["external_cdp: rejected"],
  "denied peer": ["external_cdp: rejected\npeer_service: rejected"],
  "service ready signed": [
    { status: 503, body: { code: "no_key" }, signed: false },
    signed({ chromium: true, operations: Object.keys(OPERATIONS) }),
  ],
  "service ready unsigned": [badAuth],
  "service startup.trim wrong_key": [badAuth],
  "service startup.trim signed": [signed({ closed: 0 })],
  "service screen.tabs signed": [signed({ currentTabId: "A" })],
  "service screen.read signed": [
    signed({
      documentUrl: "http://site1.test:8080/",
      page: { url: "http://site1.test:8080/" },
    }),
  ],
  "service screen.screenshot signed": [signed({ imageBase64: "AAAA" })],
  "inside renderer_limit": ["8"],
  "inside key_present": [false],
  "inside heap_settled": [10 * MIB],
  "inside heap": [{ live: 11 * MIB, used: 20 * MIB, settled: 10 * MIB }],
  // 뜬 직후, 탭을 연 뒤, 연결한 뒤, 조작한 뒤, 죽이기 직전, 다시 뜬 뒤 차례다
  "inside service": [...Array(5).fill(service(10)), service(11)],
  "inside processes": [20],
  "inside listeners": [["0100007F:1F90"]],
  "inside downloads": [true],
  "inside stream_leak": [false],
  "inside log": [log, [...log, '{"op":"ready"}']],
  "tabs open": [["A"]],
  "tabs list": [tabs],
  "tabs cookies": [cookies],
  inspect: ["[]"],
  "image inspect": ["[]"],
  history: [""],
  health: ["healthy"],
  running: ["true"],
  "image login-screen.mjs": [{ login_screen_isolation: true }],
  "image selected-page.mjs": [{ selected_page: true }],
  "image engine-image.mjs": [{ isolated_selector_engine: true }],
  "image login-site-display-image.mjs": [{ login_site_display: true }],
  "image reading-image.mjs": [{ read_bytes: 1, image_prefix: "image-prefix" }],
  "image acting-image.mjs": [{ acting: true }],
  "image entry-image.mjs": [{ entry: true }],
  "image reconnect-image.mjs": [{ handoff_dialog_sessions: 1 }],
  "image startup-image.mjs": [{ first_calls_after_start: true }],
  "image crash-image.mjs": [{ recovered_attached_crash: true }],
};

/** 대역의 답을 바꿔 검사를 끝까지 돌리고 종료 코드와 낸 줄, 부른 명령, 남은 임시 폴더를 모은다. */
async function runProbe(changed: Answers = {}, options: string[] = []) {
  const folder = mkdtempSync(join(tmpdir(), "probe-run-test-"));
  try {
    const temporary = join(folder, "tmp");
    mkdirSync(temporary);
    writeFileSync(
      join(folder, "docker"),
      `#!/bin/sh\nexec "${process.execPath}" "${here("fake-docker.mjs")}" "$@"\n`,
      { mode: 0o755 },
    );
    writeFileSync(
      join(folder, "answers.json"),
      JSON.stringify({ ...PASSING, ...changed }),
    );
    const child = spawn(
      process.execPath,
      [
        ...["--import", CLOCK, here("probe.ts")],
        ...["--image", "probe:test", "--profile-dir", "/srv/probe-profile"],
        ...["--subnet", "198.18.100.0/24", "--cdp-port", "47311"],
        ...["--backend-address", "198.18.100.2"],
        ...["--pids-limit", "512", "--renderer-limit", "8", ...options],
      ],
      {
        env: {
          ...process.env,
          PATH: `${folder}:${process.env.PATH}`,
          TMPDIR: temporary,
          FAKE_DOCKER_DIR: folder,
        },
        stdio: ["ignore", "pipe", "pipe"],
      },
    );
    let stdout = "";
    let stderr = "";
    child.stdout.on("data", (chunk) => (stdout += chunk));
    child.stderr.on("data", (chunk) => (stderr += chunk));
    const code = await new Promise((resolve) => child.on("close", resolve));
    const lines = stdout.split("\n").filter(Boolean);
    const emitted: Record<string, unknown>[] = lines.map((line) =>
      JSON.parse(line),
    );
    const calls: { label: string; args: string[]; stdin: string }[] =
      readFileSync(join(folder, "calls"), "utf8")
        .trim()
        .split("\n")
        .map((line) => JSON.parse(line));
    return {
      code,
      stderr,
      emitted,
      problems: emitted.find((line) => line.problems)?.problems,
      calls: calls.map((call) => call.label),
      left: readdirSync(temporary),
    };
  } finally {
    rmSync(folder, { recursive: true, force: true });
  }
}

const START = ["create", "cp", "start", "cdp ready"];
const CLEANUP = ["empty profile", "return profile", "network rm"];

// 실행마다 따로 만든 폴더만 쓰므로 함께 돌린다.
describe(
  "이미지 검사의 순서와 판정",
  {
    concurrency: Math.min(4, availableParallelism()),
  },
  () => {
    test("확인이 모두 통과하면 정한 순서로 컨테이너를 세 번 띄우고 모두 지운 뒤 0 으로 끝난다", async () => {
      const run = await runProbe();
      assert.equal(run.code, 0, run.stderr);
      assert.deepEqual(run.left, []);
      assert.deepEqual(run.calls, [
        ...["network create", "run backend", "own profile", "install heap"],
        // 1. 열쇠 파일 없이
        ...START,
        ...["cgroup", "screen", "cgroup", "cgroup"],
        ...["denied backend", "denied peer"],
        ...["service ready signed", "inside renderer_limit", "rm"],
        // 2. 열쇠 파일을 두고
        ...["run web", "web credentials", "secure web", "write key"],
        ...START,
        ...["service ready signed", "inside key_present"],
        ...["inspect", "image inspect", "history"],
        ...["service ready unsigned", "service startup.trim wrong_key"],
        "service startup.trim signed",
        ...[
          "inside heap_settled",
          "inside service",
          "inside processes",
          "cgroup",
        ],
        "image login-screen.mjs",
        ...["tabs open", "cgroup", "inside service", "inside processes"],
        ...["image selected-page.mjs", "image engine-image.mjs"],
        ...["health", "inside listeners"],
        ...["image login-site-display-image.mjs", "image reading-image.mjs"],
        ...[
          "inside listeners",
          "inside downloads",
          "service screen.tabs signed",
        ],
        ...["inside service", "inside processes", "cgroup"],
        ...["service screen.read signed", "service screen.screenshot signed"],
        ...["image acting-image.mjs", "image entry-image.mjs"],
        ...["inside service", "inside processes", "cgroup"],
        ...["tabs list", "tabs cookies", "inside service"],
        ...["image reconnect-image.mjs", "inside heap", "service ready signed"],
        ...["inside service", "tabs list", "tabs cookies"],
        ...["inside downloads", "running"],
        ...["inside log", "inside stream_leak", "rm"],
        // 3. 같은 프로필로 다시
        "write key",
        ...START,
        "service ready signed",
        ...["image startup-image.mjs", "image crash-image.mjs", "inside log"],
        // 남은 컨테이너(backend, web, 세 번째 브라우저)와 프로필
        ...["rm", "rm", "rm", ...CLEANUP],
      ]);
      assert.deepEqual(
        run.emitted.map((line) => Object.keys(line)[0]),
        [
          ...["ready_seconds", "after_start", "identity", "after_pages"],
          ...["backend_rejections", "rejections", "keyless_service"],
          ...[
            "renderer_process_limit",
            "service_ready",
            "key_file_after_start",
          ],
          ...["unsigned", "startup_trim", "service_after_start"],
          ...["login_screen_isolation", "after_site_tabs", "selected_page"],
          ...[
            "isolated_selector_engine",
            "service_health",
            "login_site_display",
          ],
          ...["read_bytes", "service_after_attach", "read_site", "acting"],
          ...["entry", "service_after_acts", "handoff_dialog_sessions"],
          ...["heap_live_peak_bytes", "service_restart", "log_lines"],
          ...["first_calls_after_start", "recovered_attached_crash"],
          "log_lines_after_restart",
        ],
      );
    });

    test("확인마다 틀린 답을 받아도 끝까지 돌고 문제를 확인한 순서대로 모두 알린 뒤 1 로 끝난다", async () => {
      const wrong = { status: 200, body: {}, signed: true, verified: false };
      const run = await runProbe({
        cgroup: [{ pids_current: 512, cpu_usec: 0 }],
        screen: [
          {
            identity: { userAgent: "Chrome", webdriver: true, brands: [] },
            screenshot_bytes: 0,
            screencast: null,
            dialog_seen: false,
            pages: [{ brands: ["HeadlessChrome"] }],
          },
        ],
        "service ready signed": [
          wrong,
          signed({ chromium: true, operations: [] }),
          wrong,
        ],
        "service ready unsigned": [wrong],
        "service startup.trim wrong_key": [wrong],
        "service startup.trim signed": [wrong],
        "inside renderer_limit": [null],
        "inside key_present": [true],
        "inside heap": [{ live: 100 * MIB * 100, used: 0, settled: 0 }],
        "inside service": [null, null, null, null, service(10)],
        "inside listeners": [["a"], ["b"]],
        "inside downloads": [false],
        "inside stream_leak": [true],
        "inside log": [
          ['{"op":"screen.tabs","caller":"screen","url":"image-prefix"}'],
        ],
        "tabs list": [tabs, []],
        "tabs cookies": [[]],
        health: ["unhealthy"],
        running: ["false"],
        "image login-site-display-image.mjs": [{ login_site_display: false }],
      });
      assert.equal(run.code, 1, run.stderr);
      assert.deepEqual(run.left, []);
      assert.deepEqual(run.problems, [
        "headless marker in user agent",
        "navigator.webdriver is not false",
        "empty screenshot",
        "no screencast frame",
        "dialog was not seen in Chromium",
        "service without key did not answer no_key",
        "renderer process limit is null, expected 8",
        "ready operations differ from the source",
        "key file remains in the profile",
        "unsigned request was not rejected",
        "wrong key request was not rejected",
        "signed startup.trim did not succeed",
        "service process was not found after start",
        "service process was not found after opening tabs",
        "pids 512 reached limit 512",
        "browser service health check failed",
        "login site display did not run",
        "연결 뒤 대기 포트가 달라졌다",
        "연결 전후 내려받은 파일의 위치나 내용이 달라졌다",
        "서비스 힙 상한이 GC 뒤에 남은 최대 힙의 두 배보다 작다",
        "GC 뒤에 남은 힙이 뜬 직후보다 허용 넘게 늘었다",
        "service did not restart as a new process",
        "service did not come back after it was killed",
        "tabs changed after the service restarted",
        "synthetic cookie changed after the service restarted",
        "서비스가 다시 뜬 뒤 내려받은 파일이 없어지거나 달라졌다",
        "browser container exited while the service restarted",
        "서비스 출력에 입력이나 확인 창 본문이 남았다",
        "동작 기록에 문서 내용이 남았다",
        "원격 화면의 열기와 닫기 기록이 다르다",
        "화면 읽기 기록에 사이트가 없다",
        "실패 기록에 사이트가 없다: secret_visible",
        "실패 기록에 사이트가 없다: too_large",
        "원격 화면 목록이 기록에 남았다",
        "조작 기록에 단계 수와 사이트가 없다",
        "여는 항목 기록에 누른 수와 사이트가 없다",
        "닿지 못한 주소로 가기의 기록이 없다",
        "log line 0 has fields url",
        "startup.trim was not logged",
        "log lines were lost across container restart",
      ]);
    });

    test("서명한 준비 요청이 끝내 성공하지 못하면 켤 때와 다시 켤 때를 따로 알린다", async () => {
      const failed = { status: 503, body: { code: "no_key" }, signed: false };
      const run = await runProbe({ "service ready signed": [failed] });
      assert.equal(run.code, 1, run.stderr);
      assert.deepEqual(run.problems, [
        "signed ready did not succeed",
        "service did not come back after it was killed",
        "signed ready did not succeed after container restart",
      ]);
    });

    for (const [name, changed, message, created] of [
      [
        "CDP 가 열리지 않으면",
        { "cdp ready": ["FAIL"] },
        "CDP did not answer",
        1,
      ],
      [
        "창 목록에 연결하지 못하면",
        { "service screen.tabs signed": [{ body: { code: "not_ready" } }] },
        "창 목록 연결 실패: not_ready",
        2,
      ],
      [
        "화면을 읽지 못하면",
        { "service screen.read signed": [{ body: { code: "busy" } }] },
        "화면 읽기 실패: busy",
        2,
      ],
      [
        "화면 사진을 받지 못하면",
        { "service screen.screenshot signed": [{ body: { code: "busy" } }] },
        "화면 사진 실패: busy",
        2,
      ],
      [
        "합성 페이지 검사가 실패하면",
        { "image acting-image.mjs": ["FAIL"] },
        "실패: 1",
        2,
      ],
    ] as [string, Answers, string, number][])
      test(`${name} 바로 멈추고 띄운 것을 모두 지운 뒤 까닭을 알린다`, async () => {
        const run = await runProbe(changed);
        assert.equal(run.code, 1);
        assert.match(run.stderr, new RegExp(message));
        assert.deepEqual(run.left, []);
        assert.equal(
          run.calls.filter((call) => call === "create").length,
          created,
        );
        // backend 와 떠 있던 브라우저를 지우고, 두 번째부터는 web 도 있다. 첫 브라우저는 그 앞에서 지웠다
        assert.deepEqual(run.calls.slice(created === 1 ? -5 : -6), [
          ...Array(created === 1 ? 2 : 3).fill("rm"),
          ...CLEANUP,
        ]);
        assert.equal(run.problems, undefined);
      });

    test("렌더러와 프로세스 상한을 받지 않으면 그 확인만 건너뛴다", async () => {
      const run = await runProbe(
        { cgroup: [{ pids_current: 9999, cpu_usec: 0 }] },
        ["--renderer-limit", "", "--pids-limit", ""],
      );
      assert.equal(run.code, 0, run.stderr);
      assert.ok(!run.calls.includes("inside renderer_limit"));
    });
  },
);
