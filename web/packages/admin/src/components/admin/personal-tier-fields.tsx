"use client";

import { NativeSelect } from "@fos/shared/components/ui/native-select.tsx";
import type {
  ModelTier,
  PersonalCategory,
} from "@fos/shared/lib/model-tiers.ts";

type CategoryModel = PersonalCategory["models"][number];
export type PersonalTierPatch = Partial<
  Pick<ModelTier, "model" | "modelLabel" | "reasoningEffort">
>;

/** 읽기 쉬운 이름과 원래 이름을 함께 보인다. 둘이 같으면 하나만 보인다 */
function modelText(label: string | null, id: string): string {
  return label === null || label === id ? id : `${label} (${id})`;
}

/** 강도를 비운 채 저장할 수 없는 모델인가. 강도를 받는 목록의 모델만 그렇다 */
function needsEffort(model: CategoryModel | undefined): boolean {
  return model?.source === "LISTED" && model.efforts.length > 0;
}

/** 모델과 강도의 짝이 맞지 않아 저장할 수 없는 단계인가 */
export function personalTierIncomplete(
  item: ModelTier,
  models: readonly CategoryModel[],
): boolean {
  if (item.model === null) return item.reasoningEffort !== null;
  return (
    item.reasoningEffort === null &&
    needsEffort(models.find((row) => row.id === item.model))
  );
}

/** 모델을 바꾼 뒤의 값이다. 쓰던 강도를 새 모델도 받으면 그대로 둔다 */
function patchFor(
  item: ModelTier,
  picked: CategoryModel | undefined,
): PersonalTierPatch {
  if (picked === undefined)
    return { model: null, modelLabel: null, reasoningEffort: null };
  const kept =
    item.reasoningEffort !== null &&
    picked.efforts.includes(item.reasoningEffort);
  return {
    model: picked.id,
    modelLabel: picked.label,
    reasoningEffort: kept
      ? item.reasoningEffort
      : needsEffort(picked)
        ? picked.efforts[0]
        : null,
  };
}

type Props = {
  item: ModelTier;
  models: readonly CategoryModel[];
  onChange(patch: PersonalTierPatch): void;
};

/** 개인 구독 범주의 한 단계다. 목록에서 사라진 저장값은 표시를 붙여 그대로 남긴다 */
export function PersonalTierFields({ item, models, onChange }: Props) {
  const model = models.find((row) => row.id === item.model);
  const missing = item.model !== null && model === undefined;
  return (
    <div className="grid gap-1">
      <p className="text-sm font-medium">{item.label}</p>
      <label className="grid min-w-0 gap-1 text-sm">
        {item.label} 모델
        <NativeSelect
          value={item.model ?? ""}
          onChange={(event) => {
            const value = event.target.value;
            // 목록에 없는 저장값을 다시 고르면 그대로 둔다
            if (value === item.model) return;
            onChange(
              patchFor(
                item,
                models.find((row) => row.id === value),
              ),
            );
          }}
        >
          <option value="">비워 두기</option>
          {missing ? (
            <option value={item.model ?? ""}>
              {modelText(item.modelLabel, item.model ?? "")} · 목록에 없음
            </option>
          ) : null}
          {models.map((row) => (
            <option key={row.id} value={row.id}>
              {modelText(row.label, row.id)}
              {row.source === "ADDED" ? " · 직접 추가" : ""}
            </option>
          ))}
        </NativeSelect>
      </label>
      <EffortField item={item} model={model} onChange={onChange} />
    </div>
  );
}

function EffortField({
  item,
  model,
  onChange,
}: {
  item: ModelTier;
  model: CategoryModel | undefined;
  onChange(patch: PersonalTierPatch): void;
}) {
  const efforts = model?.efforts ?? [];
  if (
    item.model !== null &&
    efforts.length === 0 &&
    item.reasoningEffort === null
  )
    return (
      <p className="text-sm text-muted-foreground">{item.label} 강도 없음</p>
    );
  return (
    <label className="grid gap-1 text-sm">
      {item.label} 강도
      <NativeSelect
        value={item.reasoningEffort ?? ""}
        disabled={item.model === null}
        onChange={(event) =>
          onChange({ reasoningEffort: event.target.value || null })
        }
      >
        {model?.source === "ADDED" ? (
          <option value="">강도 없음</option>
        ) : (
          <option value="">고르지 않음</option>
        )}
        {item.reasoningEffort !== null &&
        !efforts.includes(item.reasoningEffort) ? (
          <option value={item.reasoningEffort}>{item.reasoningEffort}</option>
        ) : null}
        {efforts.map((effort) => (
          <option key={effort} value={effort}>
            {effort}
          </option>
        ))}
      </NativeSelect>
    </label>
  );
}
