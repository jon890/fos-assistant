"use client";

import { useCallback, useEffect, useState } from "react";
import { describeFailure } from "@fos/shared/components/error-message.ts";
import { Label } from "@fos/shared/components/ui/label.tsx";
import { NativeSelect } from "@fos/shared/components/ui/native-select.tsx";
import { Notice } from "@fos/shared/components/ui/notice.tsx";
import { LoadFailure } from "@fos/shared/components/ui/page-state.tsx";
import {
  getGroupModelTiers,
  MODEL_TIER_LABELS,
  modelNameWithId,
  tierModelLine,
  type PersonalCategory,
} from "@fos/shared/lib/model-tiers.ts";
import {
  chooseCheckModel,
  clearCheckModel,
  fetchCheckModel,
  type CheckModel,
} from "../../lib/quality-api.ts";

/** 고를 수 있는 한 칸이다. `key` 는 `<범주>:<단계>` 다. */
type Option = {
  key: string;
  category: string;
  tier: string;
  label: string;
};

type Loaded = { model: CheckModel; options: readonly Option[] };

/** 공용 모델(비우기)의 선택 값이다. */
const SHARED = "";

/** 저장된 값이 깨졌거나 지금 고를 수 없는 값일 때 고른 채 보이는 선택 값이다. */
const UNKNOWN = "unknown";

/** 그룹이 켠 개인 구독 범주에서 모델이 있는 단계만 고를 수 있다. 선언에서 빠진 범주는 저장돼도 확인이 늘 실패해 뺀다. */
function optionsOf(categories: readonly PersonalCategory[]): Option[] {
  return categories
    .filter((category) => category.enabled && category.declared)
    .flatMap((category) =>
      category.tiers.flatMap((tier) => {
        // 관리자 화면이라 원래 모델 이름도 함께 보인다
        const line = tierModelLine({
          ...tier,
          modelLabel:
            tier.model === null
              ? null
              : modelNameWithId(tier.modelLabel, tier.model),
        });
        if (line === null) return [];
        return [
          {
            key: `${category.id}:${tier.tier}`,
            category: category.id,
            tier: tier.tier,
            label: `${category.categoryName} · ${MODEL_TIER_LABELS[tier.tier]} · ${line}`,
          },
        ];
      }),
    );
}

function keyOf(model: CheckModel): string {
  if (model.unreadable) return UNKNOWN;
  return model.category === null ? SHARED : `${model.category}:${model.tier}`;
}

async function read(): Promise<Loaded | null> {
  try {
    const [response, tiers] = await Promise.all([
      fetchCheckModel(),
      getGroupModelTiers(),
    ]);
    if (!response.ok || !tiers.ok) return null;
    return {
      model: (await response.json()) as CheckModel,
      options: optionsOf(tiers.data.personal),
    };
  } catch {
    return null;
  }
}

/** 고른 값을 저장한다. 실패하면 알릴 글을 돌려준다. */
async function save(option: Option | null): Promise<CheckModel | string> {
  try {
    const response =
      option === null
        ? await clearCheckModel()
        : await chooseCheckModel(option.category, option.tier);
    if (response.status === 400)
      return "저장하지 못했어요. 그룹에서 끈 범주이거나 그 단계에 모델이 없어요.";
    if (!response.ok) return await describeFailure(response);
    return option === null
      ? { category: null, tier: null, unreadable: false }
      : ((await response.json()) as CheckModel);
  } catch {
    return "요청을 처리하지 못했어요.";
  }
}

/**
 * 배포 뒤 확인이 돌 모델을 고르는 칸이다(docs/features/admin/agent-quality/design.md 의 「배포 뒤 확인의 모델」).
 *
 * <p>저장하는 동안 고른 값을 먼저 보이고 칸을 막는다. 실패하면 앞 값으로 되돌리고 까닭을 알린 뒤 목록을 다시 읽는다.
 * 다시 읽기가 끝날 때까지 칸을 막아, 늦게 온 응답이 그 뒤에 고른 값을 덮지 않게 한다.
 */
export function QualityCheckModel() {
  const [loaded, setLoaded] = useState<Loaded | null>(null);
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const [draft, setDraft] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    void read().then((next) => {
      if (cancelled) return;
      setFailed(next === null);
      if (next !== null) setLoaded(next);
    });
    return () => {
      cancelled = true;
    };
  }, [attempt]);

  const reload = useCallback(() => {
    setFailed(false);
    setAttempt((value) => value + 1);
  }, []);

  if (failed && loaded === null)
    return (
      <LoadFailure message="확인 모델을 불러오지 못했어요" onRetry={reload} />
    );
  // 읽은 뒤의 높이(설명 줄은 좁은 폭에서 두 줄)를 잡아 아래의 확인 목록이 덜 밀리게 한다. 경고가 뜨는 경우는 그만큼 밀린다.
  if (loaded === null)
    return (
      <div className="space-y-1">
        <Label htmlFor="quality-check-model">확인에 쓰는 모델</Label>
        <NativeSelect id="quality-check-model" className="max-w-md" disabled>
          <option>불러오는 중…</option>
        </NativeSelect>
        <p aria-hidden="true" className="min-h-10 text-sm sm:min-h-5">
          &nbsp;
        </p>
      </div>
    );

  const { model, options } = loaded;
  const savedKey = keyOf(model);
  const current = options.find((option) => option.key === savedKey) ?? null;
  const unavailable =
    !model.unreadable && model.category !== null && current === null;
  const selected = unavailable ? UNKNOWN : savedKey;

  async function choose(key: string) {
    setDraft(key);
    setError(null);
    const result = await save(
      options.find((option) => option.key === key) ?? null,
    );
    if (typeof result === "string") {
      setError(result);
      setDraft(selected);
      const next = await read();
      if (next !== null) setLoaded(next);
    } else {
      setLoaded((value) =>
        value === null ? value : { ...value, model: result },
      );
    }
    setDraft(null);
  }

  return (
    <div data-testid="quality-check-model" className="space-y-1">
      <Label htmlFor="quality-check-model">확인에 쓰는 모델</Label>
      <NativeSelect
        id="quality-check-model"
        className="max-w-md"
        value={draft ?? selected}
        disabled={draft !== null}
        onChange={(event) => void choose(event.target.value)}
      >
        {selected === UNKNOWN ? (
          <option value={UNKNOWN} disabled>
            다시 골라 주세요
          </option>
        ) : null}
        <option value={SHARED}>공용 모델로</option>
        {options.map((option) => (
          <option key={option.key} value={option.key}>
            {option.label}
          </option>
        ))}
      </NativeSelect>
      <p className="min-h-10 text-sm break-all text-muted-foreground sm:min-h-5">
        {current === null
          ? model.category === null && !model.unreadable
            ? "지금은 공용 모델로 확인해요."
            : null
          : `지금 고른 값: ${current.label}. 평가 사용자에게 이 구독의 토큰이 있어야 해요.`}
      </p>
      {model.unreadable ? (
        <Notice variant="error" role="alert">
          저장된 값을 읽지 못해 확인이 실패해요. 다시 고르거나 공용 모델로 바꿔
          주세요.
        </Notice>
      ) : null}
      {unavailable ? (
        <Notice variant="error" role="alert">
          지금 고른 값은 쓸 수 없는 범주이거나 단계가 비었어요. 다시 골라
          주세요.
        </Notice>
      ) : null}
      {error ? (
        <Notice variant="error" role="alert">
          {error}
        </Notice>
      ) : null}
    </div>
  );
}
