// 저장소의 상황을 실제 Chromium 에서 끝까지 사 본다. 상황과 틀린 순서의 목록은 check-screens.ts 가 갖는다.
import assert from "node:assert/strict";
import test from "node:test";

import { checkScreens } from "./check-screens.ts";
import { CHROMIUM } from "./chromium.ts";
import { readData } from "./data.ts";

if (process.env.CI && !CHROMIUM)
  throw new Error("CI 머신에 Chromium 이 없어 모의 가게를 확인하지 못한다");

test(
  "상황마다 정답 순서로 누르면 두 폭에서 끝까지 가서 장부가 기대와 같고, 틀리게 사면 장부가 잡는다",
  { skip: CHROMIUM ? false : "Chromium 이 없다", timeout: 240_000 },
  async () => {
    assert.deepEqual(await checkScreens(readData().data), []);
  },
);
