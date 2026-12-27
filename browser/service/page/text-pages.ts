// 긴 화면 글을 MAX_TEXT 씩 나눠 준다(docs/features/browser/browser-service/design.md 의 "잘린 글 이어 읽기").
// 두 읽기 사이에 앞쪽 글이 길어지거나 줄면 지금 글에서 이어 자를 때 줄이 빠지거나 겹친다. 그래서 처음 읽은 글의 사본에서 이어 자른다.
// 비서에게 준 줄도 사본에 적어 두고, 다음 읽기에서 그 뒤로 새로 생긴 줄만 줄 수 있게 한다(같은 문서의 "새 줄만 읽기").
// 사본은 사용자의 화면 글이라 이 프로세스의 메모리에만 두고 기록에 남기지 않는다.

import { randomBytes } from "node:crypto";
import { filledValues } from "../act/filled-values.ts";
import { limits } from "./read-values.ts";
import { type AddedText, compareLines, takeAdded } from "./text-lines.ts";

/** 다음에 읽을 위치의 모양이다. 사본의 번호와 그 안의 자리를 잇는다. */
const PLACE = /^([0-9a-f]{8})-([1-9][0-9]{0,6})$/;
/** 읽기 번호의 모양이다. 사본의 번호와 같다. */
const READ_ID = /^[0-9a-f]{8}$/;
/** 비서의 읽기 사이에 서버의 확인 읽기가 끼어도 남도록 두는 사본의 수다. 짧은 글도 남기고, 맡긴 구매는 읽기 한 번에 둘을 쓴다. */
const MAX_COPIES = 8;
/** 마지막으로 쓴 지 이보다 오래된 사본은 이어 주지 않는다. */
const KEEP_MS = 10 * 60_000;
/** 남은 시간이나 추천 글처럼 스스로 바뀐 것으로 보는 줄 수다. 이보다 많이 바뀌면 다른 내용으로 본다. */
const MAX_CHANGED_LINES = 10;
/** 바뀐 줄의 글자가 전체에서 차지하는 비율이다. 이보다 크면 줄 수가 적어도 목록의 내용이 바뀐 것으로 본다. */
const MAX_CHANGED_SHARE = 0.01;
/** 나눈 자리의 앞뒤로 함께 줄 글자 수다. 구분 기호를 끼워 적은 전화번호보다 길다. */
const EDGE = 64;
/** 줄 수가 이보다 많이 달라졌으면 목록이 늘거나 준 것이다. */
const MAX_LINE_GAP = 2;

interface Row {
  ref?: string;
  kind: string;
  label: string;
  href?: string;
  toggle?: boolean;
  expanded?: string;
  /** 앞 읽기에서 이미 준 링크인가. 새 줄만 준 답에만 붙는다. */
  seen?: true;
}

export interface TextPage {
  /** 새 줄만 준 답에서는 빈 글이다. */
  text: string;
  text_truncated: boolean;
  /** 다음에 읽을 위치다. 이어 줄 글이 없으면 없다. */
  text_next?: string;
  /** 나눠 준 글 바로 앞과 뒤의 짧은 글이다. Control Plane 이 나눈 자리에 걸린 값을 찾는 데만 쓴다. */
  text_before?: string;
  text_after?: string;
  /** 이어 읽으려 했지만 화면이 달라져 처음부터 준 것인가. */
  text_restarted?: true;
  /** 이어 줬지만 처음 읽은 뒤 바뀐 줄이 있는가. */
  text_changed?: true;
  /** 읽기 번호다. 다음 읽기의 textSince 로 받으면 그 뒤로 새로 생긴 줄만 준다. */
  text_id?: string;
  /** 새로 생긴 줄이다. 새 줄만 준 답에만 있고, 없으면 빈 배열이다. */
  text_added?: AddedText[];
  /** 앞에 줬지만 지금 화면에 없는 줄이다. */
  text_gone?: string[];
  /** 새 줄만 달라고 했지만 전체를 준 까닭이다. 칸 이름 reason 의 값은 넣은 비밀번호와 같아도 가리지 않는다(filled-values.ts). */
  text_whole?: { reason: "expired" | "screen" | "changed" };
  elements?: Row[];
  url?: string;
  document?: string;
  payment_screen?: boolean;
  payment_rule?: string;
  authentication_required?: boolean;
}

interface Copy {
  id: string;
  /** 이어 읽을 때 같아야 하는 화면이다. */
  screen: string;
  /** 새 줄만 줄 때 같아야 하는 화면이다. 더보기가 주소만 바꾸는 사이트가 있어 주소를 뺀다. */
  view: string;
  text: string;
  lines: string[];
  /** 줄마다 비서에게 통째로 준 줄인가. */
  given: boolean[];
  /** 비서에게 준 링크다. */
  links: Set<string>;
  /** 상한 때문에 사본에도 담지 못한 글이 있는가. */
  short: boolean;
  until: number;
}

export function isTextPlace(value: unknown): value is string {
  return typeof value === "string" && PLACE.test(value);
}

export function isReadId(value: unknown): value is string {
  return typeof value === "string" && READ_ID.test(value);
}

/** 번호에 넣은 비밀번호와 같은 글자가 있으면 응답에서 가려져 다음 읽기에 쓰지 못한다. 그런 번호는 다시 만든다. */
function newId(): string {
  let id: string;
  do id = randomBytes(4).toString("hex");
  while (filledValues.shown(id));
  return id;
}

const withoutFragment = (url: string) => url.split("#")[0];

/**
 * 다시 주지 않아도 되는 링크들이다. 종류와 이름, 주소가 모두 같아야 같은 링크다. 주소가 없거나 같은 문서를 가리키는 링크, 켜거나 펼치는 링크는
 * 더보기 같은 단추로 쓰이고 줄이 늘면 번호가 바뀌어 늘 새로 줘야 하므로 뺀다. 끼워진 화면(번호가 f 로 시작)의 링크는 그 화면의 주소와 펼치기
 * 표시가 여기까지 오지 않아(frames.ts) 단추로 쓰는지 알 수 없으므로 모두 뺀다.
 */
function linksOf(page: TextPage): [string, Row][] {
  const here = withoutFragment(page.url ?? "");
  return (page.elements ?? []).flatMap((row): [string, Row][] =>
    row.kind === "link" &&
    row.href &&
    !row.ref?.startsWith("f") &&
    withoutFragment(row.href) !== here &&
    !row.toggle &&
    row.expanded === undefined
      ? [[JSON.stringify([row.kind, row.label, row.href]), row]]
      : [],
  );
}

/** 처음 읽은 글과 지금 글을 견준다. ticking 은 스스로 바뀌는 몇 줄만 달라 이어 줘도 된다는 뜻이다. */
function compare(before: string, now: string): "same" | "ticking" | "other" {
  if (before === now) return "same";
  const counts = new Map<string, number>();
  for (const line of before.split("\n"))
    counts.set(line, (counts.get(line) ?? 0) + 1);
  let added = 0;
  let addedSize = 0;
  for (const line of now.split("\n")) {
    const left = counts.get(line) ?? 0;
    if (left > 0) counts.set(line, left - 1);
    else {
      added++;
      addedSize += line.length;
    }
  }
  let removed = 0;
  let removedSize = 0;
  for (const [line, left] of counts) {
    removed += left;
    removedSize += left * line.length;
  }
  const ticking =
    Math.max(added, removed) <= MAX_CHANGED_LINES &&
    Math.abs(added - removed) <= MAX_LINE_GAP &&
    Math.max(addedSize, removedSize) <= before.length * MAX_CHANGED_SHARE;
  return ticking ? "ticking" : "other";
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
    const [, id, at] = (place && PLACE.exec(place)) || [];
    const kept = this.find(id);
    const copy = this.copyOf(tabId, page);
    if (kept && kept.screen === copy.screen && Number(at) < kept.text.length) {
      const compared = compare(kept.text, page.text);
      if (compared !== "other") {
        if (compared === "ticking") page.text_changed = true;
        // 맡긴 구매의 버리는 읽기도 이 길로 온다. 그 읽기에만 있던 링크를 준 것으로 세지 않게 링크는 적지 않는다
        this.give(page, kept, Number(at));
        return;
      }
    }
    if (place) page.text_restarted = true;
    this.whole(page, copy);
  }

  /** 방금 읽은 화면의 글을 id 의 읽기 뒤로 새로 생긴 줄로 바꾼다. 견줄 수 없으면 전체를 처음부터 주고 까닭을 적는다. */
  since(tabId: string, page: TextPage, id: string): void {
    const kept = this.find(id);
    const copy = this.copyOf(tabId, page);
    const whole = (reason: "expired" | "screen" | "changed") => {
      page.text_whole = { reason };
      this.whole(page, copy);
    };
    if (!kept) return whole("expired");
    // 결제와 인증 화면은 금액이나 조건을 앞 글의 기억으로 판단하지 않게 늘 전체를 준다
    if (
      kept.view !== copy.view ||
      page.payment_screen ||
      page.authentication_required
    )
      return whole("screen");
    if (copy.lines.some((line) => line.length > limits.MAX_TEXT))
      return whole("changed");
    const known = kept.lines.filter((_, at) => kept.given[at]);
    const compared = compareLines(known, copy.lines);
    if (!compared) return whole("changed");
    copy.given = compared.given;
    const { parts, more } = takeAdded(copy.lines, copy.given);
    page.text = "";
    page.text_id = copy.id;
    page.text_added = parts;
    if (compared.gone.length) page.text_gone = compared.gone;
    page.text_truncated = more || copy.short;
    const links = linksOf(page);
    for (const [key, row] of links) if (kept.links.has(key)) row.seen = true;
    copy.links = new Set([...kept.links, ...links.map(([key]) => key)]);
    this.keep(copy);
  }

  /** 그 번호의 사본이다. 쓰는 동안 끊기거나 밀려나지 않게 남기는 시간을 새로 세고 맨 뒤로 옮긴다. */
  private find(id?: string): Copy | undefined {
    const now = this.clock();
    this.copies = this.copies.filter((copy) => copy.until > now);
    const kept = this.copies.find((copy) => copy.id === id);
    if (kept) {
      kept.until = now + KEEP_MS;
      this.copies = [...this.copies.filter((copy) => copy !== kept), kept];
    }
    return kept;
  }

  private copyOf(tabId: string, page: TextPage): Copy {
    const lines = page.text.split("\n");
    return {
      id: newId(),
      screen: JSON.stringify([
        tabId,
        page.url,
        page.document,
        page.payment_screen,
        page.payment_rule,
        page.authentication_required,
      ]),
      view: JSON.stringify([
        tabId,
        page.document,
        page.payment_screen,
        page.authentication_required,
      ]),
      text: page.text,
      lines,
      given: lines.map(() => false),
      links: new Set(),
      short: page.text_truncated,
      until: this.clock() + KEEP_MS,
    };
  }

  private keep(copy: Copy) {
    this.copies = [...this.copies, copy].slice(-MAX_COPIES);
  }

  private whole(page: TextPage, copy: Copy) {
    copy.links = new Set(linksOf(page).map(([key]) => key));
    this.keep(copy);
    this.give(page, copy, 0);
  }

  private give(page: TextPage, copy: Copy, from: number) {
    const end = endOf(copy.text, from);
    const more = end < copy.text.length;
    page.text = copy.text.slice(from, end);
    page.text_truncated = more || copy.short;
    page.text_id = copy.id;
    if (more) page.text_next = `${copy.id}-${end}`;
    // 글자 쌍의 반쪽이 끝에 걸리면 대체 문자로 바꾼다
    if (from > 0)
      page.text_before = copy.text
        .slice(Math.max(0, from - EDGE), from)
        .toWellFormed();
    if (more) page.text_after = copy.text.slice(end, end + EDGE).toWellFormed();
    let start = 0;
    for (const [at, line] of copy.lines.entries()) {
      // 나눈 자리에 걸린 줄은 앞뒤를 따로 줘도 준 줄로 세지 않는다
      if (start >= from && start + line.length <= end) copy.given[at] = true;
      start += line.length + 1;
    }
  }
}
