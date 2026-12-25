import { NativeSelect } from "@fos/shared/components/ui/native-select.tsx";
import { Notice } from "@fos/shared/components/ui/notice.tsx";
import {
  MODEL_TIER_LABELS,
  type ModelTier,
  type ModelTierCode,
} from "@fos/shared/lib/model-tiers.ts";
import type { CategoryDraft } from "./personal-category-settings.tsx";

/** 그룹 기본 범주와 단계 한 쌍이다. `category` 가 null 이면 공용 범주고, `tier` 가 null 이면 그룹 기본을 정하지 않았다 */
export type GroupDefaultModel = {
  category: string | null;
  tier: ModelTierCode | null;
};

type Choice = { key: string; label: string; model: GroupDefaultModel };

/** 선택지의 값이다. 공용 범주는 단계 코드만이고, 개인 구독 범주는 범주 id 를 뒤에 붙인다 */
function keyOf({ category, tier }: GroupDefaultModel): string {
  if (tier === null) return "";
  return category === null ? tier : `${tier}:${category}`;
}

function choicesOf(
  category: string | null,
  name: string,
  tiers: readonly ModelTier[],
): Choice[] {
  return tiers
    .filter((item) => item.model !== null)
    .map((item) => {
      const model = { category, tier: item.tier };
      return {
        key: keyOf(model),
        label: `${name} · ${MODEL_TIER_LABELS[item.tier]}`,
        model,
      };
    });
}

type Props = {
  /** 고치는 중인 공용 단계표다 */
  tiers: readonly ModelTier[];
  /** 고치는 중인 공용 이름과 개인 구독 범주다 */
  categories: CategoryDraft;
  value: GroupDefaultModel;
  onChange(next: GroupDefaultModel): void;
};

/**
 * 모델을 고른 적 없는 사용자가 쓸 그룹 기본 모델을 고르는 칸이다. 켜진 범주의 채운 단계만 고를 수 있다.
 *
 * <p>저장된 범주를 껐거나 그 단계를 비웠으면 저장된 값을 선택지로 남기고, 지금은 공용 범주로 돈다고 알린다. 서버도 저장된 값을
 * 그대로 두므로 범주를 다시 켜면 그 값으로 돌아온다.
 */
export function GroupDefaultModelField({
  tiers,
  categories,
  value,
  onChange,
}: Props) {
  const sharedName = categories.sharedName.trim() || "공용";
  const choices = [
    ...choicesOf(null, sharedName, tiers),
    ...categories.personal
      .filter((item) => item.enabled)
      .flatMap((item) => choicesOf(item.id, item.categoryName, item.tiers)),
  ];
  const selectedKey = keyOf(value);
  const missing =
    value.tier !== null && !choices.some((item) => item.key === selectedKey);
  const storedName =
    value.category === null
      ? sharedName
      : (categories.personal.find((item) => item.id === value.category)
          ?.categoryName ?? value.category);

  return (
    <section className="grid grid-cols-1 gap-2">
      <h3 className="text-sm font-medium">그룹 기본 모델</h3>
      <p className="text-xs text-muted-foreground">
        모델을 고른 적 없는 사용자의 대화와 예약 작업, 아침 브리핑, 기억 정리가
        이 모델로 돌아요. 사용자가 입력창에서 고른 모델은 바뀌지 않아요.
      </p>
      <label className="grid grid-cols-1 gap-1 text-sm">
        그룹 기본 모델
        <NativeSelect
          value={selectedKey}
          onChange={(event) =>
            onChange(
              choices.find((item) => item.key === event.target.value)
                ?.model ?? { category: null, tier: null },
            )
          }
        >
          <option value="">없음 ({sharedName}의 채운 첫 단계로 돌아요)</option>
          {missing && value.tier !== null ? (
            <option value={selectedKey}>
              {storedName} · {MODEL_TIER_LABELS[value.tier]} (지금 쓸 수 없음)
            </option>
          ) : null}
          {choices.map((item) => (
            <option key={item.key} value={item.key}>
              {item.label}
            </option>
          ))}
        </NativeSelect>
      </label>
      {missing ? (
        <Notice variant="warning">
          {value.category === null
            ? `고른 단계가 비어 있어서 지금은 ${sharedName}의 채운 첫 단계로 돌아요.`
            : `${storedName} 범주가 꺼져 있거나 고른 단계가 비어 있어서 지금은 ${sharedName} 범주로 돌아요. 다시 켜고 단계를 채우면 이 값으로 돌아와요.`}
        </Notice>
      ) : value.category === null ? null : (
        <p className="text-xs text-muted-foreground">
          자기 토큰을 넣은 사용자의 비공개 에이전트만 {storedName} 범주로
          돌아요. 나머지는 {sharedName} 범주로 돌아요.
        </p>
      )}
    </section>
  );
}
