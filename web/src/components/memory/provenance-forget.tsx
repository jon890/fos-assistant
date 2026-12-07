"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import {
  forgetByProvenance,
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

/** 지운 결과다. 되돌리면 서버에 이 번호들을 보낸다. */
type Forgotten = { ids: readonly number[]; count: number };

/**
 * 목록 위의 출처별 한꺼번에 지우기다. 지운 뒤 「n개를 지웠어요 [되돌리기]」 줄을 보인다.
 *
 * <p>대화 메시지로 확정되지 않고 24시간 안에는 되돌린다(docs/features/memory/memory-capture-rules/design.md 의
 * 「출처별 한꺼번에 지우기(PR2)」). 단추는 그 표시가 있는 줄이 있을 때만 보인다.
 */
export function ProvenanceForget({
  kinds,
  onChanged,
}: {
  /** 목록에 있는 출처 종류다. */
  kinds: readonly ForgetProvenanceKind[];
  onChanged(): Promise<void>;
}) {
  const [confirming, setConfirming] = useState<ForgetProvenanceKind | null>(
    null,
  );
  const [busy, setBusy] = useState(false);
  const [forgotten, setForgotten] = useState<Forgotten | null>(null);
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
    setForgotten({ ids: result.data.ids ?? [], count: result.data.count ?? 0 });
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
        <div className="flex flex-wrap gap-2">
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
          description="보관한 것과 문서도 함께 지워요. 24시간 안에는 이 화면에서 되돌릴 수 있어요."
          busy={busy}
          onConfirm={() => void forget(confirming)}
          onClose={() => setConfirming(null)}
        />
      ) : null}
    </section>
  );
}
