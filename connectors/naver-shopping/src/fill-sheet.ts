/**
 * 채우기의 층과 주문서 단계(`fill.ts` 가 부른다). 옵션·수량 맞추기와 주문서 금액 읽기다.
 * 결제 단추를 누르는 코드 경로가 없다. 주문서 탭에서는 준비 상태, 화면 분류, 최종 금액 읽기만 부른다.
 */
import { classifyPage } from "./classify.ts";
import { StepFailed, ToolError } from "./errors.ts";
import {
  BUY_NOW_ENABLED,
  CHOOSE_LAYER_RADIO,
  CHOOSE_OPTION,
  LAYER_OPTION_FORM,
  LAYER_SHAPE,
  LIST_SHAPE,
  OPEN_LAYER_OPTION,
  ORDER_SHEET_AMOUNT,
  PAGE_PROBE,
  SET_QUANTITY,
} from "./expressions.ts";
import { ORDER_SHEET } from "./fields.ts";
import { waitReady, type Page } from "./tab.ts";
import type { FillInput } from "./fill.ts";

/**
 * 채우기가 멈춘 실패. `reason` 을 주면 그 낱말이 진단 줄의 `reason` 칸에 남는다. 결과 코드는 어느 쪽이든
 * `NAVER_SHOPPING_CHECKOUT_FAILED` 다.
 */
export const failed = (reason?: string) =>
  reason === undefined
    ? new ToolError("NAVER_SHOPPING_CHECKOUT_FAILED")
    : new StepFailed(reason);

/** 식이 준 상태 낱말을 진단용 낱말로 줄인다. 정한 어휘 밖이면 `unexpected` 다. */
const stateWord = (value: unknown) =>
  typeof value === "string" && /^[a-z]{1,20}$/.test(value)
    ? value
    : "unexpected";

/** 수량 식의 답을 진단 낱말로 바꾼다. 칸 없음은 `null`, 칸이 둘 이상이면 `-1` 이다. */
const quantityReason = (value: unknown) =>
  value === null
    ? "quantity_none"
    : value === -1
      ? "quantity_multiple"
      : "quantity_mismatch";

/**
 * 목록이 접힌 답(`closed`)이 이만큼 이어지면 드롭다운을 한 번 더 연다. 펼치는 데 시간이 걸리는 목록을 바로 다시 열지 않으려는 것이다.
 * 여는 식은 이미 펼쳐진 드롭다운을 누르지 않으므로 다시 열어도 펼친 목록을 닫지 않는다.
 */
const REOPEN_AFTER_POLLS = 3;

/**
 * 층 단계가 실패했을 때 층의 모양을 진단 낱말로 준다. 누르지 않고 글을 남기지 않는다. 읽지 못하면 빈 목록이다.
 * `scope_layer`·`scope_document`, `radios_<수>`, `lists_<수>`, `role_lists_<수>`, `quantities_<수>`, `buy_now_enabled`·`buy_now_blocked`,
 * `viewport_<너비>x<높이>` 다. 드롭다운이 있으면 `list_expanded`·`list_collapsed` 와 보이는 값 수 `list_values_<수>` 를 더한다.
 * 진단 줄의 `missing` 은 10개까지다.
 */
export async function layerWords(page: Page): Promise<string[]> {
  const raw = (await page.evaluate(LAYER_SHAPE)) as Record<
    string,
    unknown
  > | null;
  if (raw === null || typeof raw !== "object") return [];
  const n = (value: unknown) =>
    typeof value === "number" && Number.isSafeInteger(value) && value >= 0
      ? String(value)
      : "unknown";
  const words = [
    raw.scoped === true ? "scope_layer" : "scope_document",
    `radios_${n(raw.radios)}`,
    `lists_${n(raw.lists)}`,
    `role_lists_${n(raw.roleLists)}`,
    `quantities_${n(raw.quantities)}`,
    raw.buyNow === true ? "buy_now_enabled" : "buy_now_blocked",
    `viewport_${n(raw.width)}x${n(raw.height)}`,
  ];
  if (!(typeof raw.lists === "number" && raw.lists > 0)) return words;
  const list = (await page.evaluate(LIST_SHAPE).catch(() => null)) as Record<
    string,
    unknown
  > | null;
  if (list === null || typeof list !== "object") return words;
  words.push(
    list.expanded === true ? "list_expanded" : "list_collapsed",
    `list_values_${n(list.values)}`,
  );
  return words;
}

/** 주문서 주소인가. 호스트와 `/ordersheet/` 경로로 가린다. */
export function isOrderSheet(href: unknown) {
  try {
    const url = new URL(typeof href === "string" ? href : "");
    return (
      url.protocol === "https:" &&
      url.hostname === ORDER_SHEET.host &&
      url.pathname.startsWith(ORDER_SHEET.pathPrefix)
    );
  } catch {
    return false;
  }
}

/**
 * 층 안에서 옵션 값을 단계마다 고르고 수량을 맞춘 뒤 다시 읽어 확인한다. 「바로구매」 가 막혀 있지 않을 때까지 기다린다.
 * 못 맞추면 「바로구매」 를 누르지 않고 실패다. 옵션 꼴은 층에 옵션 묶음(칩)이 있으면 칩, 없으면 드롭다운이다.
 */
export async function chooseInLayer(
  page: Page,
  input: FillInput,
  stepMs: number,
  waitMs: number,
) {
  const deadline = () => Date.now() + Math.min(waitMs, page.remaining());
  if (input.optionLabels.length > 0) {
    const radios = await waitOptionForm(page, stepMs, deadline());
    if (radios > 0) {
      // 묶음 수가 옵션 글 수와 다르면 어느 묶음이 어느 글인지 모른다.
      if (radios !== input.optionLabels.length)
        throw failed("radio_count_mismatch");
      for (const [index, label] of input.optionLabels.entries())
        await chooseRadio(page, index, label, stepMs, deadline());
      // 뒤 묶음을 고르며 앞 묶음이 풀리지 않았는지 누르지 않고 다시 읽는다.
      for (const [index, label] of input.optionLabels.entries())
        if (
          (await page.call(CHOOSE_LAYER_RADIO, [index, label, false])) !==
          "checked"
        )
          throw failed("radio_released");
    } else {
      for (const [index, label] of input.optionLabels.entries())
        await chooseListItem(page, index, label, stepMs, deadline());
    }
  }
  // 수량 칸이 없으면 층의 기본값 1 만 받는다.
  const matches = (value: unknown) =>
    value === input.quantity || (value === null && input.quantity === 1);
  for (const pause of [false, true]) {
    if (pause) await Bun.sleep(stepMs);
    const set = await page.call(SET_QUANTITY, [input.quantity]);
    if (!matches(set)) throw failed(quantityReason(set));
  }
  // 「바로구매」 가 막혀 있으면 고르기가 덜 된 것이다. 누르지 않는다.
  const until = deadline();
  while ((await page.evaluate(BUY_NOW_ENABLED)) !== true) {
    if (Date.now() >= until) throw failed("buy_now_blocked");
    await Bun.sleep(stepMs);
  }
}

/** 층에 옵션 묶음이나 드롭다운이 보이기를 기다리고 묶음 수를 준다. 둘 다 없으면 실패다. */
async function waitOptionForm(page: Page, stepMs: number, until: number) {
  while (true) {
    const form = (await page.evaluate(LAYER_OPTION_FORM)) as {
      radios?: unknown;
      lists?: unknown;
    } | null;
    const radios = typeof form?.radios === "number" ? form.radios : 0;
    const lists = typeof form?.lists === "number" ? form.lists : 0;
    if (radios > 0 || lists > 0) return radios;
    if (Date.now() >= until) throw failed("option_form_missing");
    await Bun.sleep(stepMs);
  }
}

/** `index` 번째 묶음에서 값 칩 하나를 한 번만 누르고, 골라졌다고 읽힐 때까지 기다린다. */
async function chooseRadio(
  page: Page,
  index: number,
  label: string,
  stepMs: number,
  until: number,
) {
  let pressed = false;
  while (true) {
    const state = await page.call(CHOOSE_LAYER_RADIO, [index, label, !pressed]);
    if (state === "checked") return;
    // 누르기 전에는 칩이 그려지기를, 누른 뒤에는 골라졌다고 읽히기를 기다린다. 그 밖의 답은 실패다.
    const waiting = pressed ? state === "unchecked" : state === "missing";
    if (state === "pressed") pressed = true;
    else if (!waiting) throw failed(`radio_${stateWord(state)}`);
    if (Date.now() >= until) throw failed(`radio_${stateWord(state)}_timeout`);
    await Bun.sleep(stepMs);
  }
}

/**
 * `index` 번째 드롭다운을 열고 값 하나를 고른다. 이미 펼쳐진 드롭다운은 여는 식이 누르지 않는다.
 * 목록이 접힌 답(`closed`)이 이어지면 한 번만 다시 연다.
 */
async function chooseListItem(
  page: Page,
  index: number,
  label: string,
  stepMs: number,
  until: number,
) {
  const open = async () => {
    if ((await page.call(OPEN_LAYER_OPTION, [index])) !== true)
      throw failed("list_open_failed");
  };
  await open();
  let closed = 0;
  let reopened = false;
  while (true) {
    const chosen = await page.call(CHOOSE_OPTION, [label]);
    if (chosen === "ok") break;
    if ((chosen !== "missing" && chosen !== "closed") || Date.now() >= until)
      throw failed(`list_${stateWord(chosen)}`);
    closed = chosen === "closed" ? closed + 1 : 0;
    if (!reopened && closed >= REOPEN_AFTER_POLLS) {
      reopened = true;
      await open();
    }
    await Bun.sleep(stepMs);
  }
  await Bun.sleep(stepMs);
}

/** 주문서 탭에서 화면 분류를 하고 두 자리의 금액이 같아질 때까지 읽는다. 사람이 해야 하는 화면이거나 읽지 못하면 `null` 이다. */
export async function readSheet(page: Page, stepMs: number, waitMs: number) {
  await waitReady(page, stepMs);
  const probe = ((await page.evaluate(PAGE_PROBE)) ?? {}) as {
    href?: unknown;
  };
  if (classifyPage(probe) !== "ok" || !isOrderSheet(probe.href)) return null;
  const until = Date.now() + Math.min(waitMs, page.remaining());
  while (true) {
    const amount = (await page.evaluate(ORDER_SHEET_AMOUNT)) as {
      total?: unknown;
      summary?: unknown;
    } | null;
    const total = amount?.total;
    if (
      typeof total === "number" &&
      Number.isSafeInteger(total) &&
      total >= 0 &&
      total < 1_000_000_000 &&
      total === amount?.summary
    )
      return total;
    if (Date.now() >= until) return null;
    await Bun.sleep(stepMs);
  }
}
