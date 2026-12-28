"use client";

import { useCallback, useEffect, useState } from "react";
import { Button } from "@fos/shared/components/ui/button.tsx";
import { Label } from "@fos/shared/components/ui/label.tsx";
import { Notice } from "@fos/shared/components/ui/notice.tsx";
import { PageFrame } from "@fos/shared/components/ui/page-frame.tsx";
import {
  ListSkeleton,
  LoadFailure,
} from "@fos/shared/components/ui/page-state.tsx";
import { Textarea } from "@fos/shared/components/ui/textarea.tsx";
import { describeAdminError } from "@fos/shared/components/error-message.ts";
import { LineDiffView } from "./line-diff-view.tsx";
import { SharedInstructionDefaultChange } from "./shared-instruction-default-change.tsx";
import { SharedInstructionEval } from "./shared-instruction-eval.tsx";
import { SharedInstructionHistory } from "./shared-instruction-history.tsx";
import {
  changeSharedInstructionDefault,
  fetchSharedInstruction,
  restoreSharedInstruction,
  saveSharedInstruction,
  scopeLabel,
  sectionDescription,
  type SharedInstruction,
} from "../../lib/shared-instructions-api.ts";

export type InstructionResult<T> =
  | { ok: true; data: T }
  | { ok: false; status: number; code: string; text: string };

/** 공통 지침 요청의 결과를 읽는다. 실패는 상태 코드와 관리자 안내 문구로 바꾼다. */
export async function readInstructionResult<T>(
  request: Promise<Response>,
): Promise<InstructionResult<T>> {
  try {
    const response = await request;
    // 성공 응답의 본문을 읽지 못하면 아래 catch 로 가서 실패가 된다.
    if (response.ok) return { ok: true, data: (await response.json()) as T };
    const { code, message } = (await response.json().catch(() => ({}))) as {
      code?: string;
      message?: string;
    };
    const resolved = code ?? "INTERNAL_ERROR";
    return {
      ok: false,
      status: response.status,
      code: resolved,
      text: describeAdminError(
        resolved,
        message ?? "요청을 처리하지 못했어요.",
      ),
    };
  } catch {
    return {
      ok: false,
      status: 0,
      code: "INTERNAL_ERROR",
      text: "요청을 처리하지 못했어요.",
    };
  }
}

/** 저장 전 정규화와 같게 줄바꿈을 맞추고 끝 공백을 지운다. 바뀐 것이 없는 저장을 막는 데만 쓴다. */
function normalized(text: string): string {
  return text.replace(/\r\n?/g, "\n").trimEnd();
}

function lengthDelta(draft: string, defaultBody: string): string {
  const delta = draft.length - defaultBody.length;
  if (delta === 0) return "기본값과 같은 길이";
  const sign = delta > 0 ? "+" : "-";
  return `기본값보다 ${sign}${Math.abs(delta).toLocaleString("ko-KR")}자`;
}

type Message = { error: boolean; text: string };

/**
 * 절 하나를 읽고 다시 읽는다. 다시 읽기는 절만 바꾸고 편집 중의 글은 건드리지 않는다(rule-61).
 */
function useSection(sectionKey: string) {
  const [section, setSection] = useState<SharedInstruction | null>(null);
  const [failure, setFailure] = useState<string | null>(null);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let active = true;
    void readInstructionResult<SharedInstruction>(
      fetchSharedInstruction(sectionKey),
    ).then((result) => {
      if (!active) return;
      if (result.ok) setSection(result.data);
      else setFailure(result.text);
    });
    return () => {
      active = false;
    };
  }, [sectionKey, attempt]);

  const reload = useCallback(() => {
    setFailure(null);
    setAttempt((value) => value + 1);
  }, []);

  return { section, setSection, failure, reload };
}

/**
 * 경고, 편집 영역, 글자 수, 저장과 기본값으로 되돌리기다. 경고는 저장을 막지 않는다(스펙 REQ9). 409 뒤에는 지금 저장된 글과 쓰던 글의 차이를 보인다.
 */
function BodyForm({
  section,
  draft,
  busy,
  conflict,
  onDraft,
  onSave,
  onRestoreDefault,
}: {
  section: SharedInstruction;
  draft: string;
  busy: boolean;
  conflict: boolean;
  onDraft(text: string): void;
  onSave(): void;
  onRestoreDefault(): void;
}) {
  const scopes = scopeLabel(section.scopes);
  const unchanged = normalized(draft) === section.body;
  const blank = draft.trim() === "";
  return (
    <section aria-label="본문 고치기" className="space-y-2">
      {section.warning ? (
        <Notice variant="warning" role="note" data-testid="instruction-warning">
          {section.warning}
        </Notice>
      ) : null}
      <Label htmlFor="instruction-body">본문</Label>
      <Textarea
        id="instruction-body"
        className="min-h-64 font-mono text-sm"
        value={draft}
        onChange={(event) => onDraft(event.target.value)}
      />
      <p className="text-sm tabular-nums" data-testid="instruction-length">
        {`지금 ${draft.length.toLocaleString("ko-KR")}자, ${lengthDelta(draft, section.defaultBody)}`}
      </p>
      <p className="text-xs text-muted-foreground">
        {`늘어난 글은 ${scopes}마다 입력에 매번 들어가요.`}
      </p>
      <div className="flex flex-wrap gap-x-2 gap-y-3">
        <Button
          disabled={busy || unchanged || blank}
          loading={busy}
          loadingText="저장하는 중…"
          onClick={onSave}
        >
          저장
        </Button>
        {section.state === "DEFAULT" ? null : (
          <Button variant="outline" disabled={busy} onClick={onRestoreDefault}>
            기본값으로 되돌리기
          </Button>
        )}
      </div>
      {conflict ? (
        <LineDiffView
          label="지금 저장된 글과 쓰던 글의 차이"
          before={section.body}
          after={draft}
        />
      ) : null}
    </section>
  );
}

/**
 * 관리자 「공통 지침」 의 절 화면이다. 경고, 편집, 글자 수, 이력과 비교, 되돌리기를 둔다
 * (docs/features/admin/shared-instructions/design.md 의 「화면(PR2)」). 기본값이 바뀐 절의 비교와 품질 평가 시작도 여기 둔다.
 *
 * <p>편집 중의 글은 화면 상태에 두고 다시 읽기와 409 로 덮지 않는다(rule-61). 409 를 받으면 쓰던 글을 남긴 채 절을 다시 읽어 지금 글과의 차이를
 * 보이고, 다시 읽은 `revision` 으로 다시 저장할 수 있게 한다. 저장과 되돌리기가 성공했을 때만 편집 중의 글을 새 글로 맞춘다.
 */
export function SharedInstructionEditor({
  sectionKey,
}: {
  sectionKey: string;
}) {
  const { section, setSection, failure, reload } = useSection(sectionKey);
  const [draft, setDraft] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<Message | null>(null);
  const [conflict, setConflict] = useState(false);

  // 처음 읽었을 때만 편집 영역을 채운다.
  if (section !== null && draft === null) setDraft(section.body);

  /**
   * 쓰기 요청을 보내고 결과를 반영한다. 성공하면 편집 중의 글을 새 글로 맞추되, 응답을 기다리는 사이 더 고친 글은 남긴다.
   * `keepDraft` 면 성공해도 편집 중의 글을 그대로 둔다. 글이 바뀌지 않는 「고친 글 유지」 가 쓴다(rule-61).
   */
  async function apply(
    request: Promise<Response>,
    done: string,
    keepDraft = false,
  ) {
    // 요청을 보낼 때의 글이다. 응답을 기다리는 사이 더 고쳤으면 그 글을 응답으로 덮지 않는다(rule-61).
    const sent = draft;
    setBusy(true);
    setMessage(null);
    const result = await readInstructionResult<SharedInstruction>(request);
    setBusy(false);
    if (result.ok) {
      setSection(result.data);
      if (!keepDraft)
        setDraft((current) => (current === sent ? result.data.body : current));
      setConflict(false);
      setMessage({ error: false, text: done });
      return;
    }
    setMessage({ error: true, text: result.text });
    // 409 에는 재시작 중의 SERVICE_UPDATING 도 있다. 충돌 비교는 다른 관리자의 저장일 때만 보인다.
    if (result.code === "SHARED_INSTRUCTION_CONFLICT") {
      setConflict(true);
      reload();
    }
  }

  if (failure !== null && section === null) {
    return (
      <PageFrame
        title="공통 지침"
        back={{ href: "/admin/instructions", label: "공통 지침" }}
      >
        <LoadFailure message={failure} onRetry={reload} />
      </PageFrame>
    );
  }
  if (section === null || draft === null) {
    return (
      <PageFrame
        title="공통 지침"
        titlePending
        back={{ href: "/admin/instructions", label: "공통 지침" }}
      >
        <ListSkeleton rows={4} />
      </PageFrame>
    );
  }

  return (
    <PageFrame
      title={section.title}
      description={sectionDescription(section.scopes)}
      back={{ href: "/admin/instructions", label: "공통 지침" }}
    >
      <div className="space-y-6">
        {message ? (
          <Notice
            variant={message.error ? "error" : "success"}
            role={message.error ? "alert" : "status"}
          >
            {message.text}
          </Notice>
        ) : null}
        {failure !== null ? (
          <LoadFailure message={failure} onRetry={reload} />
        ) : null}
        <SharedInstructionDefaultChange
          section={section}
          busy={busy}
          onChoose={(action) =>
            void apply(
              changeSharedInstructionDefault(
                sectionKey,
                action,
                section.revision,
              ),
              action === "ADOPT"
                ? "새 기본값으로 바꿨어요."
                : "고친 글을 그대로 써요.",
              action === "KEEP",
            )
          }
        />
        <BodyForm
          section={section}
          draft={draft}
          busy={busy}
          conflict={conflict}
          onDraft={setDraft}
          onSave={() =>
            void apply(
              saveSharedInstruction(sectionKey, draft, section.revision),
              "저장했어요. 다음 실행부터 이 글이 들어가요.",
            )
          }
          onRestoreDefault={() =>
            void apply(
              restoreSharedInstruction(sectionKey, null, section.revision),
              "기본값으로 되돌렸어요.",
            )
          }
        />
        <SharedInstructionHistory
          section={section}
          busy={busy}
          onRestore={(version) =>
            void apply(
              restoreSharedInstruction(
                sectionKey,
                version.revision,
                section.revision,
              ),
              `버전 ${version.revision} 으로 되돌렸어요.`,
            )
          }
        />
        <SharedInstructionEval qualityBundles={section.qualityBundles} />
      </div>
    </PageFrame>
  );
}
