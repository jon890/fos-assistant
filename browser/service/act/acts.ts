// 묶음 조작(screen.act)이다. 누르기는 단계 하나짜리 조작이다.
//
// 무엇을 해도 되는지는 Control Plane 이 단계의 칸으로 정해 보낸다.
// 첫 단계 전에는 모든 대상을 대조한다. 일반 단일 클릭은 같은 문서의 대상 번호가 밀려도 찾는다.
// 계약과 판정 순서는 docs/features/browser/browser-service/design.md 의 "3단계 바꾸는 동작" 이 갖는다.

import { filledValues } from "./filled-values.ts";
import type {
  CDPSession,
  ElementHandle,
  FileChooser,
  Locator,
  Page,
} from "playwright-core";
import {
  evaluateIn,
  frameRef,
  mergeFrames,
  readFrames,
  type InnerFrame,
} from "../page/frames.ts";
import { readableAddress } from "../page/page-address.ts";
import { elementSelector, pageExpression } from "../page/page-read.ts";
import { STREAM } from "../server/protocol.ts";
import { setTimeout as pause } from "node:timers/promises";
import { allowSite, ScreenFailure, type SiteRules } from "../server/sites.ts";
import {
  locate,
  locateClick,
  locateSame,
  parseTarget,
  screenRows,
  type ScreenRow,
  type Target,
  targetRow,
  type TargetRow,
  type TargetState,
  unchanged,
} from "./targets.ts";

import {
  COPY_ID,
  type FileField,
  MAX_COPIES,
  type Unfit,
  unfit,
  type UploadFile,
} from "./upload-copies.ts";

export { readableAddress };

/** 사이트가 띄운 창 하나에 답하는 단계다. 다른 단계와 섞지 않는다. */
export interface DialogStep {
  /** 답할 창의 번호다. 읽기와 조작의 결과가 준다. */
  dialog: number;
  accept: boolean;
  /** prompt 에 넣을 글이다. */
  text?: string;
}

/** 창에 답하는 단계 하나만 든 요청이면 그 단계다. 섞였거나 모양이 다르면 null 이고, parseAct 도 이 단계를 받지 않는다. */
export function parseDialogStep(steps: unknown): DialogStep | null {
  if (!Array.isArray(steps) || steps.length !== 1) return null;
  const { action, dialog, accept, text, ...rest } = steps[0] ?? {};
  if (
    action !== "dialog" ||
    !Number.isSafeInteger(dialog) ||
    dialog < 1 ||
    typeof accept !== "boolean" ||
    Object.keys(rest).length
  )
    return null;
  if (
    text !== undefined &&
    (typeof text !== "string" || !accept || text.length > STREAM.textChars)
  )
    return null;
  return { dialog, accept, text };
}

/** 요소 하나를 다루는 기다림 상한이다. 옮기기 전 CDP 명령의 상한과 같다. */
export const STEP_TIMEOUT_MS = 10_000;
/** 남은 마감이 이보다 짧으면 단계를 시작하지 않는다. 응답을 서명해 돌려줄 시간을 남긴다. */
export const STEP_MARGIN_MS = 300;
/** 단추를 누른 뒤 파일 고르기 창이 열리기를 기다리는 상한이다. */
const CHOOSER_MS = 3_000;
const ACTIONS = ["click", "type", "select", "goto", "upload"] as const;

/**
 * 요소를 다루지 못한 까닭의 종류다. Playwright 오류 글에는 화면의 HTML 이 들어 있어서 글은 남기지 않고 이 가운데 하나만 남긴다.
 */
export function failureCause(error: unknown): string {
  const message = error instanceof Error ? error.message : "";
  if (covered(message)) return "covered";
  if (/outside of the viewport/.test(message)) return "outside_viewport";
  if (/element is not visible/.test(message)) return "not_visible";
  if (/element is not stable/.test(message)) return "unstable";
  if (/element is not enabled/.test(message)) return "disabled";
  if (/not attached|was detached/.test(message)) return "detached";
  if (error instanceof Error && error.name === "TimeoutError") return "timeout";
  return "error";
}

/**
 * 마지막 시도가 다른 요소에 가려 대상을 누르지 못하고 끝났는가. 누르기를 시작한 뒤 끝을 보지 못한 시도가 있으면 눌렸을 수 있어 아니라고 본다.
 * 열린 dialog 아래의 요소는 Playwright 가 가림 대신 inert 로 알린다.
 */
function covered(message: string): boolean {
  const blocked = Math.max(
    message.lastIndexOf("intercepts pointer events"),
    message.lastIndexOf("element is inert"),
  );
  return blocked > message.lastIndexOf("performing click action");
}

export interface ActStep {
  action: (typeof ACTIONS)[number];
  target: Target;
  text?: string;
  option?: string;
  href?: string;
  /** 올릴 사본의 번호다. upload 에만 있고, 그 단계는 요청에 혼자 온다. */
  files?: string[];
  effect?: string;
  /** 결제 확정이 보내도 되는 양식의 주소와 식별자다. */
  submit?: { url: string; form: string };
  free: boolean;
  allowHuman: boolean;
}

export interface ActRequest {
  documentUrl: string;
  document: string;
  steps: ActStep[];
}

/** 끝까지 하지 못한 까닭이다. */
export type Stopped = "changed" | "cleared" | "taken" | "failed" | "refused";
/** 덮은 요소와, 읽기 식이 그 위에서 누를 수 있다고 본 요소의 원값이다. 글은 사이트가 쓴 것이다. */
export interface Covering {
  role: string;
  name: string;
  elements: unknown[];
}
/**
 * 다른 요소에 가려 누르지 못했으면 낱말 대신 덮은 요소를 준다. 이때 대상은 눌리지 않았다. 파일 칸이 파일을 받지 않으면 그 까닭을 준다.
 */
export type Outcome =
  | "ok"
  | Exclude<Stopped, "taken" | "refused">
  | { covering: Covering }
  | { refused: Unfit };

export interface ActResult {
  done: number;
  stopped?: Stopped;
  /** stopped 가 failed 이고 다른 요소에 가려 누르지 못했을 때만 있다. 어느 단추가 닫기인지는 받는 쪽이 고른다. */
  cover?: {
    role: string;
    name: string;
    elements: Pick<TargetRow, "ref" | "kind" | "label">[];
  };
  /** stopped 가 refused 일 때만 있다. 파일을 넣지 않은 까닭이다. */
  refused?: Unfit;
  steps: { beforeUrl: string; document: string; target: TargetRow }[];
}

/** 요소 명령이다. 읽기 식의 명령 분기와 선택자 엔진이 같은 칸을 읽는다. */
export interface ElementCommand {
  ref: string;
  kind: string;
  label: string;
  free?: boolean;
  effect?: string;
  payment?: { url: string; human: boolean };
  clickKey?: string;
  requireClickKey?: boolean;
  /** 누르기 직전인가. 가려진 요소를 화면 가운데로 옮기고, 자기 이름표에 덮인 라디오와 체크 칸은 그 이름표를 집는다. */
  aim?: boolean;
  url?: string;
  /** 단계 직전에 본 문서와 켜짐 상태, 종류와 이름이 같은 요소의 수다. 요소를 다시 집을 때마다 그대로인지 본다. */
  seen: {
    document: string;
    url?: string;
    state: TargetState;
    expanded?: boolean;
    same: number;
  };
}

/** 화면을 다루는 손이다. 실제는 Playwright 이고 단위 테스트는 대역을 쓴다. */
export interface ActDriver {
  /** 읽기 식의 원값이다. 읽지 못하면 던진다. */
  read(): Promise<{ url?: unknown; document?: unknown }>;
  click(command: ElementCommand, timeout: number): Promise<Outcome>;
  /** 초점을 옮기고 있던 글을 고른다. */
  focus(command: ElementCommand, timeout: number): Promise<Outcome>;
  insert(text: string): Promise<void>;
  /** 읽기 식의 명령 분기(고르기, 문단 나눔)를 격리된 실행 공간에서 돌린다. */
  command(
    command: ElementCommand & {
      op: "select" | "paragraph" | "safe";
      text?: string;
      option?: string;
      after?: string;
    },
  ): Promise<{ ok?: boolean; cleared?: boolean; destination?: string }>;
  goto(url: string, timeout: number): Promise<void>;
  /**
   * 파일을 넣는다. 대상이 파일 칸이면 바로 넣고, 아니면 press 로 눌러 열린 고르기 창의 칸에 넣는다. 고르기 창은 화면에 뜨지 않는다.
   */
  upload(
    command: ElementCommand,
    files: UploadFile[],
    press: () => Promise<Outcome>,
    timeout: number,
  ): Promise<Outcome>;
  /** 끼운 화면의 사실로 읽은 요소의 명령을 그 화면 안의 것으로 바꾼다. 최상위 화면의 요소면 없다. */
  framed?(
    command: ElementCommand,
  ): { command: ElementCommand; frameId: string } | undefined;
  /** 요소가 든 끼워진 화면의 번호다. 합쳐 읽은 요소도 찾는다. 최상위 화면의 요소면 없다. */
  frameId?(command: ElementCommand): string | undefined;
}

function validEffect(step: ActStep, actual: unknown) {
  const effect = step.effect ?? "";
  // 파일은 비서의 일반 쓰기로만 넣는다
  if (step.action === "upload" && effect !== "write") return false;
  if (effect === "approved" || effect === "write")
    return (
      !step.free &&
      step.action !== "goto" &&
      typeof actual === "string" &&
      !actual.startsWith("purchase-") &&
      actual !== "locked"
    );
  if (effect.replace(/^checkout:/, "link:") !== actual) return false;
  switch (step.action) {
    case "goto":
      return (
        effect.startsWith("checkout:") ||
        (effect.startsWith("link:") && readableAddress(step.href ?? ""))
      );
    case "click":
      return (
        /^(search|details):/.test(effect) ||
        (step.free && effect.startsWith("expand:"))
      );
    case "type":
      return /^(query|quantity):/.test(effect);
    case "select":
      return effect.startsWith("option:");
    default:
      return false;
  }
}

const isString = (value: unknown): value is string => typeof value === "string";

/** 요청 본문의 조작 부분을 확인한다. 모양이 맞지 않으면 null 이다. */
export function parseAct(body: Record<string, unknown>): ActRequest | null {
  if (
    !isString(body.documentUrl) ||
    !isString(body.document) ||
    !Array.isArray(body.steps) ||
    body.steps.length === 0
  )
    return null;
  const steps: ActStep[] = [];
  for (const raw of body.steps) {
    const step = (raw ?? {}) as Record<string, unknown>;
    const target = parseTarget(step.target);
    const action = ACTIONS.find((each) => each === step.action);
    if (!target || !action) return null;
    for (const name of ["text", "option", "href", "effect"])
      if (step[name] !== undefined && !isString(step[name])) return null;
    const submit = step.submit as ActStep["submit"];
    if (
      submit !== undefined &&
      (!submit ||
        !isString(submit.url) ||
        !isString(submit.form) ||
        !/^[a-f0-9]{32}$/.test(submit.form))
    )
      return null;
    for (const name of ["free", "allowHuman"])
      if (step[name] !== undefined && typeof step[name] !== "boolean")
        return null;
    if (
      (action === "type" && !isString(step.text)) ||
      (action === "select" && !isString(step.option)) ||
      (action === "goto" && !isString(step.href))
    )
      return null;
    const files = action === "upload" ? step.files : undefined;
    if (
      action === "upload" &&
      (body.steps.length !== 1 ||
        !Array.isArray(files) ||
        files.length === 0 ||
        files.length > MAX_COPIES ||
        !files.every((id) => isString(id) && COPY_ID.test(id)))
    )
      return null;
    if (
      target.clickMatch &&
      (body.steps.length !== 1 ||
        action !== "click" ||
        target.kind !== "button" ||
        target.human ||
        target.state !== "" ||
        step.allowHuman === true ||
        (step.effect !== "write" &&
          !/^(expand|details):/.test(String(step.effect))))
    )
      return null;
    steps.push({
      action,
      target,
      text: step.text as string | undefined,
      option: step.option as string | undefined,
      href: step.href as string | undefined,
      ...(files ? { files: files as string[] } : {}),
      effect: step.effect as string | undefined,
      submit,
      free: step.free === true,
      allowHuman: step.allowHuman === true,
    });
  }
  return { documentUrl: body.documentUrl, document: body.document, steps };
}

async function perform(
  driver: ActDriver,
  step: ActStep,
  row: ScreenRow,
  seen: ElementCommand["seen"],
  rules: SiteRules,
  timeout: number,
  payment?: ElementCommand["payment"],
  click?: Pick<ElementCommand, "clickKey" | "requireClickKey" | "url">,
  files: UploadFile[] = [],
): Promise<Outcome> {
  const command: ElementCommand = {
    ref: row.ref,
    kind: row.kind,
    label: row.label,
    ...(step.free ? { free: true } : {}),
    ...(step.effect && step.effect !== "approved"
      ? { effect: step.effect }
      : {}),
    seen,
    ...(payment ? { payment } : {}),
    ...click,
  };
  if (
    step.effect &&
    /^(query|quantity|search|details):/.test(step.effect) &&
    (step.action === "type" || step.action === "click")
  ) {
    const result = await driver.command({
      ...command,
      op: "safe",
      text: step.text,
    });
    if (!result.ok) return "changed";
    if (result.destination) {
      if (!readableAddress(result.destination)) return "changed";
      allowSite(result.destination, rules);
      await driver.goto(result.destination, timeout);
    }
    return "ok";
  }
  switch (step.action) {
    case "click":
      return driver.click(command, timeout);
    case "upload":
      return driver.upload(
        command,
        files,
        () => driver.click(command, timeout),
        timeout,
      );
    case "select":
      return (
        await driver.command({ ...command, op: "select", option: step.option })
      ).ok === true
        ? "ok"
        : "changed";
    case "goto": {
      // 그 링크의 지금 목적지가 Control Plane 이 판정한 주소와 같을 때만 간다
      if (row.kind !== "link" || row.href !== step.href) return "changed";
      try {
        allowSite(row.href, rules);
      } catch {
        return "changed";
      }
      await driver.goto(row.href, timeout);
      return "ok";
    }
    case "type": {
      const focused = await driver.focus(command, timeout);
      if (focused !== "ok") return focused;
      const text = step.text ?? "";
      if (row.kind !== "editor" || !text.includes("\n")) {
        // 초점이 간 칸에 사람이 친 것처럼 넣는다. 사이트의 입력 처리가 값을 알아챈다
        await driver.insert(text);
        return "ok";
      }
      // 편집기의 줄바꿈은 조각 사이에 문단 나눔으로 넣는다. 키 사건을 보내지 않아 Enter 로 보내는 편집기도 보내지 않는다
      const pieces = text.split("\n");
      let after = "";
      for (const [index, piece] of pieces.entries()) {
        if (piece !== "") {
          await driver.insert(piece);
          after = piece;
        }
        if (
          index < pieces.length - 1 &&
          (await driver.command({ ...command, op: "paragraph", after })).ok !==
            true
        )
          return "cleared";
      }
      return "ok";
    }
  }
}

/**
 * 단계를 차례로 한다. 첫 단계 전에 아무것도 하지 않고 끝나는 거절은 ScreenFailure 로 던지고, 그 뒤는 한 데까지를 돌려준다.
 *
 * @param taken 멈춤을 받았는가. 단계 사이에서만 본다. 이미 시작한 단계 하나는 끝까지 갈 수 있다
 * @param remaining 남은 마감(ms)
 * @param uploads 파일을 올리는 단계가 넣을 사본
 */
export async function runAct(
  driver: ActDriver,
  request: ActRequest,
  rules: SiteRules,
  taken: () => boolean,
  remaining: () => number,
  opened: () => boolean = () => false,
  uploads: UploadFile[] = [],
): Promise<ActResult> {
  const publicUrl = (url: string) => {
    try {
      allowSite(url, { ownedSites: [] });
      return true;
    } catch {
      return false;
    }
  };
  const result: ActResult = { done: 0, steps: [] };
  // 끝까지 하지 못하면 어느 단계의 어디서 멈췄는지만 남긴다. 화면 글, 주소, 값은 남기지 않는다
  const stop = (stopped: Stopped, stage: string): ActResult => {
    console.error(
      `브라우저 조작 멈춤 step=${result.done} stage=${stage} kind=${stopped}`,
    );
    return { ...result, stopped };
  };
  for (const [index, step] of request.steps.entries()) {
    if (taken()) return stop("taken", "taken");
    if (opened()) return stop("changed", "opened");
    const timeout = Math.min(STEP_TIMEOUT_MS, remaining() - STEP_MARGIN_MS);
    if (timeout <= 0) return stop("failed", "deadline");
    let value: { url?: unknown; document?: unknown };
    try {
      value = await driver.read();
    } catch {
      // 앞 단계가 페이지를 옮기는 중이면 읽지 못한다
      if (index === 0) {
        if (step.target.clickMatch) changedClick("read");
        refusedChanged("read");
      }
      return stop("changed", "read");
    }
    const url = isString(value?.url) ? value.url : "";
    if (index === 0 && url.startsWith("chrome-error://"))
      throw new ScreenFailure("page_unreachable");
    if (
      index === 0 &&
      (url !== request.documentUrl || value.document !== request.document)
    ) {
      if (step.target.clickMatch)
        changedClick(url !== request.documentUrl ? "url" : "document");
      refusedChanged(url !== request.documentUrl ? "url" : "document");
    }
    // 첫 단계 뒤에는 같은 문서인지만 본다. 앞 단계가 문서는 두고 주소만 바꾸는 사이트(pushState, # 조각)가 있다.
    // 주소가 바뀌었으면 사이트 판정을 다시 하고, 응답의 직전 주소에는 실제로 본 주소를 넣는다
    if (value.document !== request.document) return stop("changed", "document");
    if (index > 0 && url !== request.documentUrl) {
      try {
        allowSite(url, rules);
      } catch {
        return stop("changed", "site");
      }
    }
    const rows = screenRows(value, publicUrl);
    const match = step.target.clickMatch;
    if (index === 0) {
      allowSite(url, rules);
      // 승인 지문과 같은 엄격한 비교다. 모든 단계의 대상이 그대로여야 첫 단계를 시작한다
      if (!match && !request.steps.every((each) => firstRow(rows, each)))
        refusedChanged(mismatch(rows, request.steps));
    }
    const click = match && locateClick(rows, step.target, match);
    if (typeof click === "string") changedClick(click);
    const row = click
      ? click.row
      : index === 0
        ? firstRow(rows, step)
        : locate(rows, step.target);
    // 일회 권한을 소비한 확정과 별도로 판단한 팝업 거절만 받는다. 예전 allowHuman 표시로는 열리지 않는다.
    // 확정은 결제 화면 안에서 판단이 고른 단추다. 사람 몫이면 결제 확정류만 받고 비밀 칸과 키패드는 받지 않는다
    const delegated = step.effect === "delegated";
    const confirm = step.effect === "payment-confirm";
    const payment = confirm || step.effect === "payment-dismiss";
    const paymentScreen =
      (value as { payment_screen?: unknown }).payment_screen === true;
    if (match && paymentScreen) changedClick("payment_screen");
    if (
      match &&
      (value as { authentication_required?: unknown })
        .authentication_required === true
    )
      changedClick("authentication_required");
    if (
      !row ||
      (confirm
        ? !(row.reason === "payment" || (paymentScreen && !row.human))
        : row.human) ||
      step.allowHuman ||
      (step.free && !row.free)
    ) {
      if (match) changedClick("human_only,free_click");
      return stop("changed", row ? "human_only,free_click" : "target");
    }
    result.steps.push({
      beforeUrl: url,
      document: request.document,
      target: targetRow(row),
    });
    let outcome: Outcome;
    // 읽기 식이 요소를 세는 것과 같은 원값에서 센다. 요소 수 상한 밖의 요소도 넣어야 엔진이 센 수와 같다
    const raw = (
      Array.isArray((value as { elements?: unknown }).elements)
        ? (value as { elements: unknown[] }).elements
        : []
    ) as {
      ref?: unknown;
      kind?: unknown;
      label?: unknown;
      effect?: unknown;
      delegatable?: boolean;
    }[];
    const self = raw.find((each) => each?.ref === row.ref);
    if (payment) {
      if (
        request.steps.length !== 1 ||
        step.action !== "click" ||
        step.free ||
        row.kind !== "button" ||
        !url.startsWith("https://") ||
        url !== request.documentUrl ||
        typeof self?.effect !== "string"
      )
        return stop("changed", "payment_click");
    } else if (delegated) {
      if (
        !self?.delegatable ||
        step.free ||
        step.action === "goto" ||
        step.action === "upload" ||
        url !== request.documentUrl
      )
        return stop("changed", "delegated");
    } else if (step.effect !== undefined || self?.effect !== undefined) {
      if (
        !step.effect ||
        !readableAddress(url) ||
        url !== request.documentUrl ||
        !validEffect(step, self?.effect)
      ) {
        if (match) changedClick("effect");
        return stop("changed", "effect");
      }
    }
    const place = frameRef(row.ref)?.number;
    // 이름이 같은 요소는 대상이 든 화면 안에서만 센다. 엔진도 그 화면만 본다
    const same = raw.filter(
      (each) =>
        each?.kind === self?.kind &&
        each?.label === self?.label &&
        frameRef(String(each?.ref))?.number === place,
    ).length;
    try {
      outcome = await perform(
        driver,
        step,
        row,
        {
          document: request.document,
          state: row.state,
          expanded: row.expanded,
          same,
        },
        rules,
        timeout,
        payment ? { url, human: row.human } : undefined,
        click && match
          ? { clickKey: match.key, requireClickKey: click.requireClickKey, url }
          : drifts(step) && row.clickKey
            ? // 막이 걷히며 단추가 새로 그려지는 사이 번호가 밀려도, 방금 읽은 식별 근거가 같은 단추 하나면 이어서 누른다
              { clickKey: row.clickKey, url }
            : undefined,
        uploads,
      );
    } catch {
      outcome = "failed";
    }
    if (typeof outcome === "object" && "refused" in outcome)
      return { ...stop("refused", outcome.refused), refused: outcome.refused };
    if (typeof outcome === "object") {
      const { role, name, elements } = outcome.covering;
      return {
        ...stop("failed", "covered"),
        cover: {
          role,
          name,
          // 사람 몫과 목적지를 열 수 없는 링크는 다른 요소와 같은 판정으로 뺀다
          elements: screenRows({ elements }, publicUrl)
            .filter((each) => !each.human)
            .map(({ ref, kind, label }) => ({ ref, kind, label })),
        },
      };
    }
    if (outcome !== "ok") {
      if (match && outcome === "changed")
        console.error(
          "브라우저 화면 비교 거절 stage=click_locator fields=target",
        );
      return stop(outcome, "perform");
    }
    result.done++;
  }
  return result;
}

function refusedChanged(fields: string): never {
  console.error(`브라우저 화면 비교 거절 stage=first_step fields=${fields}`);
  throw new ScreenFailure("page_changed");
}

/** 담긴 줄이 조금 달라도 받는 단계인가. 일반 쓰기의 누르기만이다. 승인 카드, 맡긴 구매, 결제의 누르기는 목록 전체가 같아야 한다. */
const drifts = (step: ActStep) =>
  step.action === "click" && step.effect === "write" && !step.allowHuman;

/**
 * 첫 단계 전에 단계의 대상을 찾는다. 승인 지문과 같은 비교를 먼저 하고, 일반 쓰기의 누르기만 번호가 밀린 같은 요소({@link locateSame})를
 * 찾는다. 읽은 뒤 화면 앞쪽의 추천 글이나 배너가 바뀌어 번호만 밀린 화면에서 누를 수 있게 한다.
 */
const firstRow = (rows: ScreenRow[], step: ActStep) =>
  unchanged(rows, step.target, drifts(step)) ??
  (drifts(step) ? locateSame(rows, step.target) : null);

/** 첫 단계 전 대조가 어디서 어긋났는지 고정 낱말로만 알린다. */
function mismatch(rows: ScreenRow[], steps: ActStep[]): string {
  const step = steps.find((each) => !firstRow(rows, each));
  if (!step) return "none";
  const row = rows.find((each) => each.ref === step.target.ref);
  if (!row) return "ref";
  if (row.kind !== step.target.kind || row.label !== step.target.label)
    return "kind,label";
  if (row.human !== step.target.human || row.state !== step.target.state)
    return "human_only,state";
  if (row.expanded !== step.target.expanded) return "expanded";
  return "same_name_rows";
}

function changedClick(fields: string): never {
  console.error(`브라우저 화면 비교 거절 stage=click_service fields=${fields}`);
  throw new ScreenFailure("page_changed");
}

/**
 * 마감이 지난 뒤에는 화면을 더 다루지 않는 손이다. 마감에 응답은 먼저 끝나지만 남은 흐름은 이어질 수 있어서,
 * 늦게 끝난 동작 뒤의 글자 넣기 같은 다음 동작을 여기서 막는다. 요소를 다루는 동작은 기다림 상한이 마감보다 짧아 스스로 끝난다.
 *
 * @param begin 화면에 무엇을 보내기 직전과 화면이 읽기에 답한 직후에 부른다. 던지면 보내지 않는다
 */
export function untilExpired(
  driver: ActDriver,
  expired: () => boolean,
  begin: () => void = () => {},
): ActDriver {
  const guard =
    <A extends unknown[], R>(work: (...args: A) => Promise<R>) =>
    async (...args: A): Promise<R> => {
      if (expired()) throw new Error("expired");
      begin();
      return work(...args);
    };
  return {
    read: async () => {
      if (expired()) throw new Error("expired");
      const value = await driver.read();
      begin();
      return value;
    },
    click: guard(driver.click),
    focus: guard(driver.focus),
    insert: guard(driver.insert),
    command: guard(driver.command),
    goto: guard(driver.goto),
    upload: guard(driver.upload),
    framed: driver.framed,
    frameId: driver.frameId,
  };
}

/** Playwright 로 화면을 다루는 손이다. 요소는 격리된 실행 공간의 선택자 엔진으로 집는다. */
export function playwrightDriver(
  page: Page,
  session: CDPSession,
  engine: string,
  purchaseAssigned = false,
  remaining: () => number = () => STEP_TIMEOUT_MS,
  signal?: AbortSignal,
  // 끼워진 화면을 합칠 때 따를 사이트 규칙이다. 읽기가 합치지 않은 탭(구매를 맡긴 탭)이면 null 을 줘 조작도 합치지 않는다
  merging: SiteRules | null = null,
  // 화면마다의 사실로 읽은 요소를 다룰 때 그 요소들이 든 화면의 번호다. 0 은 최상위 화면이다. 합칠지는 보지 않고 그 화면들만 읽는다
  numbers: number[] | null = null,
): ActDriver {
  // 마지막으로 읽은 끼워진 화면이다. 번호의 화면 부분으로 그 요소가 든 화면을 찾는다
  let frames: InnerFrame[] = [];
  // 끼운 화면을 사실로 읽을 때 함께 본 최상위 화면이다
  let top: { url?: unknown; document?: unknown } = {};
  // 끼운 화면의 요소를 다루기 직전에 최상위 화면도 그대로인지 본다. 끼운 화면에서는 바깥 주소를 볼 수 없다
  const topSame = async () => {
    const now = await evaluate(
      "({ url: location.href, document: String(performance.timeOrigin) })",
    ).catch(() => null);
    return now?.url === top.url && now?.document === top.document;
  };
  // 비서가 읽을 때 찾은 이름이다. 선택자 엔진은 읽기와 다른 공간에서 돌아 읽기가 돌려준 값을 넘긴다
  let find = "";
  // 앞 단계가 페이지를 옮기면 격리된 공간이 사라지므로 부를 때마다 새로 만든다
  async function evaluate(expression: string, inner?: InnerFrame) {
    if (inner) return evaluateIn(inner.session, inner.id, expression);
    const { frameTree } = await session.send("Page.getFrameTree");
    const { executionContextId } = await session.send(
      "Page.createIsolatedWorld",
      { frameId: frameTree.frame.id, worldName: "fos-read" },
    );
    const answer = await session.send("Runtime.evaluate", {
      expression,
      contextId: executionContextId,
      returnByValue: true,
    });
    if (answer.exceptionDetails || !answer.result.value)
      throw new ScreenFailure("page_changed");
    return filledValues.whole(answer.result.value);
  }
  // 끼워진 화면의 요소면 그 화면 안의 번호와 문서, 같은 이름의 수로 바꾼 명령이다. 그 화면이 새로 열렸으면 앞 번호를 찾지 못한다
  function placed<C extends ElementCommand>(
    command: C,
  ): { command: C; inner?: InnerFrame } | null {
    const ref = frameRef(command.ref);
    if (!ref) return { command };
    const inner = frames.find((frame) => frame.number === ref.number);
    if (!inner) return null;
    const same = inner.rows.filter(
      (row) => row.kind === command.kind && row.label === command.label,
    ).length;
    // 응답에서 checked 를 뺀 라디오는 그 화면에서 읽은 값으로 대조한다
    const read = inner.rows.find((row) => row.ref === ref.ref);
    const state =
      read?.radio && typeof read.checked === "boolean"
        ? read.checked
        : command.seen?.state;
    const { document, url } = inner;
    const place = numbers ? { document, url } : { document };
    const seen = { ...command.seen, ...place, same, state };
    // 결제 단추가 든 화면의 주소다. 승인한 주문의 최상위 주소는 runAct 와 topSame 이 따로 본다
    const payment =
      numbers && command.payment ? { ...command.payment, url } : undefined;
    return {
      command: {
        ...command,
        ref: ref.ref,
        seen,
        ...(payment ? { payment } : {}),
      },
      inner,
    };
  }
  // 주소가 같은 화면이 여럿이어도 선택자 엔진이 문서가 열린 시각까지 맞는 화면에서만 요소를 돌려준다
  async function rootOf(inner: InnerFrame | undefined, selector: string) {
    if (!inner) return page;
    for (const frame of page.frames())
      if (
        frame.url() === inner.url &&
        (await frame
          .locator(selector)
          .count()
          .catch(() => 0)) === 1
      )
        return frame;
    return null;
  }
  // 상한 안에 다루지 못했을 때 요소가 사라진 것인지 가려졌거나 멈춘 것인지 나눈다
  async function settle(
    command: ElementCommand,
    intent: "click" | "focus",
    timeout: number,
    work: (target: Locator, timeout: number) => Promise<void>,
  ): Promise<Outcome> {
    const place = placed(command);
    if (!place) return "changed";
    const { inner } = place;
    const element = { ...place.command, purchaseAssigned, intent, find };
    const selector = elementSelector(engine, element);
    const root = await rootOf(inner, selector);
    if (!root) return "changed";
    const started = Date.now();
    try {
      const target = root.locator(selector);
      if (inner && numbers) {
        // 눌리기를 기다리는 동안 바깥 화면이 바뀔 수 있어, 누를 수 있게 된 뒤에 바깥 화면을 본다
        if (intent === "click")
          await target.click({ trial: true, timeout, signal });
        if (!(await topSame())) return "changed";
      }
      await work(target, Math.max(1, timeout - (Date.now() - started)));
      return "ok";
    } catch (error) {
      const ms = Date.now() - started;
      const outcome =
        (await root
          .locator(selector)
          .count()
          .catch(() => 1)) === 0
          ? "changed"
          : "failed";
      const cause = failureCause(error);
      // 결제 묶음의 누르기는 결과를 비서에게 전하지 않아 덮은 요소를 묻지 않는다
      const op =
        intent === "click" && cause === "covered" && !command.payment
          ? "cover"
          : "locate";
      // 선택자 엔진이 요소를 돌려주지 않았다면 어느 대조에서 걸렸는지, 가려졌다면 무엇이 덮었는지 한 번 더 묻는다. 남은 마감이 있을 때만 묻는다
      const found =
        remaining() > STEP_MARGIN_MS && !signal?.aborted
          ? await evaluate(pageExpression({ ...element, op }), inner).catch(
              () => ({ why: "unread" }),
            )
          : { ok: true };
      const why = found.ok ? "" : String(found.why);
      console.error(
        `브라우저 요소 조작 실패 intent=${intent} cause=${cause}${why ? ` why=${why}` : ""} ms=${ms}`,
      );
      // 누르지 못하는 사이 번호가 밀렸어도 대상이 지금 덮여 있으면 가려진 것이다
      if (!found.cover) return outcome;
      if (inner)
        for (const row of found.cover.elements)
          row.ref = `f${inner.number}${row.ref}`;
      return { covering: found.cover };
    }
  }
  /** 칸이 받는 파일이면 넣는다. 파일 칸이 아니면 null 이다. */
  async function put(
    target: Locator | ElementHandle,
    files: UploadFile[],
    timeout: number,
  ): Promise<"ok" | { refused: Unfit } | null> {
    const read = (el: Node): FileField | null =>
      el instanceof HTMLInputElement && el.type === "file"
        ? {
            accept: el.accept,
            multiple: el.multiple,
            folder: el.webkitdirectory,
          }
        : null;
    const field = await ("elementHandle" in target
      ? target.evaluate(read, undefined, { timeout })
      : target.evaluate(read));
    if (!field) return null;
    const refused = unfit(field, files);
    if (refused) return { refused };
    await target.setInputFiles(files, { timeout });
    return "ok";
  }
  return {
    read: async () => {
      const value = await evaluate(
        pageExpression({ op: "read", acting: true, purchaseAssigned }),
      );
      if (numbers) {
        delete value.mergeable;
        top = { url: value.url, document: value.document };
        const { frameTree } = await session.send("Page.getFrameTree");
        frames = (
          await readFrames(session, frameTree, [], purchaseAssigned, numbers)
        ).inner;
        // 다른 화면에 이름이 같은 요소가 있어도 대상을 가리는 데 섞이지 않게 한다
        if (!numbers.includes(0)) {
          value.elements = [];
          value.payment_screen = frames.some(({ payment }) => payment);
        }
        for (const { number, rows } of frames)
          for (const row of rows)
            value.elements.push({ ...row, ref: `f${number}${row.ref}` });
        find = typeof value.find === "string" ? value.find : "";
        return value;
      }
      if (!merging) {
        delete value.mergeable;
        frames = [];
        find = typeof value.find === "string" ? value.find : "";
        return value;
      }
      const { frameTree } = await session.send("Page.getFrameTree");
      frames = await mergeFrames(page, session, frameTree, value, merging);
      find = typeof value.find === "string" ? value.find : "";
      return value;
    },
    click: (command, timeout) =>
      settle({ ...command, aim: true }, "click", timeout, (target, left) =>
        target.click({ timeout: left, signal }),
      ),
    focus: (command, timeout) =>
      settle(command, "focus", timeout, (target, left) =>
        target.selectText({ timeout: left, signal }),
      ),
    insert: (text) => page.keyboard.insertText(text),
    command: async (command) => {
      const place = placed(command);
      if (place?.inner && numbers && !(await topSame())) return { ok: false };
      return place
        ? evaluate(
            pageExpression({ ...place.command, purchaseAssigned, find }),
            place.inner,
          )
        : { ok: false };
    },
    framed: (command) => {
      const place = numbers ? placed(command) : null;
      return place?.inner
        ? { command: place.command, frameId: place.inner.id }
        : undefined;
    },
    frameId: (command) => placed(command)?.inner?.id,
    goto: async (url, timeout) =>
      void (await page.goto(url, { waitUntil: "commit", timeout, signal })),
    upload: async (command, files, press, timeout) => {
      let direct: "ok" | { refused: Unfit } | null = null;
      const found = await settle(
        command,
        "focus",
        timeout,
        async (target, left) => {
          direct = await put(target, files, left);
        },
      );
      if (found !== "ok") return found;
      if (direct) return direct;
      const opened = Promise.withResolvers<FileChooser>();
      const hear = (chooser: FileChooser) => opened.resolve(chooser);
      page.on("filechooser", hear);
      try {
        const pressed = await press();
        if (pressed !== "ok") return pressed;
        const chooser = await Promise.race([
          opened.promise,
          pause(Math.min(CHOOSER_MS, remaining() - STEP_MARGIN_MS), null),
        ]);
        if (!chooser) return { refused: "no_chooser" };
        return (
          (await put(
            chooser.element(),
            files,
            Math.max(1, Math.min(timeout, remaining() - STEP_MARGIN_MS)),
          )) ?? { refused: "no_chooser" }
        );
      } finally {
        page.off("filechooser", hear);
      }
    },
  };
}
