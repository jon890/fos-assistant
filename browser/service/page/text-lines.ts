// 앞에 비서에게 준 줄과 지금 화면의 줄을 견줘 새로 생긴 줄과 사라진 줄을 찾는다(docs/features/browser/browser-service/design.md 의 "새 줄만 읽기").

import { clip } from "../act/targets.ts";
import { limits } from "./read-values.ts";

/** 사라진 줄이 이보다 많으면 다른 목록으로 본다. 빈 줄은 세지 않는다. */
const MAX_GONE_LINES = 10;
/** 사라진 줄의 글자가 앞에 준 글에서 차지하는 비율이다. */
const MAX_GONE_SHARE = 0.01;
/** 짧은 화면에서 남은 시간 한 줄만 바뀌어도 전체를 다시 주지 않게 하는 글자 수다. */
const MIN_GONE_SIZE = 200;
/** 차례를 맞출 때 건너뛰는 앞 줄의 상한이다. 줄마다 빈 줄이 끼는 화면이 있어 MAX_GONE_LINES 보다 크다. */
const MAX_SKIPS = 30;
/** 새 줄의 앞뒤에 함께 주는 줄의 수와, 그 한 줄의 글자 상한이다. */
const NEAR_LINES = 2;
const NEAR_SIZE = 100;

export interface AddedText {
  before: string;
  text: string;
  after: string;
}

const blank = (line: string) => !line.trim();

/**
 * 앞에 준 줄이 지금 줄의 어디에 차례대로 남아 있는지 찾는다. left 는 남아 있는 앞 줄, given 은 그 줄이 놓인 지금 줄이다. 늘어난 줄은 얼마든지
 * 되고, 사라진 줄이 MAX_SKIPS 를 넘으면 null 이다. 비용은 지금 줄의 수에 사라진 줄의 수를 곱한 만큼이다.
 */
function align(known: string[], now: string[]) {
  const left = known.map(() => false);
  const given = now.map(() => false);
  const pair = (one: number, other: number) => {
    left[one] = true;
    given[other] = true;
  };
  let head = 0;
  while (
    head < known.length &&
    head < now.length &&
    known[head] === now[head]
  ) {
    pair(head, head);
    head++;
  }
  let olds = known.length;
  let news = now.length;
  while (olds > head && news > head && known[olds - 1] === now[news - 1])
    pair(--olds, --news);
  olds -= head;
  news -= head;
  // reach[skips][at] 은 지금 줄 at 개를 보고 앞 줄 skips 개를 버렸을 때 맞출 수 있는 앞 줄의 가장 먼 자리다
  const reach: Int32Array[] = [];
  let skips = 0;
  for (; ; skips++) {
    if (skips > MAX_SKIPS) return null;
    const row = new Int32Array(news + 1);
    const above = reach[skips - 1];
    if (above) row[0] = Math.min(olds, above[0] + 1);
    for (let at = 1; at <= news; at++) {
      const old = row[at - 1];
      const same = old < olds && known[head + old] === now[head + at - 1];
      row[at] = Math.max(
        same ? old + 1 : old,
        above ? Math.min(olds, above[at] + 1) : 0,
      );
    }
    reach.push(row);
    if (row[news] === olds) break;
  }
  for (let old = olds, at = news; old > 0;) {
    const row = reach[skips];
    if (at > 0 && row[at - 1] === old) at--;
    else if (
      at > 0 &&
      row[at - 1] === old - 1 &&
      known[head + old - 1] === now[head + at - 1]
    )
      pair(head + --old, head + --at);
    else {
      skips--;
      old--;
    }
  }
  return { left, given };
}

/** 앞에 준 줄에서 사라진 줄과, 지금 줄마다 이미 준 줄인지다. 많이 사라졌으면 null 이다. */
export function compareLines(
  known: string[],
  now: string[],
): { gone: string[]; given: boolean[] } | null {
  // 다른 목록이 된 화면은 차례를 맞추지 않고 바로 끝낸다
  const counts = new Map<string, number>();
  for (const line of now) counts.set(line, (counts.get(line) ?? 0) + 1);
  let missing = 0;
  for (const line of known) {
    const count = counts.get(line) ?? 0;
    if (count) counts.set(line, count - 1);
    else if (!blank(line)) missing++;
  }
  if (missing > MAX_GONE_LINES) return null;
  const aligned = align(known, now);
  if (!aligned) return null;
  const gone = known.filter((line, at) => !aligned.left[at] && !blank(line));
  const size = (lines: string[]) =>
    lines.reduce((sum, line) => sum + line.length, 0);
  const allowed = Math.max(MIN_GONE_SIZE, size(known) * MAX_GONE_SHARE);
  if (gone.length > MAX_GONE_LINES || size(gone) > allowed) return null;
  return { gone, given: aligned.given };
}

/** from 에서 step 쪽으로 가장 가까운, 이미 준 줄 몇 개다. 빈 줄은 건너뛴다. */
function near(lines: string[], given: boolean[], from: number, step: 1 | -1) {
  const found: string[] = [];
  for (let at = from; given[at] && found.length < NEAR_LINES; at += step)
    if (!blank(lines[at])) found.push(clip(lines[at], NEAR_SIZE));
  return (step === 1 ? found : found.reverse()).join("\n");
}

/**
 * 아직 주지 않은 줄을 이어진 덩이마다 앞뒤 줄과 함께 MAX_TEXT 안에서 앞에서부터 꺼내고, 꺼낸 줄을 given 에 적는다. more 는 남은 줄이 있는가다.
 * MAX_TEXT 보다 긴 줄이 없어야 한다. 그래야 한 번에 적어도 한 줄을 준다.
 */
export function takeAdded(lines: string[], given: boolean[]) {
  const parts: AddedText[] = [];
  let used = 0;
  for (let at = 0; at < lines.length;) {
    if (given[at] || blank(lines[at])) {
      given[at++] = true;
      continue;
    }
    let end = at;
    while (end < lines.length && !given[end]) end++;
    const before = near(lines, given, at - 1, -1);
    const after = near(lines, given, end, 1);
    used += before.length + after.length;
    let to = at;
    for (; to < end; to++) {
      const next = used + lines[to].length + 1;
      if (next > limits.MAX_TEXT && (parts.length || to > at)) break;
      used = next;
    }
    if (to > at) {
      // 덩이를 다 주지 못했으면 바로 뒤도 아직 주지 않은 줄이라 뒤의 줄을 붙이지 않는다
      parts.push({
        before,
        text: lines.slice(at, to).join("\n"),
        after: to < end ? "" : after,
      });
      given.fill(true, at, to);
    }
    if (to < end) return { parts, more: true };
    at = to;
  }
  return { parts, more: false };
}
