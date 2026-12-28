import type { components } from "@fos/shared/contracts/control-plane";
import { describeAdminError } from "@fos/shared/components/error-message.ts";

type Schemas = components["schemas"];

export type Instruction = Schemas["InstructionView"];
export type InstructionDetail = Schemas["InstructionDetailView"];
export type InstructionList = Schemas["InstructionListView"];
export type InstructionVersion = Schemas["InstructionVersionView"];
export type InstructionGuard = Schemas["InstructionConfirmGuard"];
export type GuardAnswer = Schemas["InstructionGuardRequest"];

export const INSTRUCTION_KEY = /^[a-z0-9]+(?:-[a-z0-9]+)*$/;

export const INSTRUCTION_KINDS: Record<Instruction["kind"], string> = {
  RUN: "실행 지침",
  TOOL: "도구 설명",
  TOOL_RESULT: "도구 결과 안내",
  JUDGE: "판단 모델 지시",
  PLUGIN: "플러그인 안내",
};

export type InstructionWrite =
  | { action: "save"; body: string; revision: number }
  | { action: "restore"; version: InstructionVersion; revision: number };

const BASE = "/api/admin/instructions";

export function fetchInstructions() {
  return fetch(BASE, { cache: "no-store" });
}

export function fetchInstruction(key: string) {
  return fetch(`${BASE}/${encodeURIComponent(key)}`, { cache: "no-store" });
}

export function writeInstruction(
  key: string,
  write: InstructionWrite,
  guards?: GuardAnswer[],
) {
  const restore = write.action === "restore";
  const body = restore
    ? { toRevision: write.version.revision }
    : { body: write.body };
  return fetch(
    `${BASE}/${encodeURIComponent(key)}${restore ? "/restore" : ""}`,
    {
      method: restore ? "POST" : "PUT",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        ...body,
        revision: write.revision,
        ...(guards && { confirmed: { guards } }),
      }),
    },
  );
}

type InstructionResult<T> =
  | { ok: true; data: T }
  | {
      ok: false;
      code: string;
      text: string;
      guards?: readonly InstructionGuard[];
    };

export async function readInstructionResult<T>(
  request: Promise<Response>,
): Promise<InstructionResult<T>> {
  try {
    const response = await request;
    if (response.ok) return { ok: true, data: (await response.json()) as T };
    const payload: Partial<Schemas["ErrorResponse"]> = await response.json();
    const code = payload.code ?? "INTERNAL_ERROR";
    return {
      ok: false,
      code,
      guards: payload.instructionConfirm?.guards,
      text:
        code === "INSTRUCTION_CONFIRM_REQUIRED"
          ? "보호 문장이 바뀌거나 빠져 저장하지 않았어요. 확인할 문장을 다시 불러오려면 저장을 다시 시도해 주세요."
          : describeAdminError(
              code,
              payload.message ?? "요청을 처리하지 못했어요.",
            ),
    };
  } catch {
    return {
      ok: false,
      code: "INTERNAL_ERROR",
      text: "요청을 처리하지 못했어요.",
    };
  }
}
