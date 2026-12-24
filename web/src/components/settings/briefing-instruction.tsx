"use client";

import { useId, useRef, useState, type ReactNode } from "react";
import { describeFailure } from "@/components/error-message";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { Textarea } from "@/components/ui/textarea";
import {
  saveBriefingConnectorInstruction,
  saveBriefingInstruction,
  type BriefingSetting,
} from "@/lib/briefing";

/** 전체 지침의 저장 한도다. 서버의 `Task.INSTRUCTION_MAX` 와 같다(설계 DECISION12). */
export const BRIEFING_INSTRUCTION_MAX = 8_000;
/** 서비스 지침 하나의 저장 한도다. 서버의 `BriefingItems` 한도와 같다(설계 DECISION12). */
export const BRIEFING_CONNECTOR_INSTRUCTION_MAX = 2_000;

/** 남은 글자 수는 한도에 닿을 때만 보인다(설계 "저장"). 이 비율을 넘으면 닿은 것으로 본다. */
const NEAR_LIMIT = 0.9;

const SAVE_FAILED = "지침을 저장하지 못했어요. 잠시 뒤 다시 시도해 주세요.";

const INSTRUCTION_FAILURES: Record<string, string> = {
  INTERNAL_ERROR: SAVE_FAILED,
  VALIDATION_FAILED: "지침이 너무 길어요. 줄여서 다시 저장해 주세요.",
  BRIEFING_ITEMS_UNREADABLE:
    "저장된 서비스 지침을 읽지 못해 저장하지 못했어요. 잠시 뒤 다시 시도해 주세요.",
  CONNECTOR_NOT_FOUND:
    "연결이 끊긴 서비스예요. 화면을 다시 열어 확인해 주세요.",
};

/** 서버는 앞뒤 빈칸을 뺀 길이로 한도를 잰다. 화면도 같은 길이로 센다. */
export function lengthOf(text: string): number {
  return text.trim().length;
}

export function LengthHint({ text, max }: { text: string; max: number }) {
  const length = lengthOf(text);
  if (length > max) {
    return (
      <p role="alert" className="text-sm text-destructive">
        {max.toLocaleString("ko-KR")}자까지 저장할 수 있어요.{" "}
        {(length - max).toLocaleString("ko-KR")}자를 줄여 주세요.
      </p>
    );
  }
  if (length < max * NEAR_LIMIT) return null;
  return (
    <p className="text-sm text-muted-foreground">
      {(max - length).toLocaleString("ko-KR")}자 남았어요
    </p>
  );
}

type SaveState = {
  saving: boolean;
  saved: boolean;
  error: string | null;
};

/**
 * 지침 글 칸 하나의 입력과 저장 상태다. 저장한 글은 서버 응답에서 다시 읽는다. 앞뒤 빈칸은 서버가 뺀다.
 */
export function useInstructionDraft(
  initial: string,
  max: number,
  send: (text: string) => Promise<Response>,
  savedOf: (setting: BriefingSetting) => string | null | undefined,
  options: {
    /** 그 칸의 실패 문구다. 없으면 지침의 문구를 쓴다 */
    failures?: Record<string, string>;
    /** 꼭 써야 하는 칸이면 비운 글의 저장을 막는다(웹 서비스의 읽을 것) */
    required?: boolean;
  } = {},
) {
  const failures = options.failures ?? INSTRUCTION_FAILURES;
  const [draft, setDraft] = useState(initial);
  // 저장 응답이 오는 사이 더 쓴 글을 덮지 않으려고 지금 칸의 글을 따로 쥔다(rule-69).
  const latest = useRef(initial);
  const [saved, setSaved] = useState(initial);
  const [state, setState] = useState<SaveState>({
    saving: false,
    saved: false,
    error: null,
  });

  async function save() {
    if (state.saving || lengthOf(draft) > max) return;
    if (options.required === true && draft.trim() === "") return;
    const sent = draft;
    setState({ saving: true, saved: false, error: null });
    try {
      const response = await send(sent);
      if (!response.ok) {
        const error = await describeFailure(response, failures);
        setState({ saving: false, saved: false, error });
        return;
      }
      const next = (await response.json()) as BriefingSetting;
      const stored = savedOf(next) ?? "";
      setSaved(stored);
      const unchanged = latest.current === sent;
      if (unchanged) {
        latest.current = stored;
        setDraft(stored);
      }
      setState({ saving: false, saved: unchanged, error: null });
    } catch {
      setState({
        saving: false,
        saved: false,
        error: failures.INTERNAL_ERROR ?? SAVE_FAILED,
      });
    }
  }

  function edit(text: string) {
    latest.current = text;
    setDraft(text);
    if (state.saved) setState((current) => ({ ...current, saved: false }));
  }

  const blocked =
    state.saving ||
    lengthOf(draft) > max ||
    draft.trim() === saved.trim() ||
    (options.required === true && draft.trim() === "");
  return { draft, saved, state, edit, save, blocked };
}

export function SaveRow({
  state,
  blocked,
  onSave,
  label = "지침 저장",
  children,
}: {
  state: SaveState;
  blocked: boolean;
  onSave: () => void;
  label?: string;
  /** 저장 단추 옆에 둘 단추다(웹 서비스의 지우기) */
  children?: ReactNode;
}) {
  return (
    <>
      {state.error ? (
        <Notice variant="error" role="alert">
          {state.error}
        </Notice>
      ) : null}
      <div className="flex items-center gap-3">
        <Button
          type="button"
          size="sm"
          disabled={blocked}
          loading={state.saving}
          loadingText="저장하는 중"
          onClick={onSave}
        >
          {label}
        </Button>
        {children}
        {state.saved ? (
          <span role="status" className="text-sm text-muted-foreground">
            저장했어요
          </span>
        ) : null}
      </div>
    </>
  );
}

/**
 * 브리핑 전체 지침 칸이다(briefing-personalization 스펙 REQ1). 기본 지시는 그대로 두고 이 글을 그 뒤에 덧붙인다.
 */
export function BriefingInstructionSection({
  initial,
}: {
  initial: string | null;
}) {
  const id = useId();
  const field = useInstructionDraft(
    initial ?? "",
    BRIEFING_INSTRUCTION_MAX,
    saveBriefingInstruction,
    (setting) => setting.instruction,
  );
  return (
    <section className="mt-6 space-y-2">
      <h2 className="font-semibold">
        <Label htmlFor={id}>브리핑 전체 지침</Label>
      </h2>
      <Textarea
        id={id}
        value={field.draft}
        placeholder="예: 날씨는 빼고, 오늘 일정을 맨 앞에 둬. 다섯 줄 안으로 짧게."
        onChange={(event) => field.edit(event.target.value)}
        className="min-h-24"
      />
      <LengthHint text={field.draft} max={BRIEFING_INSTRUCTION_MAX} />
      <p className="text-sm text-muted-foreground">
        무엇을 넣고 뺄지, 순서, 길이, 말투를 적어요. 요일마다 다르게 하고 싶으면
        요일도 함께 적어요. 비워 두면 기본대로 써요.
      </p>
      <details className="text-sm">
        <summary className="touch-area cursor-pointer text-muted-foreground">
          기본으로 하는 일 보기
        </summary>
        <p className="mt-1 rounded-md bg-muted px-3 py-2 text-muted-foreground">
          켜 둔 서비스를 보고 오늘 챙길 것을 중요한 순서로 골라요. 서비스에
          쓰거나 바꾸지 않고 제안만 해요. 어제 멈춘 일은 빠뜨리지 않고 짚어요.
          지침은 이 일의 내용, 순서, 길이, 말투만 바꿔요.
        </p>
      </details>
      <SaveRow
        state={field.state}
        blocked={field.blocked}
        onSave={() => void field.save()}
      />
    </section>
  );
}

/**
 * 서비스 줄의 지침이다(briefing-personalization 스펙 REQ2). 저장한 지침이 있으면 「지침 1개」, 없으면 「지침 더하기」 로 펼친다.
 * 서비스를 꺼도 지침은 남아 보인다. 지침 칸을 풀지 못했으면(`instruction` 이 null) 쓰는 칸을 열지 않는다.
 */
export function BriefingConnectorInstruction({
  connectorId,
  title,
  instruction,
}: {
  connectorId: string;
  title: string;
  instruction: string | null;
}) {
  if (instruction === null) {
    return (
      <p className="text-sm text-muted-foreground">지침을 읽지 못했어요</p>
    );
  }
  return (
    <ConnectorInstructionEditor
      connectorId={connectorId}
      title={title}
      initial={instruction}
    />
  );
}

function ConnectorInstructionEditor({
  connectorId,
  title,
  initial,
}: {
  connectorId: string;
  title: string;
  initial: string;
}) {
  const id = useId();
  const [open, setOpen] = useState(false);
  const field = useInstructionDraft(
    initial,
    BRIEFING_CONNECTOR_INSTRUCTION_MAX,
    (text) => saveBriefingConnectorInstruction(connectorId, text),
    (setting) =>
      setting.connectors?.find((row) => row.connectorId === connectorId)
        ?.instruction,
  );
  const panelId = `${id}-panel`;
  const summary = field.saved.trim() ? "지침 1개" : "지침 더하기";
  return (
    <div className="space-y-2">
      <Button
        type="button"
        size="sm"
        variant="ghost"
        className="-ml-2"
        aria-expanded={open}
        aria-controls={panelId}
        aria-label={`${title} ${summary}`}
        onClick={() => setOpen((current) => !current)}
      >
        {summary}
      </Button>
      {open ? (
        <div id={panelId} className="space-y-2">
          <Label htmlFor={id} className="sr-only">
            {title} 지침
          </Label>
          <Textarea
            id={id}
            value={field.draft}
            placeholder="예: 미국 주식만 말해 줘."
            onChange={(event) => field.edit(event.target.value)}
          />
          <LengthHint
            text={field.draft}
            max={BRIEFING_CONNECTOR_INSTRUCTION_MAX}
          />
          <SaveRow
            state={field.state}
            blocked={field.blocked}
            onSave={() => void field.save()}
          />
        </div>
      ) : null}
    </div>
  );
}
