// 긴 화면 글을 MAX_TEXT 씩 나눠 준다(docs/features/browser/browser-service/design.md 의 "잘린 글 이어 읽기").
// 두 읽기 사이에 앞쪽 글이 길어지거나 줄면 지금 글에서 이어 자를 때 줄이 빠지거나 겹친다. 그래서 처음 읽은 글의 사본에서 이어 자른다.
// 사본은 사용자의 화면 글이라 이 프로세스의 메모리에만 두고 기록에 남기지 않는다.

import { randomBytes } from "node:crypto";
import { limits } from "./read-values.ts";

/** 다음에 읽을 위치의 모양이다. 사본의 번호와 그 안의 자리를 잇는다. */
const PLACE = /^([0-9a-f]{8})-([1-9][0-9]{0,6})$/;
/** 비서의 읽기 사이에 서버의 확인 읽기가 끼어도 남도록 두는 사본의 수다. */
const MAX_COPIES = 3;
/** 이보다 오래된 사본은 이어 주지 않는다. */
const KEEP_MS = 10 * 60_000;
/** 남은 시간이나 추천 글처럼 스스로 바뀐 것으로 보는 줄 수다. 이보다 많이 바뀌면 다른 내용으로 본다. */
const MAX_CHANGED_LINES = 10;
/** 줄 수가 이보다 많이 달라졌으면 목록이 늘거나 준 것이다. */
const MAX_LINE_GAP = 2;

export interface TextPage {
  text: string;
  text_truncated: boolean;
  /** 다음에 읽을 위치다. 이어 줄 글이 없으면 없다. */
  text_next?: string;
  /** 이어 읽으려 했지만 화면이 달라져 처음부터 준 것인가. */
  text_restarted?: true;
  url?: string;
  document?: string;
  payment_screen?: boolean;
  payment_rule?: string;
  authentication_required?: boolean;
}

interface Copy {
  id: string;
  screen: string;
  text: string;
  /** 상한 때문에 사본에도 담지 못한 글이 있는가. */
  short: boolean;
  until: number;
}

export function isTextPlace(value: unknown): value is string {
  return typeof value === "string" && PLACE.test(value);
}

/** 스스로 바뀌는 몇 줄만 다른 같은 글인가. */
function sameText(before: string, now: string): boolean {
  const counts = new Map<string, number>();
  for (const line of before.split("\n"))
    counts.set(line, (counts.get(line) ?? 0) + 1);
  let added = 0;
  for (const line of now.split("\n")) {
    const left = counts.get(line) ?? 0;
    if (left > 0) counts.set(line, left - 1);
    else added++;
  }
  let removed = 0;
  for (const left of counts.values()) removed += left;
  return (
    Math.max(added, removed) <= MAX_CHANGED_LINES &&
    Math.abs(added - removed) <= MAX_LINE_GAP
  );
}

/** 한 번에 줄 글의 끝이다. 되도록 줄 끝에서 자르고, 줄이 길면 글자 쌍을 가르지 않는 자리에서 자른다. */
function endOf(text: string, from: number): number {
  const end = from + limits.MAX_TEXT;
  if (end >= text.length) return text.length;
  const line = text.lastIndexOf("\n", end - 1) + 1;
  if (line > from + limits.MAX_TEXT / 2) return line;
  const code = text.charCodeAt(end - 1);
  return code >= 0xd800 && code <= 0xdbff ? end - 1 : end;
}

export class TextPages {
  private copies: Copy[] = [];
  private clock: () => number;
  constructor(clock: () => number) {
    this.clock = clock;
  }

  /** 방금 읽은 화면의 전체 글을 이번에 줄 부분으로 바꾼다. place 는 앞 답이 준 다음 위치다. */
  split(tabId: string, page: TextPage, place?: string): void {
    const now = this.clock();
    this.copies = this.copies.filter((copy) => copy.until > now);
    const screen = JSON.stringify([
      tabId,
      page.url,
      page.document,
      page.payment_screen,
      page.payment_rule,
      page.authentication_required,
    ]);
    const [, id, at] = (place && PLACE.exec(place)) || [];
    const kept = id && this.copies.find((copy) => copy.id === id);
    if (
      kept &&
      kept.screen === screen &&
      Number(at) < kept.text.length &&
      sameText(kept.text, page.text)
    ) {
      this.give(page, kept, Number(at));
      return;
    }
    if (place) page.text_restarted = true;
    if (page.text.length <= limits.MAX_TEXT) return;
    const copy = {
      id: randomBytes(4).toString("hex"),
      screen,
      text: page.text,
      short: page.text_truncated,
      until: now + KEEP_MS,
    };
    this.copies = [...this.copies, copy].slice(-MAX_COPIES);
    this.give(page, copy, 0);
  }

  private give(page: TextPage, copy: Copy, from: number) {
    const end = endOf(copy.text, from);
    const more = end < copy.text.length;
    page.text = copy.text.slice(from, end);
    page.text_truncated = more || copy.short;
    if (more) page.text_next = `${copy.id}-${end}`;
  }
}
