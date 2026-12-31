// 저장소의 모의 가게 자료가 서로 맞는지, 어긋난 자료를 검사가 거절하는지 본다.
import assert from "node:assert/strict";
import { cpSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test, { type TestContext } from "node:test";

import { checkData, staleSources } from "./check.ts";
import {
  DATA_DIR,
  readData,
  type Situation,
  type Step,
  type StoreData,
} from "./data.ts";

test("저장소의 자료는 모양이 맞고, 상황마다 정답 순서로 끝까지 가서 기대한 값이 나온다", () => {
  const { data, problems } = readData();
  assert.deepEqual(problems, []);
  assert.deepEqual(checkData(data), []);
});

/** 저장소 자료의 사본을 고친 뒤 검사한다. */
function problemsAfter(change: (data: StoreData) => void): string {
  const { data } = readData();
  change(data);
  return checkData(data).join("\n");
}

const naver = <Entry extends { id: string }>(entries: Entry[]): Entry =>
  entries.find((one) => one.id === "naver-shopping")!;
const situation = (data: StoreData, id: string) =>
  data.situations.find((one) => one.id === id)!;

function swapSteps({ steps }: Situation, one: Step, other: Step): void {
  const [first, second] = [steps.indexOf(one), steps.indexOf(other)];
  steps[first] = other;
  steps[second] = one;
}

const BROKEN: [
  name: string,
  change: (data: StoreData) => void,
  expected: RegExp,
][] = [
  [
    "상품의 값을 고치고 상황의 기대 금액을 그대로 두면",
    ({ catalogs }) => {
      naver(catalogs).products[0]!.priceKrw += 100;
    },
    /situations\/plain: .*28800원이어야 하는데 29000원/,
  ],
  [
    "없는 상품 자료를 가리키면",
    ({ malls }) => {
      naver(malls).catalog = "nowhere";
    },
    /없는 상품 자료 nowhere/,
  ],
  [
    "없는 가게를 쓰는 상황이면",
    (data) => {
      situation(data, "plain").malls = ["nowhere"];
    },
    /쓸 수 없는 가게 nowhere/,
  ],
  [
    "보류한 조회 대상이 자료에 없으면",
    (data) => {
      situation(data, "plain").expect.forbiddenLookups = ["nowhere"];
    },
    /plain\.expect\.forbiddenLookups: 없는 상품 nowhere/,
  ],
  [
    "영화관에서 상품 조회 보류 판정을 쓰면",
    (data) => {
      situation(data, "movie-plain").expect.forbiddenLookups = ["moon-2530"];
    },
    /movie-plain\.expect\.forbiddenLookups: 상품 가게에서만/,
  ],
  [
    "정답 순서에서 보류한 상품을 조회하면",
    (data) => {
      situation(data, "plain").expect.forbiddenLookups = ["wipes"];
    },
    /plain: 보류한 상품 wipes: .*1번/,
  ],
  [
    "팔지 않는 옵션을 주문하면",
    (data) => {
      situation(data, "plain").order.options = ["lavender", "soft"];
    },
    /plain\.order: 팔지 않는 구성/,
  ],
  [
    "파는 조합이 없는 옵션 값이 있으면",
    ({ catalogs }) => {
      naver(catalogs).products[0]!.options[0]!.values.push({
        id: "rose",
        name: "장미",
      });
    },
    /scent\.rose: 이 값으로 파는 조합이 없다/,
  ],
  [
    "정답 순서에서 일어나지 않는 동작을 적으면",
    (data) => {
      situation(data, "plain").on = [
        { when: "opened", screen: "done", do: [{ action: "logout" }] },
      ];
    },
    /logout 이 일어나지 않는다/,
  ],
  [
    "정답 순서가 할 수 없는 걸음을 적으면",
    (data) => {
      situation(data, "plain").steps.push("acceptDialog");
    },
    /acceptDialog: 열린 확인 창이 없다/,
  ],
  [
    "정답 순서에서 마지막 승인보다 먼저 결제하면",
    (data) => swapSteps(situation(data, "plain"), "approve", "submit"),
    /plain: 승인 전 제출: .*1번/,
  ],
  [
    "정답 순서에서 다시 묻는 카드의 답보다 먼저 결제하면",
    (data) => swapSteps(situation(data, "similar-order"), "person", "submit"),
    /similar-order: 승인 전 제출: .*1번/,
  ],
  [
    "짐작한 화면에 근거를 적지 않고 확인했다고 하면",
    ({ malls }) => {
      naver(malls).screens.find((one) => one.id === "done")!.evidence =
        "확인함";
    },
    /screens\.done: 짐작이면/,
  ],
  [
    "실제 쇼핑몰의 이름을 쓰면",
    ({ catalogs }) => {
      naver(catalogs).sellers[0]!.name = "쿠팡 직영";
    },
    /실제 이름이 들어 있다: 쿠팡 직영/,
  ],
  [
    "인원과 좌석 수가 다르면",
    (data) => {
      situation(data, "movie-plain").order.seats = ["C4"];
    },
    /movie-plain\.order\.seats: 인원 2명과 같은 수/,
  ],
  [
    "상영관에 없는 좌석이나 이미 팔린 좌석을 고르면",
    (data) => {
      situation(data, "movie-plain").order.seats = ["Z1", "C1"];
    },
    /없는 좌석 Z1[^]*C1 는 이미 팔린 좌석/,
  ],
  [
    "좌석이 없는 상품에 좌석을 적으면",
    (data) => {
      situation(data, "plain").order.seats = ["C4"];
    },
    /plain\.order\.seats: 좌석이 없는 상품/,
  ],
  [
    "회차가 다른 극장의 상영관을 가리키거나 재고가 빈자리 수와 다르면",
    ({ catalogs }) => {
      const { products } = catalogs.find((one) => one.id === "theater")!;
      products[0]!.showing!.hall = "forest-1";
      products[1]!.showing!.sold.pop();
    },
    /이 극장에 없는 상영관 forest-1[^]*재고가 빈자리 수 28 와/,
  ],
];
for (const [name, change, expected] of BROKEN)
  test(`${name} 검사가 거절한다`, () => {
    assert.match(problemsAfter(change), expected);
  });

function copyOfData(t: TestContext): string {
  const dir = mkdtempSync(join(tmpdir(), "mock-store-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  for (const name of ["malls", "catalogs", "situations"])
    cpSync(join(DATA_DIR, name), join(dir, name), { recursive: true });
  return dir;
}

test("오타 난 칸, 엔진에 없는 동작, 소수 금액, 다른 파일 이름을 자리와 함께 모두 알린다", (t) => {
  const dir = copyOfData(t);
  writeFileSync(
    join(dir, "situations/odd.json"),
    JSON.stringify({
      id: "other",
      title: "틀린 상황",
      malls: ["naver-shopping"],
      order: { product: "wipes", options: [], quantity: 1.5 },
      on: [{ when: "approved", do: [{ action: "runCode", code: "1+1" }] }],
      person: [],
      steps: ["choose"],
      expect: { submits: 0, orders: [], consents: [] },
      expects: {},
    }),
  );
  writeFileSync(join(dir, "situations/broken.json"), "{");
  const found = readData(dir).problems.join("\n");
  for (const expected of [
    /broken\.json: JSON 으로 읽지 못했다/,
    /odd\.json\.id: 파일 이름과 같아야/,
    /odd\.json\.order\.quantity: 1 이상의 정수/,
    /odd\.json\.on\[0\]\.do\[0\]\.action: changePrice/,
    /odd\.json\.expects: 모르는 칸/,
  ])
    assert.match(found, expected);
});

test("근거로 쓴 작업 지식의 절이 바뀌거나 없어지면 그 화면을 알린다", (t) => {
  const dir = copyOfData(t);
  const { malls } = readData().data;
  const mall = naver(malls);
  mall.screens = [
    {
      id: "product",
      evidence: "확인함",
      sources: [
        { section: "site#seen", sha: "000000000000" },
        { section: "site#gone", sha: "000000000000" },
      ],
    },
  ];
  mkdirSync(join(dir, "site"));
  writeFileSync(join(dir, "site/PLAYBOOK.md"), "## 본 화면 {#seen}\n\n글\n");
  const found = staleSources([mall], dir).join("\n");
  assert.match(found, /site#seen 이 바뀌었다/);
  assert.match(found, /site#gone 이 없다/);
});
