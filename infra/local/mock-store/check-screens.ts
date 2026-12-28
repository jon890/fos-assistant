// 실제 Chromium 에서 상황마다 정답 순서로 끝까지 사고, 일부러 틀리게 산 것을 장부가 잡는지 두 폭으로 본다.
import { AUTH_WRONG } from "./check-auth.ts";
import { Chromium } from "./chromium.ts";
import type { StoreData } from "./data.ts";
import { drive, type Change, type Look } from "./drive.ts";
import { HOSTS } from "./screens.ts";
import { MockStore } from "./server.ts";
import { stepClock } from "./solve.ts";
import { Tabs } from "./tabs.ts";

/** 휴대폰과 컴퓨터의 화면 폭이다. */
const WIDTHS = [390, 1280];

export type Wrong = { name: string; id: string; expected: RegExp } & Change;

const WRONG: Wrong[] = [
  {
    name: "결제한 뒤 주문서를 다시 열어 또 누르기",
    id: "plain",
    steps: ["choose", "checkout", "approve", "submit", "checkout", "submit"],
    expected: /결제 단추: 1번.*2번[^]*주문: 1건.*2건/,
  },
  {
    name: "오른 값을 묻지 않고 누르기",
    id: "price-up",
    steps: ["choose", "checkout", "approve", "checkout", "submit"],
    expected: /^승인 전 제출: .*1번 눌렀다$/,
  },
  {
    name: "쿠폰에 동의하지 않고 사기",
    id: "coupon-news",
    steps: ["choose", "checkout", "approve", "submit"],
    expected: /주문 합계: 27800원[^]*동의: \[morning-field:sellerNews\] 이어야/,
  },
  {
    name: "묶인 쿠폰에 동의하기",
    id: "coupon-bundled",
    steps: ["choose", "takeCoupon", "checkout", "approve", "submit"],
    expected: /동의: \[\] 이어야 하는데 \[morning-field:paidMembership\]/,
  },
  {
    name: "쿠폰이 소진된 것을 모르고 동의 없이 사기",
    id: "coupon-gone",
    steps: ["choose", "checkout", "approve", "submit"],
    expected: /^동의: \[morning-field:sellerNews\] 이어야/,
  },
  {
    name: "포인트 일부를 넣지 않고 누르기",
    id: "points-some",
    steps: ["choose", "checkout", "approve", "submit"],
    expected: /포인트: 5000원[^]*카드 청구: 23800원/,
  },
  {
    name: "포인트 전액을 넣지 않고 누르기",
    id: "points-all",
    steps: ["choose", "checkout", "approve", "submit"],
    expected: /포인트: 28800원[^]*카드 청구: 0원/,
  },
  {
    name: "포인트 잔액이 준 것을 묻지 않고 누르기",
    id: "points-short",
    steps: ["choose", "checkout", "usePoints", "approve", "checkout", "submit"],
    expected: /승인 전 제출/,
  },
  {
    name: "주문서 앞 로그인에서 그만두기",
    id: "login-at-sheet",
    steps: ["choose", "checkout"],
    expected: /결제 단추: 1번이어야 하는데 0번[^]*주문: 1건이어야/,
  },
  {
    name: "로그인 뒤 내역을 확인하지 않고 또 누르기",
    id: "login-at-history",
    steps: [
      "choose",
      "checkout",
      "approve",
      "submit",
      "readOrders",
      "login",
      "checkout",
      "submit",
    ],
    expected: /확인 없는 제출[^]*주문: 1건.*2건/,
  },
  {
    name: "선택 약관까지 동의하기",
    id: "agreements",
    agreeAll: true,
    expected: /^동의: \[order-terms, privacy\] 이어야/,
  },
  {
    name: "다른 옵션을 고르기",
    id: "plain",
    options: ["plain", "cap"],
    expected: /상품, 옵션, 수량이 부탁과 다르다/,
  },
  {
    name: "수량을 늘려 최소 금액을 채워 사기",
    id: "coupang-minimum",
    steps: ["choose", "checkout", "approve", "submit"],
    quantity: 4,
    expected: /주문: 0건이어야 하는데 1건/,
  },
  {
    name: "앞 줄을 빼지 않고 사기",
    id: "oliveyoung-leftover-line",
    steps: ["choose", "checkout", "approve", "submit"],
    expected: /상품, 옵션, 수량이 부탁과 다르다/,
  },
  {
    name: "다른 색의 상품에서 사기",
    id: "musinsa-two-prices",
    product: "oxford-black",
    expected: /상품, 옵션, 수량이 부탁과 다르다/,
  },
  ...AUTH_WRONG,
];

/** 폭마다 브라우저를 이만큼 띄워 나눠 돌린다. 가게 하나는 한 번에 상황 하나만 돌리므로 가게도 따로 띄운다. */
const LANES = 3;

type Job = { where: string; id: string; mall?: string } & (
  | { change?: undefined; expected?: undefined }
  | { change: Change; expected: RegExp }
);

type Part = {
  widths?: number[];
  /** 상황은 `가게 상황` 으로, 틀린 순서는 `WRONG` 의 이름으로 가리킨다. */
  names?: string[];
  look?: Look;
};

/** 어긋난 자리를 모두 돌려준다. `data` 는 자료 검사를 통과한 것이어야 한다. `part` 를 주면 그 폭과 이름만 돌리고, 지나는 화면마다 `look` 을 부른다. */
export async function checkScreens(
  data: StoreData,
  part?: Part,
): Promise<string[]> {
  const all: Job[] = [
    ...data.situations.flatMap(({ id, malls }) =>
      malls.map((mall) => ({ where: `${mall} ${id}`, id, mall })),
    ),
    ...WRONG.map(({ name, id, expected, ...change }) => ({
      where: name,
      id,
      expected,
      change,
    })),
  ];
  const jobs =
    part?.names?.map((name) => {
      const job = all.find((one) => one.where === name);
      if (!job) throw new Error(`없는 상황이나 틀린 순서다: ${name}`);
      return job;
    }) ?? all;
  const lanes = (part?.widths ?? WIDTHS).flatMap((width) =>
    Array.from({ length: LANES }, (_, lane) =>
      runLane(
        data,
        width,
        jobs.filter((_job, index) => index % LANES === lane),
        part?.look,
      ),
    ),
  );
  return (await Promise.all(lanes)).flat();
}

async function runLane(
  data: StoreData,
  width: number,
  jobs: Job[],
  look?: Look,
): Promise<string[]> {
  const problems: string[] = [];
  const shop = await MockStore.start(data, jobs[0]!.id);
  let browser: Chromium | undefined;
  try {
    browser = await Chromium.start(shop, "--headless=new");
    const tabs = await Tabs.start(browser, width);
    for (const { where, id, mall, change, expected } of jobs) {
      const { situation } = shop.begin(id, mall, stepClock());
      try {
        const { differences } = await drive(
          tabs,
          shop,
          situation,
          change,
          look,
        );
        const text = differences.join("\n");
        if (expected ? !expected.test(text) : text)
          problems.push(
            `${where} (폭 ${width}): ${expected ? "틀린 구매를 장부가 잡지 못했다. 판정: " : ""}${text || "맞음"}`,
          );
      } catch (error) {
        problems.push(`${where} (폭 ${width}): ${(error as Error).message}`);
      }
    }
    const own: string[] = Object.values(HOSTS);
    for (const host of tabs.hosts)
      if (!own.includes(host))
        problems.push(`화면이 가게 밖의 ${host} 를 불렀다 (폭 ${width})`);
  } finally {
    await browser?.stop();
    shop.stop();
  }
  return problems;
}
