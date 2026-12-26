"use client";

import Link from "next/link";
import { useState } from "react";
import { Button } from "@fos/shared/components/ui/button.tsx";
import { Notice } from "@fos/shared/components/ui/notice.tsx";
import { QualityEvalStart } from "./quality-eval-start.tsx";
import {
  fetchEvalBundles,
  startQualityEval,
  type EvalBundle,
} from "../../lib/quality-api.ts";
import {
  startOutcome,
  type QualityEvalMessage,
} from "../../lib/quality-eval-outcome.ts";

const QUALITY_LINK = (
  <Link
    href="/admin/quality/runs"
    prefetch={false}
    className="underline underline-offset-4"
  >
    품질 화면 열기
  </Link>
);

/**
 * 절 화면의 품질 평가 시작이다(스펙 REQ13). 그 절과 짝인 묶음을 미리 고른 채 품질 화면의 「지금 돌리기」 창을 열고, 같은 평가 API 를 부른다.
 * 짝인 묶음이 없는 절은 품질 화면 링크만 둔다.
 */
export function SharedInstructionEval({
  qualityBundles,
}: {
  qualityBundles: readonly string[];
}) {
  const [bundles, setBundles] = useState<EvalBundle[] | null>(null);
  const [opened, setOpened] = useState(0);
  const [open, setOpen] = useState(false);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<QualityEvalMessage | null>(null);

  async function openStart() {
    setMessage(null);
    setBusy(true);
    try {
      const response = await fetchEvalBundles();
      if (!response.ok) throw new Error(String(response.status));
      setBundles((await response.json()) as EvalBundle[]);
      // 창은 처음 고른 묶음을 첫 마운트 때만 읽으므로 열 때마다 다시 마운트한다.
      setOpened((value) => value + 1);
      setOpen(true);
    } catch {
      setMessage({
        error: true,
        text: "평가 묶음 목록을 불러오지 못했어요. 품질 화면에서 시작해 주세요.",
      });
    } finally {
      setBusy(false);
    }
  }

  async function start(chosen: string[], tier: string | null) {
    setBusy(true);
    setMessage(
      await startOutcome(startQualityEval(chosen, tier), "품질 화면에"),
    );
    setBusy(false);
    setOpen(false);
  }

  return (
    <section aria-labelledby="instruction-eval" className="space-y-2">
      <h2 id="instruction-eval" className="text-base font-semibold">
        품질 평가
      </h2>
      {qualityBundles.length === 0 ? (
        <p className="text-sm text-muted-foreground">
          이 절과 짝인 평가 묶음이 없어요. {QUALITY_LINK}
        </p>
      ) : (
        <>
          <p className="text-sm text-muted-foreground">
            고친 글로 비서가 잘 답하는지 이 절과 짝인 평가 묶음을 돌려 봐요.
            시작하기 전에 묶음을 바꿀 수 있어요.
          </p>
          <Button
            size="sm"
            variant="outline"
            disabled={busy}
            onClick={() => void openStart()}
          >
            평가 시작
          </Button>
        </>
      )}
      {message ? (
        <Notice
          variant={message.error ? "error" : "info"}
          role={message.error ? "alert" : "status"}
        >
          {message.text} {QUALITY_LINK}
        </Notice>
      ) : null}
      {bundles !== null && open ? (
        <QualityEvalStart
          key={opened}
          open={open}
          bundles={bundles}
          initialBundles={qualityBundles}
          busy={busy}
          onOpenChange={setOpen}
          onStart={(chosen, tier) => void start(chosen, tier)}
        />
      ) : null}
    </section>
  );
}
