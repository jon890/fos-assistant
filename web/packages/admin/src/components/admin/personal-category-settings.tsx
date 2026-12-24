"use client";

import { NativeSelect } from "@fos/shared/components/ui/native-select.tsx";
import { Notice } from "@fos/shared/components/ui/notice.tsx";
import type {
  GroupCategoryChanges,
  GroupModelTiers,
  ModelTier,
  ModelTierCode,
  PersonalCategory,
} from "@fos/shared/lib/model-tiers.ts";
import { sharedCategoryName } from "@fos/shared/lib/provider-label.ts";

/** 관리자가 고치는 중인 공용 범주 이름과 개인 구독 범주다 */
export type CategoryDraft = {
  sharedName: string;
  providersRead: boolean;
  personal: readonly PersonalCategory[];
};

/**
 * 읽은 설정으로 고칠 값을 만든다. 저장된 이름이 없으면 화면이 만든 이름을 채워 둔다. 처음 저장하면 그 이름이 굳는다.
 * 아직 읽지 않았으면(null) 빈 값이다.
 */
export function categoryDraftOf(data: GroupModelTiers | null): CategoryDraft {
  if (data === null)
    return { sharedName: "", providersRead: false, personal: [] };
  return {
    sharedName: sharedCategoryName(data.sharedName, data.nameSource),
    providersRead: data.providersRead,
    personal: data.personal,
  };
}

/** 저장 본문에 넣을 공용 이름과 개인 구독 범주다 */
export function categoryChanges(draft: CategoryDraft): GroupCategoryChanges {
  return {
    sharedName: draft.sharedName,
    personal: Object.fromEntries(
      draft.personal.map((item) => [
        item.id,
        { enabled: item.enabled, tiers: item.tiers },
      ]),
    ),
  };
}

/** 켜진 개인 구독 범주의 토큰을 그 provider 가 읽는가. 공용 단계 옆 안내에 쓴다 */
export function readsToken(
  draft: CategoryDraft,
  provider: string | null,
): boolean {
  return (
    provider !== null &&
    draft.personal.some(
      (item) => item.enabled && item.tokenReaders.includes(provider),
    )
  );
}

export function categoryDraftIncomplete(draft: CategoryDraft): boolean {
  return draft.personal.some(personalCategoryIncomplete);
}

type DraftProps = {
  draft: CategoryDraft;
  onChange(next: CategoryDraft): void;
};

/** 공용 범주 이름 입력 칸이다 */
export function SharedNameField({ draft, onChange }: DraftProps) {
  return (
    <label className="grid grid-cols-1 gap-1 text-sm">
      공용 범주 이름
      <input
        className="min-h-11 w-full min-w-0 rounded-md border border-border bg-background px-3 py-2"
        value={draft.sharedName}
        maxLength={64}
        onChange={(event) =>
          onChange({ ...draft, sharedName: event.target.value })
        }
      />
    </label>
  );
}

/**
 * 개인 구독 범주 목록이다. 범주 칸과 상관없이 선언을 읽지 못했거나 선언이 없다는 안내를 보인다. 문구에 서비스
 * 이름을 쓰지 않는다. 범주 이름은 선언이 갖는다.
 */
export function PersonalCategoriesSection({ draft, onChange }: DraftProps) {
  return (
    <section className="grid grid-cols-1 gap-2" aria-label="개인 구독 범주">
      <h3 className="text-sm font-medium">개인 구독 범주</h3>
      {!draft.providersRead ? (
        <Notice variant="warning">
          Hermes 의 provider 선언을 읽지 못했어요. 지금은 개인 구독 범주를 켤 수
          없어요.
        </Notice>
      ) : draft.personal.length === 0 ? (
        <p className="text-xs text-muted-foreground">
          Hermes 에 개인 구독 provider 선언이 없어요.
        </p>
      ) : null}
      {draft.personal.map((category) => (
        <PersonalCategorySettings
          key={category.id}
          category={category}
          onChange={(next) =>
            onChange({
              ...draft,
              personal: draft.personal.map((item) =>
                item.id === next.id ? next : item,
              ),
            })
          }
        />
      ))}
    </section>
  );
}

type Props = {
  category: PersonalCategory;
  onChange(next: PersonalCategory): void;
};

/** 켰는데 채운 단계가 없는가. 저장 단추를 끄는 데도 쓴다 */
export function personalCategoryIncomplete(
  category: PersonalCategory,
): boolean {
  return (
    category.tiers.some(
      (item) => (item.model === null) !== (item.reasoningEffort === null),
    ) ||
    (category.enabled && category.tiers.every((item) => item.model === null))
  );
}

/**
 * 개인 구독 범주 하나의 켜기와 단계표다. 모델은 provider 선언의 모델에서만 고르고 provider 는 정하지 않는다.
 *
 * <p>선언에 없거나 Hermes 에 설치할 수 없는 범주는 새로 켜지 못한다. 이미 켜진 범주는 끌 수 있다.
 */
export function PersonalCategorySettings({ category, onChange }: Props) {
  const canTurnOn = category.declared && category.installable;
  const toggleDisabled = !category.enabled && !canTurnOn;

  function updateTier(tier: ModelTierCode, patch: Partial<ModelTier>) {
    onChange({
      ...category,
      tiers: category.tiers.map((item) =>
        item.tier === tier ? { ...item, ...patch } : item,
      ),
    });
  }

  return (
    <fieldset
      aria-label={category.categoryName}
      className="grid min-w-0 grid-cols-1 gap-3 rounded-md border border-border p-3"
    >
      <legend className="px-1 text-sm font-medium">
        {category.categoryName}
      </legend>
      {!category.declared ? (
        <Notice variant="warning">
          Hermes 에 이 provider 선언이 없어요. 끄는 것만 할 수 있어요.
        </Notice>
      ) : !category.installable ? (
        <Notice variant="warning">
          Hermes 에 {category.categoryName} 구독 provider 가 없어요.
        </Notice>
      ) : null}
      <label className="flex min-h-11 items-center gap-2 text-sm">
        <input
          type="checkbox"
          checked={category.enabled}
          disabled={toggleDisabled}
          onChange={(event) =>
            onChange({ ...category, enabled: event.target.checked })
          }
        />
        {category.categoryName} 켜기
      </label>
      {category.tiers.map((item) => {
        const model = category.models.find((row) => row.id === item.model);
        const efforts = model?.efforts ?? [];
        return (
          <div key={item.tier} className="grid grid-cols-1 gap-1">
            <p className="text-sm font-medium">{item.label}</p>
            <label className="grid grid-cols-1 gap-1 text-sm">
              {item.label} 모델
              <NativeSelect
                value={item.model ?? ""}
                onChange={(event) => {
                  const value = event.target.value || null;
                  const picked = category.models.find(
                    (row) => row.id === value,
                  );
                  updateTier(item.tier, {
                    model: value,
                    reasoningEffort:
                      value === null
                        ? null
                        : picked?.efforts.includes(item.reasoningEffort ?? "")
                          ? item.reasoningEffort
                          : (picked?.efforts[0] ?? null),
                  });
                }}
              >
                <option value="">비워 두기</option>
                {item.model !== null && model === undefined ? (
                  <option value={item.model}>{item.model} (목록에 없음)</option>
                ) : null}
                {category.models.map((row) => (
                  <option key={row.id} value={row.id}>
                    {row.label}
                  </option>
                ))}
              </NativeSelect>
            </label>
            <label className="grid grid-cols-1 gap-1 text-sm">
              {item.label} 강도
              <NativeSelect
                value={item.reasoningEffort ?? ""}
                disabled={item.model === null}
                onChange={(event) =>
                  updateTier(item.tier, {
                    reasoningEffort: event.target.value || null,
                  })
                }
              >
                <option value="">고르지 않음</option>
                {item.reasoningEffort !== null &&
                !efforts.includes(item.reasoningEffort) ? (
                  <option value={item.reasoningEffort}>
                    {item.reasoningEffort}
                  </option>
                ) : null}
                {efforts.map((effort) => (
                  <option key={effort} value={effort}>
                    {effort}
                  </option>
                ))}
              </NativeSelect>
            </label>
          </div>
        );
      })}
      {category.enabled &&
      category.tiers.every((item) => item.model === null) ? (
        <p role="alert" className="text-sm text-destructive">
          단계를 하나 이상 골라 주세요.
        </p>
      ) : null}
    </fieldset>
  );
}
