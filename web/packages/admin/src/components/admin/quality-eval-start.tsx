"use client";

import { useState } from "react";
import { Button } from "@fos/shared/components/ui/button.tsx";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@fos/shared/components/ui/dialog.tsx";
import { Label } from "@fos/shared/components/ui/label.tsx";
import { NativeSelect } from "@fos/shared/components/ui/native-select.tsx";
import {
  MODEL_TIER_LABELS,
  type ModelTierCode,
} from "@fos/shared/lib/model-tiers.ts";
import type { EvalBundle } from "../../lib/quality-api.ts";

const TIERS = Object.keys(MODEL_TIER_LABELS) as ModelTierCode[];

/**
 * 「지금 돌리기」 의 작은 창이다. 묶음을 여럿 고르고(기본 전체, `initialBundles` 가 있으면 그 묶음) 모델 단계를 고른다.
 *
 * <p>처음 고른 묶음은 첫 마운트 때만 읽는다. 다른 묶음으로 다시 열려면 부르는 쪽이 `key` 를 바꿔 다시 마운트한다.
 *
 * <p>모두 고르면 묶음을 비워 보낸다. 서버가 그 사이 더한 묶음까지 전체로 돌린다. 단계를 고르지 않으면 평가 사용자에게 걸리는 기본 단계다.
 */
export function QualityEvalStart({
  open,
  bundles,
  initialBundles,
  busy,
  onOpenChange,
  onStart,
}: {
  open: boolean;
  bundles: EvalBundle[];
  /** 처음 골라 둘 묶음 id. 없으면 모두 고른다. 목록에 없는 id 는 무시한다 */
  initialBundles?: readonly string[];
  busy: boolean;
  onOpenChange(open: boolean): void;
  onStart(bundles: string[], tier: string | null): void;
}) {
  const [chosen, setChosen] = useState<string[]>(() =>
    bundles
      .map((bundle) => bundle.id)
      .filter(
        (id) => initialBundles === undefined || initialBundles.includes(id),
      ),
  );
  const [tier, setTier] = useState("");

  function toggle(id: string, checked: boolean) {
    setChosen((current) =>
      checked ? [...current, id] : current.filter((value) => value !== id),
    );
  }

  function submit() {
    const all = bundles.every((bundle) => chosen.includes(bundle.id));
    onStart(
      all
        ? []
        : bundles
            .map((bundle) => bundle.id)
            .filter((id) => chosen.includes(id)),
      tier === "" ? null : tier,
    );
  }

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent closeLabel="창 닫기">
        <DialogHeader>
          <DialogTitle>지금 돌리기</DialogTitle>
          <DialogDescription>
            평가 사용자로 고른 묶음의 문항을 차례로 돌려요. 문항마다 몇 분씩
            걸려요.
          </DialogDescription>
        </DialogHeader>
        <fieldset>
          <legend className="text-sm font-medium">묶음</legend>
          {bundles.map((bundle) => (
            <label
              key={bundle.id}
              className="flex min-h-11 items-center gap-2 text-sm"
            >
              <input
                type="checkbox"
                className="size-4"
                checked={chosen.includes(bundle.id)}
                onChange={(event) => toggle(bundle.id, event.target.checked)}
              />
              <span className="min-w-0">
                {bundle.title}
                <span className="text-muted-foreground">{` · ${bundle.questionCount}문항, 문항마다 최대 ${bundle.timeoutMinutes}분`}</span>
              </span>
            </label>
          ))}
        </fieldset>
        <div className="space-y-1">
          <Label htmlFor="quality-eval-tier">모델 단계</Label>
          <NativeSelect
            id="quality-eval-tier"
            value={tier}
            onChange={(event) => setTier(event.target.value)}
          >
            <option value="">평가 사용자의 기본 단계</option>
            {TIERS.map((code) => (
              <option key={code} value={code}>
                {MODEL_TIER_LABELS[code]}
              </option>
            ))}
          </NativeSelect>
        </div>
        <DialogFooter>
          <Button
            disabled={busy || chosen.length === 0}
            loading={busy}
            loadingText="시작하는 중…"
            onClick={submit}
          >
            평가 시작
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
