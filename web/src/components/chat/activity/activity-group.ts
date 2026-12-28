/**
 * 작업 과정 줄을 화면에 그리기 직전에 묶는다. 서버가 보낸 항목은 바꾸지 않는다.
 *
 * <p>바로 이은 같은 도구만 한 줄로 센다. 사이에 다른 일이 있으면 줄을 나눈다.
 * 승인, 파일 저장, 맡기기 도구, 막힌 줄, 비서 안내는 한 줄로 남긴다.
 * 맡은 에이전트가 목적을 적은 줄은 목적까지 같아야 같은 일이다. 묶어도 그 목적이 글에 남는다.
 * 도우미가 둘 이상 바로 이어지면 "일 N개를 맡겼어요" 한 줄이고, 하나면 지금처럼 그 아래 도구도 보인다.
 */
import {
  HELPER_KIND,
  toolKind,
  type ActivityOutcome,
  type ActivityUse,
  type ToolKindId,
} from "../../../../packages/shared/src/lib/tool-kind.ts";
import { bareName } from "../../../../packages/shared/src/lib/tool-label.ts";
import {
  activityLabel,
  shownToolName,
  type ActivityItem,
} from "./activity-state.ts";

/** 한 줄로 남기는 도구다. 사람이 그 문장 자체를 봐야 한다. */
const SINGLE_TOOLS = new Set([
  "approval_resume",
  "content_draft_save",
  "write_file",
  "artifact_write",
  "file_space_put",
  "file_space_send",
  "browser_file_save",
  "browser_file_upload",
  "agent_delegate",
  "delegate_task",
]);

/** 묶음 안에서 실패로 세는 상태다. 막힌 줄은 묶음에 넣지 않는다. */
const GROUP_FAILURES = new Set(["failed", "unfinished", "result-missing"]);

/** 페이지 읽기 종류가 아니면서 페이지를 여는 브라우저 도구다. */
const PAGE_OPEN_TOOLS = new Set(["browser_page_open", "browser_tab_open"]);

const SHOWN_KINDS = 3;

const SHORT_NAMES: Partial<Record<ToolKindId, string>> = {
  search: "검색",
  page: "페이지",
  memory: "기억",
  files: "파일",
  browser: "브라우저",
  helper: "도우미",
  image: "사진",
  "image-gen": "그림",
  other: "다른 작업",
};

export type ActivityGroup = {
  type: "group";
  key: string;
  label: string;
  failure: string | null;
  /** 펼치면 보이는 줄이다. 맡긴 일 묶음은 도우미 머리만이다. */
  shown: ActivityItem[];
  /** 묶음에 든 모든 항목이다. 기억 제목과 기다림 단추를 붙일 때 쓴다. */
  items: ActivityItem[];
};

export type ActivityRow =
  | { type: "item"; key: string; item: ActivityItem }
  | ActivityGroup;

type Cluster = { head: ActivityItem; items: ActivityItem[] };

/** 이어서 그린 항목을 화면 줄로 바꾼다. */
export function groupActivityItems(items: ActivityItem[]): ActivityRow[] {
  const rows: ActivityRow[] = [];
  let index = 0;
  while (index < items.length) {
    const item = items[index]!;
    if (isDelegationHead(item)) {
      const clusters = consecutiveClusters(items, index);
      const last = clusters.at(-1)!;
      if (clusters.length >= 2) rows.push(delegationGroup(clusters));
      else for (const entry of last.items) rows.push(itemRow(entry));
      index += clusters.reduce((sum, cluster) => sum + cluster.items.length, 0);
      continue;
    }
    const key = groupKey(item);
    if (key === null) {
      rows.push(itemRow(item));
      index += 1;
      continue;
    }
    const grouped = [item];
    let next = index + 1;
    while (next < items.length && groupKey(items[next]!) === key) {
      grouped.push(items[next]!);
      next += 1;
    }
    rows.push(grouped.length === 1 ? itemRow(item) : toolGroup(grouped));
    index = next;
  }
  return rows;
}

/**
 * 도는 알약에 붙는 진행이다. 지금 줄이 속한 묶음이 둘 이상일 때만 `(2/2)` 처럼 붙인다.
 * 한 줄이면 null 이다.
 */
export function runningProgress(
  items: ActivityItem[],
  latest: ActivityItem | null,
): string | null {
  if (!latest) return null;
  for (const row of groupActivityItems(items)) {
    if (row.type !== "group" || row.shown.length < 2) continue;
    let at = row.shown.findIndex((item) => item.key === latest.key);
    if (at < 0 && latest.parent)
      at = row.shown.findIndex((item) => item.pairKey === latest.parent);
    if (at >= 0) return `(${at + 1}/${row.shown.length})`;
  }
  return null;
}

/**
 * 끝난 작업 과정의 접힌 한 줄이다.
 *
 * <p>`items` 가 null 이면 아직 실행 트리를 읽지 않은 것이다. 요약의 종류 이름만 나열하고 횟수는 적지 않는다.
 * 항목이 있으면 그 항목만 세고, 많은 것부터 셋까지 보인다. 실패와 막힘은 `N곳 실패` 로 같은 줄에 적는다.
 */
export function finishedActivityTitle(input: {
  items: ActivityItem[] | null;
  uses: ActivityUse[];
  outcome: ActivityOutcome;
  duration: string | null;
}): string {
  const kinds =
    input.items === null
      ? namesFromUses(input.uses)
      : namesFromItems(input.items);
  const failure = input.items === null ? null : headerFailure(input.items);
  const head = outcomeHead(input.outcome, input.duration, kinds.length > 0);
  const body = failure ? [...kinds, failure] : kinds;
  return body.length === 0 ? head : `${head} · ${body.join(" · ")}`;
}

function itemRow(item: ActivityItem): ActivityRow {
  return { type: "item", key: item.key, item };
}

function isDelegationHead(item: ActivityItem): boolean {
  return item.kind === "subagent" && item.parent === undefined;
}

function groupKey(item: ActivityItem): string | null {
  if (item.kind !== "tool" || item.parent !== undefined) return null;
  if (item.state === "blocked") return null;
  const name = bareName(shownToolName(item));
  if (name !== null && SINGLE_TOOLS.has(name)) return null;
  if (item.purpose) return `purpose:${name}\0${item.purpose}`;
  if (item.connector)
    return `connector:${item.connector.service}\0${item.connector.title ?? ""}`;
  return name === null ? null : `tool:${name}`;
}

function consecutiveClusters(items: ActivityItem[], start: number): Cluster[] {
  const clusters: Cluster[] = [];
  let index = start;
  while (index < items.length && isDelegationHead(items[index]!)) {
    const head = items[index]!;
    const cluster = [head];
    let next = index + 1;
    const parent = head.pairKey;
    if (parent)
      while (next < items.length && items[next]!.parent === parent) {
        cluster.push(items[next]!);
        next += 1;
      }
    clusters.push({ head, items: cluster });
    index = next;
  }
  return clusters;
}

function toolGroup(items: ActivityItem[]): ActivityGroup {
  return {
    type: "group",
    key: items[0]!.key,
    label: countedLabel(items),
    failure: failurePhrase(items),
    shown: items,
    items,
  };
}

function delegationGroup(clusters: Cluster[]): ActivityGroup {
  const heads = clusters.map((cluster) => cluster.head);
  const items = clusters.flatMap((cluster) => cluster.items);
  const failed = clusters.filter((cluster) =>
    cluster.items.some(
      (item) => GROUP_FAILURES.has(item.state) || item.state === "blocked",
    ),
  ).length;
  return {
    type: "group",
    key: heads[0]!.key,
    label:
      heads.some(isActive) || items.some(isActive)
        ? `일 ${heads.length}개를 맡고 있어요`
        : `일 ${heads.length}개를 맡겼어요`,
    failure:
      failed === 0 ? null : `${heads.length}번 중 ${failed}번은 실패했어요`,
    shown: heads,
    items,
  };
}

function countedLabel(items: ActivityItem[]): string {
  const sample = items.find(isActive) ?? items[0]!;
  const sentence = activityLabel(sample);
  const count = items.length;
  if (count <= 1) return sentence;
  if (sample.purpose) return `${sentence} ${count}번`;
  const counter = counterFor(sample);
  const matched = /^(.+?)(을|를) (.+)$/.exec(sentence);
  // 원래 명사의 조사가 아니라 개수 단어에 맞는 조사를 붙인다. 곳은 을, 개는 를, 번은 을이다.
  const objectParticle = counter === "개" ? "를" : "을";
  if (matched)
    return `${matched[1]} ${count}${counter}${objectParticle} ${matched[3]}`;
  if (counter === "곳") return `${count}곳을 ${sentence}`;
  return `${count}${counter} ${sentence}`;
}

function failurePhrase(items: ActivityItem[]): string | null {
  const failed = items.filter((item) => GROUP_FAILURES.has(item.state)).length;
  if (failed === 0) return null;
  const counter = counterFor(items[0]!);
  const particle = counter === "개" ? "는" : "은";
  const verb = opensPage(items[0]!) ? "못 열었어요" : "실패했어요";
  return `${items.length}${counter} 중 ${failed}${counter}${particle} ${verb}`;
}

/** 페이지를 여는 일인가. 누르기나 검색의 실패는 페이지를 열지 못한 것이 아니다. */
function opensPage(item: ActivityItem): boolean {
  if (item.kind !== "tool" || item.purpose) return false;
  const name = shownToolName(item);
  return (
    toolKind(name, item.connector).id === "page" ||
    PAGE_OPEN_TOOLS.has(bareName(name) ?? "")
  );
}

function counterFor(item: ActivityItem): "곳" | "개" | "번" {
  if (item.kind !== "tool" || item.purpose) return "번";
  const id = toolKind(shownToolName(item), item.connector).id;
  if (id === "search" || id === "page" || id === "browser") return "곳";
  if (id === "memory") return "개";
  return "번";
}

function isActive(item: ActivityItem): boolean {
  return item.state === "running" || item.state === "handed-off";
}

function outcomeHead(
  outcome: ActivityOutcome,
  duration: string | null,
  hasKinds: boolean,
): string {
  if (outcome === "stopped")
    return duration ? `${duration} 동안 하다가 멈췄어요` : "하다가 멈췄어요";
  if (outcome === "failed")
    return duration
      ? `${duration} 동안 끝까지 하지 못했어요`
      : "끝까지 하지 못했어요";
  if (duration) return `${duration} 동안 작업했어요`;
  if (!hasKinds) return "차례로 정리했어요";
  return "작업했어요";
}

function namesFromUses(uses: ActivityUse[]): string[] {
  const names: string[] = [];
  for (const use of uses) {
    const name =
      use.kind === "SUBAGENT"
        ? HELPER_KIND.name
        : toolKind(use.toolName, use.connector).name;
    if (!names.includes(name)) names.push(name);
  }
  if (names.length === 0) return [];
  const rest = names.length - SHOWN_KINDS;
  const list = names.slice(0, SHOWN_KINDS).join(" · ");
  return [rest > 0 ? `${list} 외 ${rest}` : list];
}

function namesFromItems(items: ActivityItem[]): string[] {
  const buckets = new Map<
    string,
    { name: string; count: number; order: number }
  >();
  for (const item of items) {
    const name = headerName(item);
    if (!name) continue;
    const existing = buckets.get(name);
    if (existing) existing.count += 1;
    else buckets.set(name, { name, count: 1, order: buckets.size });
  }
  return [...buckets.values()]
    .sort((left, right) => right.count - left.count || left.order - right.order)
    .slice(0, SHOWN_KINDS)
    .map((bucket) =>
      bucket.count > 1 ? `${bucket.name} ${bucket.count}` : bucket.name,
    );
}

function headerName(item: ActivityItem): string | null {
  if (item.kind === "interim") return null;
  if (item.kind === "subagent") return "도우미";
  const kind = toolKind(shownToolName(item), item.connector);
  if (kind.id === "connector") return kind.name;
  return SHORT_NAMES[kind.id] ?? kind.name;
}

function headerFailure(items: ActivityItem[]): string | null {
  const failed = items.filter(
    (item) => item.state === "failed" || item.state === "blocked",
  ).length;
  return failed === 0 ? null : `${failed}곳 실패`;
}
