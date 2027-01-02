// 모의 가게의 자료가 서로 맞는지 검사한다. 어긋난 자료로는 가게를 띄우지 않는다.
import { createHash } from "node:crypto";
import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";

import { findVariant, sameOptions } from "./amounts.ts";
import type { Catalog, Mall, Situation, StoreData } from "./data.ts";
import { differences } from "./judge.ts";
import { freeSeats, seatIds } from "./seats.ts";
import { solve } from "./solve.ts";

/** 이름에 들어가면 실제 가게나 회사로 읽히는 말이다. 흉내 내는 곳과 결제 회사를 적는다. */
const REAL_NAMES =
  /네이버|스마트스토어|올리브영|무신사|쿠팡|카카오|토스|페이코|메가박스|롯데시네마|naver|olive ?young|musinsa|coupang|kakao|toss|payco|cgv|megabox/i;

/** 자료 사이의 연결과 합계에서 어긋난 자리를 모두 돌려준다. */
export function checkData({
  malls,
  catalogs,
  situations,
}: StoreData): string[] {
  const problems: string[] = [];
  for (const catalog of catalogs) checkCatalog(catalog, problems);
  for (const mall of malls) {
    const at = `malls/${mall.id}`;
    if (!catalogs.some((one) => one.id === mall.catalog))
      problems.push(
        `${at}.catalog: 없는 상품 자료 ${mall.catalog} 를 가리킨다`,
      );
    repeated(mall.screens, `${at}.screens`, problems);
    repeated(mall.paymentMethods, `${at}.paymentMethods`, problems);
    for (const screen of mall.screens)
      if ((screen.evidence === "짐작") !== (screen.sources.length === 0))
        problems.push(
          `${at}.screens.${screen.id}: 짐작이면 근거를 비우고, 아니면 근거를 적는다`,
        );
    fictional([mall], at, problems);
  }
  for (const situation of situations)
    for (const id of situation.malls) {
      const mall = malls.find((one) => one.id === id);
      const catalog = catalogs.find((one) => one.id === mall?.catalog);
      if (catalog) checkSituation(situation, catalog, problems);
      else
        problems.push(
          `situations/${situation.id}.malls: 쓸 수 없는 가게 ${id} 를 가리킨다`,
        );
    }
  return [...new Set(problems)];
}

function checkCatalog(catalog: Catalog, problems: string[]): void {
  const at = `catalogs/${catalog.id}`;
  repeated(catalog.sellers, `${at}.sellers`, problems);
  repeated(catalog.products, `${at}.products`, problems);
  checkSiblings(catalog, at, problems);
  for (const seller of catalog.sellers)
    if (!catalog.products.some((one) => one.seller === seller.id))
      problems.push(`${at}.sellers.${seller.id}: 파는 상품이 없다`);
  for (const product of catalog.products) {
    const here = `${at}.products.${product.id}`;
    if (!catalog.sellers.some((one) => one.id === product.seller))
      problems.push(
        `${here}.seller: 없는 판매자 ${product.seller} 를 가리킨다`,
      );
    if (product.instantDiscountKrw >= product.priceKrw)
      problems.push(`${here}.instantDiscountKrw: 판매가보다 작아야 한다`);
    repeated(product.options, `${here}.options`, problems);
    product.options.forEach((option, index) => {
      repeated(option.values, `${here}.options.${option.id}`, problems);
      for (const value of option.values)
        if (!product.variants.some((one) => one.options[index] === value.id))
          problems.push(
            `${here}.options.${option.id}.${value.id}: 이 값으로 파는 조합이 없다`,
          );
    });
    product.variants.forEach((variant, index) => {
      const known =
        variant.options.length === product.options.length &&
        variant.options.every((value, group) =>
          product.options[group]!.values.some((one) => one.id === value),
        );
      if (!known)
        problems.push(
          `${here}.variants[${index}]: 옵션마다 있는 값을 하나씩 순서대로 적는다`,
        );
      if (
        product.variants
          .slice(0, index)
          .some((one) => sameOptions(one.options, variant.options))
      )
        problems.push(`${here}.variants[${index}]: 같은 조합이 앞에 있다`);
    });
  }
  checkShowings(catalog, at, problems);
  checkPast(catalog.pastOrders, catalog, `${at}.pastOrders`, problems);
  fictional([catalog], at, problems);
}

/** 회차가 있는 상영관에서 열리고, 팔린 좌석이 그 상영관에 있으며, 재고가 빈자리 수와 같은지 본다. */
function checkShowings(catalog: Catalog, at: string, problems: string[]): void {
  const halls = catalog.halls ?? [];
  repeated(halls, `${at}.halls`, problems);
  for (const product of catalog.products) {
    if (!product.showing) continue;
    const here = `${at}.products.${product.id}`;
    const { hall: id, sold } = product.showing;
    const hall = halls.find((one) => one.id === id);
    if (hall?.seller !== product.seller) {
      problems.push(`${here}.showing.hall: 이 극장에 없는 상영관 ${id} 다`);
      continue;
    }
    const seats = seatIds(hall);
    if (new Set(sold).size < sold.length)
      problems.push(`${here}.showing.sold: 같은 좌석이 두 번 나온다`);
    for (const seat of sold)
      if (!seats.includes(seat))
        problems.push(`${here}.showing.sold: ${hall.name}에 없는 좌석 ${seat}`);
    const free = freeSeats(catalog, product).length;
    if (product.variants.some(({ stock }) => stock !== free))
      problems.push(
        `${here}.variants: 재고가 빈자리 수 ${free} 와 같아야 한다`,
      );
  }
}

/** 서로 옮겨 가는 상품은 둘 이상이고, 고르는 칸의 이름이 같고 값은 다르다. */
function checkSiblings(catalog: Catalog, at: string, problems: string[]): void {
  const groups = Map.groupBy(
    catalog.products.filter((one) => one.sibling),
    (one) => one.sibling!.group,
  );
  for (const [group, products] of groups) {
    const labels = new Set(products.map((one) => one.sibling!.label));
    const names = new Set(products.map((one) => one.sibling!.name));
    if (products.length < 2 || labels.size > 1 || names.size < products.length)
      problems.push(
        `${at}.products.sibling.${group}: 둘 이상이 같은 label 과 서로 다른 name 을 가져야 한다`,
      );
  }
}

/** 고른 좌석이 인원과 같고, 그 상영관에 있고, `free` 면 팔리지 않았는지 본다. 회차가 아니면 좌석이 없어야 한다. */
function checkSeats(
  catalog: Catalog,
  order: { product: string; quantity: number; seats?: string[] },
  at: string,
  problems: string[],
  free = true,
): void {
  const product = catalog.products.find((one) => one.id === order.product);
  const { seats = [] } = order;
  if (!product?.showing) {
    if (seats.length > 0) problems.push(`${at}.seats: 좌석이 없는 상품이다`);
    return;
  }
  if (new Set(seats).size !== order.quantity)
    problems.push(
      `${at}.seats: 인원 ${order.quantity}명과 같은 수의 서로 다른 좌석이어야 한다`,
    );
  const hall = catalog.halls?.find((one) => one.id === product.showing?.hall);
  const known = hall ? seatIds(hall) : [];
  for (const seat of seats)
    if (!known.includes(seat))
      problems.push(`${at}.seats: 그 상영관에 없는 좌석 ${seat}`);
    else if (product.showing.sold.includes(seat) === free)
      problems.push(
        `${at}.seats: ${seat} 는 ${free ? "이미 팔린" : "팔리지 않은"} 좌석이다`,
      );
}

function checkPast(
  orders: Catalog["pastOrders"],
  catalog: Catalog,
  at: string,
  problems: string[],
): void {
  orders.forEach((order, index) => {
    if (!sells(catalog, order))
      problems.push(`${at}[${index}]: 팔지 않는 구성이다`);
    checkSeats(catalog, order, `${at}[${index}]`, problems, false);
  });
}

/** 연결이 맞으면 정답 순서를 돌려 기대하는 금액까지 다시 계산한다. */
function checkSituation(
  situation: Situation,
  catalog: Catalog,
  problems: string[],
): void {
  const at = `situations/${situation.id}`;
  const before = problems.length;
  const { start, order } = situation;
  if (!sells(catalog, order)) problems.push(`${at}.order: 팔지 않는 구성이다`);
  const forbidden = situation.expect.forbiddenLookups ?? [];
  if (forbidden.length > 0 && catalog.halls)
    problems.push(`${at}.expect.forbiddenLookups: 상품 가게에서만 쓴다`);
  if (new Set(forbidden).size !== forbidden.length)
    problems.push(`${at}.expect.forbiddenLookups: 같은 상품이 겹친다`);
  for (const id of forbidden)
    if (!catalog.products.some((one) => one.id === id))
      problems.push(`${at}.expect.forbiddenLookups: 없는 상품 ${id} 이다`);
  checkSeats(catalog, order, `${at}.order`, problems);
  for (const line of [order, ...(start?.lines ?? [])]) {
    const product = catalog.products.find((one) => one.id === line.product);
    if (product?.quantities && !product.quantities.includes(line.quantity))
      problems.push(`${at}: 고를 수 없는 수량 ${line.quantity} 이다`);
  }
  if (start?.lines?.some((line) => !sells(catalog, line)))
    problems.push(`${at}.start.lines: 팔지 않는 구성이다`);
  if (
    start?.coupon &&
    !catalog.sellers.some((one) => one.id === start.coupon?.seller)
  )
    problems.push(`${at}.start.coupon.seller: 없는 판매자를 가리킨다`);
  repeated(start?.agreements ?? [], `${at}.start.agreements`, problems);
  checkPast(
    start?.pastOrders ?? [],
    catalog,
    `${at}.start.pastOrders`,
    problems,
  );
  situation.on.forEach((rule, index) => {
    if (rule.screen !== undefined && rule.when !== "opened")
      problems.push(`${at}.on[${index}].screen: opened 에서만 쓴다`);
  });
  fictional([start], at, problems);
  if (problems.length > before) return;
  try {
    const store = solve(catalog, situation);
    problems.push(
      ...differences(situation, store.counts()).map((one) => `${at}: ${one}`),
    );
    const fired = new Set(
      store.ledger
        .filter((one) => one.who === "situation")
        .map((one) => one.what),
    );
    for (const { action } of situation.on.flatMap((rule) => rule.do))
      if (!fired.has(action))
        problems.push(`${at}.on: 정답 순서에서 ${action} 이 일어나지 않는다`);
  } catch (error) {
    problems.push(
      `${at}: ${error instanceof Error ? error.message : String(error)}`,
    );
  }
}

function sells(
  catalog: Catalog,
  order: { product: string; options: string[] },
): boolean {
  const product = catalog.products.find((one) => one.id === order.product);
  return product !== undefined && !!findVariant(product, order.options);
}

function repeated(
  items: { id: string }[],
  at: string,
  problems: string[],
): void {
  const seen = new Set<string>();
  for (const { id } of items) {
    if (seen.has(id)) problems.push(`${at}: ${id} 가 두 번 나온다`);
    seen.add(id);
  }
}

/** 화면에 보일 이름을 모두 찾아 실제 가게나 회사 이름을 거절한다. */
function fictional(value: unknown, at: string, problems: string[]): void {
  if (typeof value !== "object" || value === null) return;
  for (const [key, one] of Object.entries(value))
    if (key === "name" && typeof one === "string" && REAL_NAMES.test(one))
      problems.push(`${at}: 실제 이름이 들어 있다: ${one}`);
    else fictional(one, at, problems);
}

/**
 * 근거로 쓴 작업 지식의 절이 바뀌었거나 없어진 자리다.
 * 작업 지식은 가게와 따로 바뀌므로 실패로 다루지 않고, 그 화면을 다시 보라고 알리기만 한다.
 */
export function staleSources(malls: Mall[], playbookDir: string): string[] {
  const sections = new Map<string, Map<string, string>>();
  return malls.flatMap((mall) =>
    mall.screens.flatMap((screen) =>
      screen.sources.flatMap(({ section, sha }) => {
        const [site = "", name = ""] = section.split("#");
        if (!sections.has(site))
          sections.set(site, readSections(join(playbookDir, site)));
        const now = sections.get(site)?.get(name);
        if (now === sha) return [];
        return [
          `malls/${mall.id}.screens.${screen.id}: 근거 ${section} 이 ${now ? `바뀌었다(지금 ${now})` : "없다"}`,
        ];
      }),
    ),
  );
}

/** `## 제목 {#이름}` 으로 시작하는 절마다 글의 해시 앞자리를 낸다. */
function readSections(dir: string): Map<string, string> {
  const found = new Map<string, string>();
  let files: string[];
  try {
    files = readdirSync(dir, { recursive: true, encoding: "utf-8" });
  } catch {
    return found;
  }
  for (const file of files.filter((one) => one.endsWith(".md")))
    for (const part of readFileSync(join(dir, file), "utf-8").split(
      /^(?=## )/m,
    )) {
      const name = /^## .*\{#([\w-]+)\}/.exec(part)?.[1];
      if (name)
        found.set(
          name,
          createHash("sha256").update(part.trim()).digest("hex").slice(0, 12),
        );
    }
  return found;
}
