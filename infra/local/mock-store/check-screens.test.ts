// 대표 상황을 실제 Chromium 에서 끝까지 사 본다. 상황 전부를 두 폭에서 사는 것은 `check-data.ts --screens` 가 맡는다.
import assert from "node:assert/strict";
import test from "node:test";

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
