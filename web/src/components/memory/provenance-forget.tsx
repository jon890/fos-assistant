"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import {
  forgetByProvenance,
  readUndoableForgets,
  undoForgetByProvenance,
  type ForgetProvenanceKind,
} from "@/lib/memory-list-api";
import { DeleteConfirm } from "./delete-confirm";

const CHOICES: Record<ForgetProvenanceKind, { button: string; title: string }> =
  {
    EXTERNAL: {
      button: "메일이나 웹에서 기억한 것 지우기",
      title: "메일이나 웹을 읽은 대화에서 기억한 것을 모두 지울까요?",
    },
    UNATTENDED: {
      button: "사람이 묻지 않은 실행에서 기억한 것 지우기",
      title: "사람이 묻지 않은 실행에서 기억한 것을 모두 지울까요?",
    },
  };

const UNDO_EXPIRED =
  "이제는 되돌릴 수 없어요. 지운 지 하루가 지났거나 그사이 지워졌어요.";

/** 아직 되돌릴 수 있는 지운 줄이다. 되돌리면 서버에 이 번호들을 보낸다. */
export type Forgotten = { ids: readonly number[]; count: number };

/**
 * 목록 위의 출처별 한꺼번에 지우기다. 지운 뒤 「n개를 지웠어요 [되돌리기]」 줄을 보인다.
 *
 * <p>대화 메시지로 확정되지 않고 24시간 안에는 되돌린다(docs/features/memory/memory-capture-rules/design.md 의
 * 「출처별 한꺼번에 지우기(PR2)」). 단추는 그 표시가 있는 줄이 있을 때만 보인다.
 * 되돌릴 번호는 서버가 갖는다. 화면을 다시 열어도, 다른 출처를 이어서 지워도 24시간 안의 지운 줄을 모두 함께 되돌린다.
 */
export function ProvenanceForget({
  kinds,
  initialForgotten,
  onChanged,
}: {
  /** 목록에 있는 출처 종류다. */
  kinds: readonly ForgetProvenanceKind[];
  /** 화면을 열 때 서버에서 읽은, 아직 되돌릴 수 있는 지운 줄이다. 없거나 읽지 못했으면 null 이다. */
  initialForgotten: Forgotten | null;
  onChanged(): Promise<void>;
}) {
  const [confirming, setConfirming] = useState<ForgetProvenanceKind | null>(
    null,
  );
  const [busy, setBusy] = useState(false);
  const [forgotten, setForgotten] = useState<Forgotten | null>(
    initialForgotten && initialForgotten.count > 0 ? initialForgotten : null,
  );
  const [undone, setUndone] = useState(false);
  const [error, setError] = useState<string>();

  async function forget(kind: ForgetProvenanceKind) {
    setBusy(true);
    setError(undefined);
    const result = await forgetByProvenance(kind);
    setBusy(false);
    setConfirming(null);
    if (!result.ok) {
      setError(result.message);
      return;
    }
    setUndone(false);
    // 앞서 지운 줄도 함께 되돌릴 수 있게 서버의 되돌릴 목록을 다시 읽는다. 읽지 못하면 앞 번호에 이번 번호를 더한다.
    const undoable = await readUndoableForgets();
    const ids = undoable.ok
      ? (undoable.data.ids ?? [])
      : [...new Set([...(forgotten?.ids ?? []), ...(result.data.ids ?? [])])];
    setForgotten({ ids, count: ids.length });
    await onChanged();
  }

  async function undo() {
    if (forgotten === null) return;
    setBusy(true);
    setError(undefined);
    const result = await undoForgetByProvenance(forgotten.ids);
    if (!result.ok) {
      setBusy(false);
      setError(result.message);
      return;
    }
    await onChanged();
    setBusy(false);
    setForgotten(null);
    // 서버가 하나도 되돌리지 않았으면 24시간이 지났거나 그사이 확정된 것이다.
    if ((result.data.count ?? 0) === 0) {
      setError(UNDO_EXPIRED);
      return;
    }
    setUndone(true);
  }

  const shown = (["EXTERNAL", "UNATTENDED"] as const).filter((kind) =>
    kinds.includes(kind),
  );
  if (shown.length === 0 && forgotten === null && !undone && !error)
    return null;
  return (
    <section className="mb-6" aria-label="출처별로 지우기">
      {shown.length > 0 ? (
        <div className="flex flex-wrap gap-x-2 gap-y-3">
          {shown.map((kind) => (
            <Button
              key={kind}
              size="sm"
              variant="outline"
              disabled={busy}
              onClick={() => setConfirming(kind)}
            >
              {CHOICES[kind].button}
            </Button>
          ))}
        </div>
      ) : null}
      <div role="status" className="empty:hidden">
        {forgotten !== null ? (
          <Notice className="mt-3">
            <div className="flex flex-wrap items-center gap-x-3 gap-y-2">
              <span>
                {forgotten.count > 0
                  ? `${forgotten.count}개를 지웠어요`
                  : "지울 기억이 없었어요"}
              </span>
              {forgotten.count > 0 ? (
                <Button
                  size="sm"
                  variant="outline"
                  loading={busy}
                  loadingText="되돌리는 중"
                  onClick={() => void undo()}
                >
                  되돌리기
                </Button>
              ) : null}
            </div>
          </Notice>
        ) : undone ? (
          <Notice className="mt-3">되돌렸어요</Notice>
        ) : null}
      </div>
      {error ? (
        <p role="alert" className="mt-2 text-sm text-destructive">
          {error}
        </p>
      ) : null}
      {confirming ? (
        <DeleteConfirm
          title={CHOICES[confirming].title}
          description="보관한 것, 문서, 작업 지식도 함께 지워요. 24시간 안에는 이 화면에서 되돌릴 수 있어요."
          busy={busy}
          onConfirm={() => void forget(confirming)}
          onClose={() => setConfirming(null)}
        />
      ) : null}
    </section>
  );
}
