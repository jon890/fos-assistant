/**
 * 맡긴 일 카드와 하위 작업 줄의 한 줄 값이다. 뜻은 `docs/features/chat/mobile-default-chat/spec.md` 의 DECISION4 가 갖는다.
 * Node 테스트가 읽는 런타임 모듈이라 상대 import 를 쓴다(rule-59).
 */
import type { components } from "@/lib/contracts/generated/control-plane";
import type { ContractFieldsCovered } from "@/lib/contract-fields";
import {
  toolLabel,
  type ConnectorToolName,
} from "../../packages/shared/src/lib/tool-label.ts";

/**
 * 카드 한 줄의 원본이다. 맡은 에이전트의 마지막 중간 안내(`text`)가 있으면 그것이고, 없으면 마지막으로 시작한 도구다(spec
 * mobile-default-chat DECISION4).
 */
export type TaskProgress = {
  text: string | null;
  toolName: string | null;
  connector: ConnectorToolName | null;
  /** 브라우저 대기 줄의 기다리는 까닭과 앞에 선 수다(browser-lock 설계 「PR2 화면과 API」). 아니면 없다 */
  browserWait?: BrowserWait | null;
};

/**
 * 브라우저 대기 줄의 까닭이다. `HELD` 는 다른 작업이 사용자의 확인을 기다리며 브라우저를 붙잡고 있다는 뜻이고, `conversationId` 는
 * 그 작업의 대화다(browser-single-screen 스펙 REQ6). 열 수 없는 대화면 비어 온다.
 */
export type BrowserWait = {
  reason: "HUMAN" | "OTHER" | "HELD";
  ahead: number;
  conversationId: string | null;
};

const CONVERSATION_ID = /^[0-9a-fA-F-]{36}$/;

/** 카드에 보일 한 줄이다. 중간 안내면 화면이 「비서 안내」 라벨을 붙인다 */
export type TaskProgressLine = { interim: boolean; text: string };

/**
 * 카드의 한 줄이다. 중간 안내가 있으면 그 글이고, 없으면 작업 과정 블록과 같은 도구의 문구다. 진행 중이면 도는 꼴(「검색하고 있어요」), 확인
 * 필요처럼 멈춰 기다리면 끝난 꼴(「검색했어요」)이다. 둘 다 없으면 null 이다.
 */
export function taskProgressLine(
  progress: TaskProgress | null,
  running = true,
  summarizing = false,
): TaskProgressLine | null {
  if (summarizing) return { interim: false, text: "결과를 정리하고 있어요" };
  const text = progress?.text?.trim();
  if (text) return { interim: true, text };
  if (progress?.toolName)
    return {
      interim: false,
      text: toolLabel(progress.toolName, running, progress.connector),
    };
  return null;
}

/** 카드 응답의 한 줄을 계약대로 읽는다. 안내도 도구도 없으면 null 이다 */
export function safeProgress(value: unknown): TaskProgress | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const row = value as Record<string, unknown>;
  const text = typeof row.text === "string" ? row.text : null;
  const toolName = typeof row.toolName === "string" ? row.toolName : null;
  const connector =
    row.connector &&
    typeof row.connector === "object" &&
    typeof (row.connector as Record<string, unknown>).service === "string"
      ? {
          service: (row.connector as Record<string, unknown>).service as string,
          title:
            typeof (row.connector as Record<string, unknown>).title === "string"
              ? ((row.connector as Record<string, unknown>).title as string)
              : null,
        }
      : null;
  if (text === null && toolName === null) return null;
  const wait = row.browserWait as Record<string, unknown> | null | undefined;
  const browserWait =
    wait &&
    typeof wait === "object" &&
    (wait.reason === "HUMAN" ||
      wait.reason === "OTHER" ||
      wait.reason === "HELD")
      ? {
          reason: wait.reason as BrowserWait["reason"],
          ahead: typeof wait.ahead === "number" ? wait.ahead : 0,
          conversationId:
            typeof wait.conversationId === "string" &&
            CONVERSATION_ID.test(wait.conversationId)
              ? wait.conversationId
              : null,
        }
      : null;
  return browserWait
    ? { text, toolName, connector, browserWait }
    : { text, toolName, connector };
}

type S = components["schemas"];

/** 위 화면 타입이 계약의 카드 진행 줄 칸을 모두 받는지 타입 검사가 본다 */
export const TASK_PROGRESS_CONTRACT_FIELDS: [
  ContractFieldsCovered<NonNullable<S["TaskCardProgress"]>, TaskProgress>,
] = [{}];
