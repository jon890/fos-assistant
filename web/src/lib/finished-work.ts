import type { components } from "@/lib/contracts/generated/control-plane";
import type { ContractFieldsCovered } from "@/lib/contract-fields";
import type { AgentLabel } from "./delegation.ts";
import { taskHeadText } from "./delegation.ts";
import { artifactName, conversationFileUrl } from "./artifact-name.ts";
import { executionStatusLabel } from "../../packages/shared/src/lib/execution-status.ts";

/**
 * 「할 일」 화면의 완료한 일이다. 응답 계약은 docs/features/chat/todo-screen/design.md 의 「완료한 일 응답(PR1)」, 줄을 펼친 글은 같은
 * 문서의 「펼친 내용(PR1)」 이 갖는다. 날짜 묶음과 접기는 화면이 응답의 `day` 와 `kind` 로 한다.
 *
 * <p>단위 테스트가 `node --test` 로 직접 읽으므로 그림 부품을 import 하지 않는다.
 */

export type FinishedKind = "TASK" | "FOLLOW_UP" | "APPROVAL" | "AGENT";
export type FinishedState = "DONE" | "FAILED" | "DROPPED" | "UNKNOWN";

/** 비서가 한 쓰기(`AGENT`)나 맡긴 일 안에서 승인한 일(`APPROVAL`) 한 줄이다 */
export type FinishedLine = {
  kind: FinishedKind;
  title: string | null;
  target: string | null;
  state: FinishedState;
  finishedAt: string;
};

/** 승인 묶음의 한 건이다. `label` 이 없으면 「N번째」 로 부른다 */
export type FinishedMember = {
  actionId: string;
  state: FinishedState;
  label: string | null;
};

export type FinishedDetail = {
  result: string | null;
  errorCode: string | null;
  dueAt: string | null;
  target: string | null;
  acknowledgeNotice: "CONTENT_DRAFT" | "ACTION" | null;
  /** 비서가 한 일을 부탁한 사람의 말이다. 사람이 쓴 글이 없거나 읽을 수 없으면 null 이다 */
  ask: string | null;
  lines: FinishedLine[];
  members: FinishedMember[];
};

/** 「대화에서 보기」 갈 곳이다. 실행 번호와 메시지 번호 가운데 하나만 찬다 */
export type ChatPlace = {
  conversationId: string;
  executionId: number | null;
  messageId: number | null;
  card: string | null;
};

/** 맡긴 일의 결과를 전한 답에 묶인 결과물 파일이다. 계약의 `MessageFile` 과 같다. 넣은 파일(`FILE`)의 `id` 는 「내 파일」 보관본 번호다 */
export type FinishedFile = {
  id: number;
  title: string | null;
  path: string;
  type: "HTML" | "IMAGE" | "FILE";
  deleted: boolean;
};

export type FinishedItem = {
  key: string;
  kind: FinishedKind;
  state: FinishedState;
  finishedAt: string;
  /** 서비스 시간대 날짜 `YYYY-MM-DD` */
  day: string;
  title: string | null;
  agent: AgentLabel | null;
  detail: FinishedDetail;
  chat: ChatPlace | null;
  /** 맡긴 일 줄만 차고 다른 줄은 빈 목록이다 */
  files: FinishedFile[];
};

export type FinishedWorkView = {
  today: string;
  from: string;
  /** 범위의 끝 날. 인자 없는 요청은 `today` 와 같다 */
  to: string;
  /** 범위 첫날 앞에 거슬러 볼 기록이 있는가 */
  earlier: boolean;
  items: FinishedItem[];
};

/** 한 날짜 묶음의 「비서가 한 일」 과 펼친 안의 줄을 이 수까지 보이고 나머지는 접는다. 측정 근거가 없는 임시 값이다(todo-screen 스펙 DECISION20) */
export const FOLD_LIMIT = 5;

const KIND_TEXT: Record<FinishedKind, string> = {
  TASK: "맡긴 일",
  FOLLOW_UP: "할 일",
  APPROVAL: "승인한 일",
  AGENT: "비서가 한 일",
};

const STATE_TEXT: Record<FinishedState, string> = {
  DONE: "끝남",
  FAILED: "실패",
  DROPPED: "그만둠",
  UNKNOWN: "결과 모름",
};

/** 실행 결과를 사람 말로 적은 글이다. 승인한 일과 비서가 한 쓰기 줄이 쓴다 */
const OUTCOME_TEXT: Record<FinishedState, string> = {
  DONE: "했어요",
  FAILED: "실패했어요",
  DROPPED: "그만뒀어요",
  UNKNOWN: "결과를 모르겠어요",
};

/**
 * 맡긴 일이 무슨 일이었는지 알리는 글이다. 맡길 때 저장한 이름이고, 이름이 없으면 결과 답의 첫 문장, 결과물 파일의 이름 순서로 고른다.
 * 개별 동작은 제목이 되지 않는다. 모두 없으면 null 이다(todo-screen 스펙 DECISION26).
 */
function taskName(item: FinishedItem): string | null {
  const [file] = item.files;
  return (
    item.title?.trim() ||
    item.detail.result?.trim() ||
    (file ? fileTitle(file) : null)
  );
}

/** 줄 제목이다. 맡긴 일은 무슨 일이었는지이고, 알 수 없으면 대화 카드의 머리 글과 같다 */
export function itemTitle(item: FinishedItem): string {
  if (item.kind === "TASK") return taskName(item) ?? taskHeadText(item.agent);
  return item.title ?? KIND_TEXT[item.kind];
}

/** 제목 아래의 종류 이름이다. 제목이 이미 종류를 말하면 null 이다(ui-redesign 스펙 REQ10) */
export function rowKindText(item: FinishedItem): string | null {
  const named = item.kind === "TASK" ? taskName(item) : item.title;
  return named === null ? null : KIND_TEXT[item.kind];
}

/** 할 일은 끝난 까닭을 보인다. 다른 종류는 완료 열에서 끝남을 생략한다. */
export function rowStateText(item: FinishedItem): string | null {
  if (item.kind === "FOLLOW_UP" && item.state === "DROPPED") return "하지 않음";
  return item.state === "DONE" && item.kind !== "FOLLOW_UP"
    ? null
    : STATE_TEXT[item.state];
}

/** 줄을 펼치면 더 볼 것이 있는가. 할 일과 승인한 일은 늘 결과 글이 있다 */
export function hasDetail(item: FinishedItem): boolean {
  if (item.kind === "FOLLOW_UP" || item.kind === "APPROVAL") return true;
  return (
    item.chat !== null ||
    item.files.length > 0 ||
    item.detail.lines.length > 0 ||
    resultLines(item, String).length > 0
  );
}

/** 날짜 머리다. 「오늘」, 「어제」 는 응답의 `today` 와 비교하고 기기 시계를 쓰지 않는다 */
export function dayHeading(day: string, today: string): string {
  if (day === today) return "오늘";
  const [year, month, date] = day.split("-").map(Number);
  const [todayYear, todayMonth, todayDate] = today.split("-").map(Number);
  const at = Date.UTC(year, month - 1, date);
  if (Date.UTC(todayYear, todayMonth - 1, todayDate) - at === 86_400_000)
    return "어제";
  const weekday = "일월화수목금토"[new Date(at).getUTCDay()];
  return `${month}월 ${date}일(${weekday})`;
}

export type FinishedDay = {
  day: string;
  heading: string;
  items: FinishedItem[];
};

/** 응답 순서(끝난 시각 내림차순) 그대로 날짜마다 묶는다 */
export function groupByDay(view: FinishedWorkView): FinishedDay[] {
  const days: FinishedDay[] = [];
  for (const item of view.items) {
    const last = days.at(-1);
    if (last?.day === item.day) last.items.push(item);
    else
      days.push({
        day: item.day,
        heading: dayHeading(item.day, view.today),
        items: [item],
      });
  }
  return days;
}

/**
 * 한 날짜 묶음에서 보일 줄이다. 「비서가 한 일」 이 다섯 줄을 넘으면 펼치기 전에는 처음 다섯 줄만 보이고, 다른 종류는 접지 않는다
 * (todo-screen 스펙 REQ3).
 */
export function foldAgentRows(
  items: FinishedItem[],
  open: boolean,
): { shown: FinishedItem[]; hidden: number } {
  const agents = items.filter((item) => item.kind === "AGENT").length;
  if (open || agents <= FOLD_LIMIT) return { shown: items, hidden: 0 };
  let seen = 0;
  const shown = items.filter(
    (item) => item.kind !== "AGENT" || ++seen <= FOLD_LIMIT,
  );
  return { shown, hidden: agents - FOLD_LIMIT };
}

/** 맡긴 일의 실패 까닭이다. 저장된 오류 코드의 알려진 뜻만 보이고 원인을 모르면 그렇게 알린다. */
export function failureText(errorCode: string | null): string {
  if (errorCode === "HERMES_RUN_TIMEOUT" || errorCode === "HERMES_TIMEOUT")
    return "응답을 기다리다 시간이 다 됐어요";
  if (errorCode === "HERMES_UNAVAILABLE")
    return "실행을 맡은 비서에 연결하지 못했어요";
  const label = executionStatusLabel({ status: "FAILED", errorCode }, false);
  return label === "실패" ? "끝내지 못했어요. 원인을 확인하지 못했어요" : label;
}

/**
 * 시스템이 실행하지 못한 승인의 까닭 글이다(docs/features/agent/work-tree/design.md 의 「대화의 승인 카드」). 승인한 일의 실패 줄에 응답의 까닭 코드가
 * 있을 때 쓴다
 */
const REFUSAL_TEXT: Record<string, string> = {
  policy_denied: "정책상 실행할 수 없어요",
  connection_changed: "연결이 바뀌어 실행하지 않았어요",
  hidden_args: "다 보이지 않는 내용이 있어 실행하지 않았어요",
};

/** 실행하지 못한 승인의 까닭 글이다. 모르는 코드는 「실행하지 못했어요」 다 */
export function refusalText(errorCode: string): string {
  return REFUSAL_TEXT[errorCode] ?? "실행하지 못했어요";
}

/**
 * 줄을 펼치면 위에 보일 결과 한두 줄이다(todo-screen 스펙 DECISION10). 글은 이미 카드나 답에 있던 것이다. 결과 모름 승인은 주인이 확인한 뒤에만
 * 오므라 확인 안내를 두지 않는다(work-tree 설계 「완료 열 넓히기(PR1)」). `when` 은 기한을 사람 말로 바꾼다.
 */
export function resultLines(
  item: FinishedItem,
  when: (iso: string) => string,
): string[] {
  const detail = item.detail;
  switch (item.kind) {
    case "TASK":
      if (item.state === "FAILED") return [failureText(detail.errorCode)];
      if (item.state === "DROPPED") return ["그만뒀어요"];
      // 결과 답의 첫 문장이 제목이면 같은 글을 두 번 보이지 않는다.
      return detail.result && detail.result.trim() !== itemTitle(item)
        ? [detail.result]
        : [];
    case "FOLLOW_UP":
      return [
        ...(detail.dueAt ? [`기한 ${when(detail.dueAt)}`] : []),
        item.state === "DROPPED" ? "하지 않음" : "끝남",
      ];
    case "APPROVAL":
      return [
        joined(item.title, detail.target),
        item.state === "FAILED" && detail.errorCode
          ? refusalText(detail.errorCode)
          : OUTCOME_TEXT[item.state],
      ];
    case "AGENT":
      return detail.ask ? [`부탁한 말: ${detail.ask}`] : [];
  }
}

function joined(title: string | null, target: string | null): string {
  return [title, target].filter((part) => part).join(", ");
}

/** 쓰기나 승인한 일의 이름이다. 쓰기는 「대상 · 동작」, 승인은 「제목, 대상」 이다 */
function lineHead(line: FinishedLine): string {
  return line.kind === "APPROVAL"
    ? joined(line.title, line.target)
    : [line.target, line.title].filter((part) => part).join(" · ");
}

/** 쓰기나 승인한 일 한 줄의 글이다. 이름 뒤에 결과를 붙인다 */
export function lineText(line: FinishedLine): string {
  return `${lineHead(line)} · ${OUTCOME_TEXT[line.state]}`;
}

/**
 * 줄을 펼치면 안에 보일 줄이다. 맡긴 일과 비서가 한 일은 쓰기와 승인, 승인 묶음은 건이다. 비서가 한 일은 다섯 줄 뒤로 접힐 때 실패와 결과 모름이 가려지지 않게
 * 끝나지 않은 줄을 앞에 둔다(todo-screen 스펙 DECISION25).
 */
export function innerTexts(item: FinishedItem): string[] {
  const { lines, members } = item.detail;
  if (item.kind === "TASK") return lines.map(lineText);
  if (item.kind === "AGENT")
    return [
      ...lines.filter((line) => line.state !== "DONE"),
      ...lines.filter((line) => line.state === "DONE"),
    ].map(lineText);
  return members.map(memberText);
}

/** 승인 묶음 한 건의 글이다. 대상 이름이 없으면 「N번째」 다 */
export function memberText(member: FinishedMember, index: number): string {
  return `${member.label ?? `${index + 1}번째`} · ${OUTCOME_TEXT[member.state]}`;
}

/** 결과물 파일의 이름이다. 받은 제목, 없으면 경로의 파일 이름이다 */
export function fileTitle(file: FinishedFile): string {
  return file.title?.trim() || (file.path ? artifactName(file.path) : "파일");
}

/**
 * 결과물 파일을 여는 주소다(work-tree 설계 「결과물 파일」, DECISION13). 넣은 파일은 「내 파일」 화면, 대화 결과물은 그 대화의 결과물 주소다.
 * 지운 파일과 대화를 모르는 결과물은 링크가 없어 null 이다.
 */
export function fileHref(
  file: FinishedFile,
  conversationId: string | null,
): string | null {
  if (file.deleted) return null;
  if (file.type === "FILE") return `/files?item=${file.id}`;
  if (conversationId === null || !file.path) return null;
  return conversationFileUrl(conversationId, file.path);
}

/**
 * 「대화에서 보기」 주소다. 대화 화면이 `at`(답의 실행 번호)이나 `atMessage`(질문 메시지 번호)와 `card`(카드 열쇠)를 한 번 읽고 지운다
 * (todo-screen 설계 「대화에서 보기(PR1)」).
 */
export function chatHref(place: ChatPlace): string {
  const query = new URLSearchParams();
  if (place.messageId !== null) query.set("atMessage", String(place.messageId));
  else if (place.executionId !== null)
    query.set("at", String(place.executionId));
  if (place.card !== null) query.set("card", place.card);
  const text = query.toString();
  return `/chat/${place.conversationId}${text ? `?${text}` : ""}`;
}

type S = components["schemas"];

/** 위 화면 타입이 계약의 완료한 일 칸을 모두 받는지 타입 검사가 본다 */
export const FINISHED_WORK_CONTRACT_FIELDS: [
  ContractFieldsCovered<S["FinishedWorkView"], FinishedWorkView>,
  ContractFieldsCovered<S["FinishedItem"], FinishedItem>,
  ContractFieldsCovered<S["FinishedDetail"], FinishedDetail>,
  ContractFieldsCovered<S["FinishedLine"], FinishedLine>,
  ContractFieldsCovered<S["FinishedMember"], FinishedMember>,
] = [{}, {}, {}, {}, {}];
