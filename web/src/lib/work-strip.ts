/**
 * 입력창 위 진행 띠의 값이다. 이 대화에서 화면 밖에 있는 진행 중이거나 확인 필요인 일 카드 하나를 한 줄로 요약한다. 규칙은
 * docs/features/agent/work-in-view/spec.md 의 REQ4, REQ5 와 DECISION7, DECISION12, DECISION20 이 갖는다.
 * Node 테스트가 읽는 런타임 모듈이라 상대 import 를 쓴다(rule-59).
 */
import { labelIdentity } from "./delegation.ts";
import {
  taskActive,
  taskCardKey,
  taskCardName,
  type TaskCard,
} from "./task-card.ts";
import { taskProgressLine } from "./task-progress.ts";
import {
  isMultiWork,
  subtaskOpen,
  workCardName,
  workIssueCounts,
  type SubtaskLine,
} from "./work-card.ts";
import { workElapsedText } from "./work-report.ts";
import { currentStep } from "./work-steps.ts";

/** 띠 한 줄의 값이다. 일 이름 뒤에 단계, 마지막 동작, 지난 시간, 나머지 수를 붙인다 */
export type WorkStrip = {
  /** 누르면 갈 카드의 열쇠다(`taskCardKey`) */
  key: string;
  /** 사람 차례인 일이다. 지난 시간 대신 「확인이 필요해요」 를 보인다 */
  needsAction: boolean;
  name: string;
  /** 「2/3 옵션 확인」 이다. 단계 보고도 둘 이상인 하위 작업도 없으면 null 이다 */
  stage: string | null;
  /** 마지막 동작 한 줄이다. 사람 차례이거나 진행 글이 없으면 null 이다 */
  last: string | null;
  /** 「4분째」 다. 사람 차례이면 null 이다 */
  elapsed: string | null;
  /** 이 일 밖에 화면 밖에 있는 진행 중이거나 확인 필요인 일 카드 수다 */
  more: number;
};

/**
 * 띠를 만든다. `offscreen` 은 머리가 화면에 보이지 않는 카드의 열쇠이고, 화면에 그려지지 않은 카드(앞 기록)도 넣는다. 띠에 들 카드가
 * 없으면 null 이다. 사람 차례인 카드가 있으면 가장 늦게 사람 차례가 된 것을, 없으면 가장 최근에 움직인 것을 보인다.
 */
export function workStrip(
  cards: readonly TaskCard[],
  offscreen: ReadonlySet<string>,
  now: number,
): WorkStrip | null {
  const shown = cards.filter(
    (card) => taskActive(card) && offscreen.has(taskCardKey(card)),
  );
  if (shown.length === 0) return null;
  const needs = shown.filter((card) => card.state === "NEEDS_ACTION");
  const pick = latest(
    needs.length > 0 ? needs : shown,
    needs.length > 0 ? needsAt : activeAt,
  );
  const needsAction = pick.state === "NEEDS_ACTION";
  return {
    key: taskCardKey(pick),
    needsAction,
    name: stripName(pick),
    stage: needsAction ? "확인이 필요해요" : stripStage(pick),
    last: needsAction ? null : stripLast(pick),
    elapsed: needsAction ? null : workElapsedText(pick.startedAt, now),
    more: shown.length - 1,
  };
}

/** 띠를 읽는 글이다. 화면에 보이는 글과 같은 순서로 이어 붙인다 */
export function workStripLabel(strip: WorkStrip): string {
  return [
    strip.name,
    strip.stage,
    strip.last,
    strip.elapsed,
    strip.more > 0 ? `외 ${strip.more}건` : null,
  ]
    .filter((part): part is string => part !== null)
    .join(", ");
}

/** 카드 머리와 같은 이름이다. 큰 작업 카드는 일 이름, 그 밖은 작업 이름이나 「○○에게 맡긴 일」 이다 */
function stripName(card: TaskCard): string {
  return isMultiWork(card)
    ? workCardName(card)
    : taskCardName(card, labelIdentity(card.agent).name);
}

/**
 * 「2/3 옵션 확인」 이다(spec DECISION12). 단계 보고가 있으면 그 칸 수가 분모이고 반영하지 않은 첫 칸이 지금 단계다. 없고 하위 작업이
 * 둘 이상이면 하위 작업 수가 분모이고, 끝난 줄 수에 1을 더한 것이 분자, 진행 중인 줄 이름이 단계 이름이다. 실패와 중단 등으로 끝난 줄도
 * 위치 셈에는 포함하되 성공했다는 뜻이 아니므로 카드와 같은 실패 등의 셈을 함께 적는다.
 */
function stripStage(card: TaskCard): string | null {
  const lines = card.subtasks;
  const stepped = openLines(lines).find((line) => line.report?.steps);
  const fields = stepped?.report?.fields ?? [];
  if (fields.length > 0) {
    const current = currentStep(fields);
    const index = current === -1 ? fields.length - 1 : current;
    return `${index + 1}/${fields.length} ${fields[index].name}`;
  }
  if (lines.length < 2) return null;
  const done = lines.filter((line) => !subtaskOpen(line)).length;
  // 앞 줄이 끝나고 다음 줄이 아직 시작 전이면 그 다음 줄 이름을 보인다. 모두 끝나 정리 중이면 줄 이름 없이 위치와 실패 등의 셈만 보인다.
  const running =
    openLines(lines)[0] ?? lines.find((line) => WAITING.has(line.state));
  const count = `${Math.min(done + 1, lines.length)}/${lines.length}`;
  const position = running ? `${count} ${running.name}` : count;
  const issues = workIssueCounts(lines);
  return issues.length > 0 ? `${position} · ${issues.join(", ")}` : position;
}

/** 차례를 기다리는 줄의 상태다 */
const WAITING: ReadonlySet<SubtaskLine["state"]> = new Set([
  "QUEUED",
  "WAITING_PREVIOUS",
  "BROWSER_WAIT",
]);

/** 지금 도는 줄이 먼저이고, 그다음 사람 손을 기다리는 줄이다 */
function openLines(lines: readonly SubtaskLine[]): SubtaskLine[] {
  return [
    ...lines.filter((line) => line.state === "RUNNING"),
    ...lines.filter((line) => line.state === "NEEDS_ACTION"),
  ];
}

/** 마지막 동작이다. 카드의 한 줄(가장 최근에 움직인 줄의 진행 글)과 같은 값이다 */
function stripLast(card: TaskCard): string | null {
  return taskProgressLine(card.progress, true, card.summarizing)?.text ?? null;
}

/** 사람 차례가 된 시각이다. 없으면 맡긴 시각이다 */
function needsAt(card: TaskCard): number {
  return time(card.movedAt) ?? time(card.startedAt) ?? 0;
}

/** 마지막으로 움직인 시각이다. 줄마다 마지막으로 도구 호출을 마친 시각 가운데 가장 늦은 것이고, 없으면 맡긴 시각이다 */
function activeAt(card: TaskCard): number {
  const steps = card.subtasks
    .map((line) => time(line.lastStepAt))
    .filter((at): at is number => at !== null);
  const started = time(card.startedAt) ?? 0;
  return Math.max(started, ...steps);
}

function latest(
  cards: readonly TaskCard[],
  at: (card: TaskCard) => number,
): TaskCard {
  return cards.reduce((best, card) => (at(card) > at(best) ? card : best));
}

function time(value: string | null): number | null {
  if (value === null) return null;
  const parsed = Date.parse(value);
  return Number.isNaN(parsed) ? null : parsed;
}
