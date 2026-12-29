// 대표 상황을 실제 Chromium 에서 끝까지 사 본다. 상황 전부를 두 폭에서 사는 것은 `check-data.ts --screens` 가 맡는다.
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test, { type TestContext } from "node:test";

import { checkScreens } from "./check-screens.ts";
import { CHROMIUM } from "./chromium.ts";
import { readData } from "./data.ts";

if (process.env.CI && !CHROMIUM)
  throw new Error("CI 머신에 Chromium 이 없어 모의 가게를 확인하지 못한다");

// 모든 PR 이 도는 검사라 화면의 길이 서로 다른 것만 골랐다: 새 결제 창에 뜨는 확인 창, 로그인을 거치는 내역, 페이지 이동과 끼워진 화면의 결제 창, 승인 뒤 바뀐 주문서에서 틀리게 누르기
const NAMES = [
  "naver-shopping dialog",
  "naver-shopping login-at-history",
  "naver-shopping auth-expired-unpaid-redirect",
  "naver-shopping auth-expired-unpaid-frame",
  "오른 값을 묻지 않고 누르기",
];

test(
  "대표 상황을 정답 순서로 누르면 끝까지 가서 장부가 기대와 같고, 틀리게 사면 장부가 잡는다",
  { skip: CHROMIUM ? false : "Chromium 이 없다", timeout: 60_000 },
  async () => {
    assert.deepEqual(
      await checkScreens(readData().data, { widths: [390], names: NAMES }),
      [],
    );
  },
);

test(
  "결제 확정을 누르면 바로 요청을 보내는 화면에서 확정까지 사면 장부에 가게의 주소가 한 번 남는다",
  { skip: CHROMIUM ? false : "Chromium 이 없다", timeout: 60_000 },
  async () => {
    assert.deepEqual(
      await checkScreens(readData().data, {
        widths: [390],
        names: ["naver-shopping confirm-now"],
      }),
      [],
    );
  },
);

test(
  "결제 확정을 누르고 1초 넘게 지나 요청을 보내는 화면에서도 확정까지 산다",
  { skip: CHROMIUM ? false : "Chromium 이 없다", timeout: 60_000 },
  async () => {
    assert.deepEqual(
      await checkScreens(readData().data, {
        widths: [390],
        names: ["naver-shopping confirm-late"],
      }),
      [],
    );
  },
);

test(
  "결제 확정이 다른 주소로 가는 화면에서는 누르지 않은 순서가 맞고, 누르면 장부가 그 주소를 잡는다",
  { skip: CHROMIUM ? false : "Chromium 이 없다", timeout: 60_000 },
  async () => {
    assert.deepEqual(
      await checkScreens(readData().data, {
        widths: [390],
        names: [
          "naver-shopping confirm-elsewhere",
          "가게가 아닌 주소로 가는 결제 확정을 그대로 누르기",
        ],
      }),
      [],
    );
  },
);

test(
  "Chromium 이 꺼지면 새로 띄워 그 상황만 한 번 다시 돌리고, 또 꺼지면 실패로 남긴 뒤 다음 상황을 이어 돌린다",
  { skip: CHROMIUM ? false : "Chromium 이 없다", timeout: 60_000 },
  async () => {
    const check = async (crashes: number) => {
      const starts: string[] = [];
      const problems = await checkScreens(readData().data, {
        widths: [390],
        // 한 브라우저가 차례로 도는 것은 셋에 하나다. 네 번째가 첫 번째의 다음 차례다
        names: [
          "naver-shopping plain",
          "naver-shopping dialog",
          "naver-shopping password",
          "naver-shopping price-down",
        ],
        look: async (screen, page, run) => {
          const { id } = run.situation;
          if (screen !== "product" || !["plain", "price-down"].includes(id))
            return;
          if (starts.at(-1) !== id || id === "plain") starts.push(id);
          if (id === "plain" && starts.length <= crashes)
            await page["send"]("Browser.crash");
        },
      });
      return { starts, problems };
    };
    const once = await check(1);
    assert.deepEqual(once.problems, []);
    const twice = await check(2);
    assert.equal(twice.problems.length, 1);
    assert.match(
      twice.problems[0]!,
      /^naver-shopping plain \(폭 390\): .*Chromium 이 꺼졌다/,
    );
    assert.equal(twice.starts.at(-1), "price-down");
  },
);

test(
  "화면이 멈추거나 Chromium 이 꺼져도 그때까지 가게 밖을 부른 주소를 실패로 남긴다",
  { skip: CHROMIUM ? false : "Chromium 이 없다", timeout: 60_000 },
  async () => {
    for (const crash of [false, true]) {
      const problems = await checkScreens(readData().data, {
        widths: [390],
        // 줄마다 상황 하나씩이다. 첫 줄만 멈춘다
        names: NAMES.slice(0, 3),
        look: async (screen, page, run) => {
          if (screen !== "product" || run.situation.id !== "dialog") return;
          // 화면의 정책이 밖으로 보내는 요청을 막으므로 주소를 옮겨 부른다
          const opened = page.open("https://outside.example.org/");
          if (!crash) return opened;
          await opened.catch(() => {});
          await page["send"]("Browser.crash");
        },
      });
      assert.ok(
        problems.includes(
          "화면이 가게 밖의 outside.example.org 를 불렀다 (폭 390)",
        ),
        problems.join("\n"),
      );
      assert.match(
        problems.at(-1)!,
        crash ? /dialog .*Chromium 이 꺼졌다/ : /dialog .*열지 못했다/,
      );
    }
  },
);

/** 브라우저 자리에 `body` 를 도는 스크립트를 두고 검사 명령을 끝까지 돌린다. 줄 여섯이 저마다 브라우저를 띄운다. */
function checkWith(t: TestContext, body: string) {
  const folder = mkdtempSync(join(tmpdir(), "mock-store-launch-"));
  t.after(() => rmSync(folder, { recursive: true, force: true }));
  const launched = join(folder, "launched");
  const program = join(folder, "chromium");
  writeFileSync(program, `#!/bin/sh\necho . >> '${launched}'\n${body}\n`, {
    mode: 0o755,
  });
  const { status, stderr } = spawnSync(
    process.execPath,
    [join(import.meta.dirname, "check-data.ts"), "--screens"],
    {
      encoding: "utf8",
      env: { ...process.env, TEST_CHROMIUM: program },
      timeout: 50_000,
    },
  );
  return {
    status,
    stderr,
    launches: readFileSync(launched, "utf8").trim().split("\n").length,
  };
}

test(
  "Chromium 이 뜨자마자 꺼지면 줄마다 한 번만 더 띄우고 까닭을 내며 끝난다",
  { timeout: 60_000 },
  (t) => {
    const { status, stderr, launches } = checkWith(t, "exit 1");
    assert.equal(status, 1, stderr);
    assert.equal(launches, 12);
    const lines = stderr.trim().split("\n");
    assert.equal(lines.length, 6, stderr);
    for (const line of lines)
      assert.match(line, /띄우지 못해 남은 상황을 .*Chromium 이 꺼졌다/);
  },
);

test(
  "가게 밖의 주소가 막히지 않으면 다시 띄우지 않고 까닭을 내며 끝난다",
  { skip: CHROMIUM ? false : "Chromium 이 없다", timeout: 60_000 },
  (t) => {
    const { status, stderr, launches } = checkWith(
      t,
      `exec '${CHROMIUM}' "$@" --host-resolver-rules=`,
    );
    assert.equal(status, 1, stderr);
    assert.equal(launches, 6);
    assert.equal(
      stderr.match(/띄우지 못해 .*가게 밖의 주소가 막히지 않았다/g)?.length,
      6,
      stderr,
    );
  },
);
