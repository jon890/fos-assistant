"use client";

import { Notice } from "@fos/shared/components/ui/notice.tsx";
import type {
  GroupCategoryChanges,
  GroupModelTiers,
  ModelTierCode,
  PersonalCategory,
} from "@fos/shared/lib/model-tiers.ts";
import { sharedCategoryName } from "@fos/shared/lib/provider-label.ts";
import { AddedModels } from "./added-models.tsx";
import {
  PersonalTierFields,
  personalTierIncomplete,
  type PersonalTierPatch,
} from "./personal-tier-fields.tsx";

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

/** 저장 본문에 넣을 공용 이름과 개인 구독 범주다. 추가한 모델 이름은 따로 저장하므로 보내지 않고, 서버가 저장된 이름을 그대로 둔다 */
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
  /** 저장을 기다리는 동안 고친 값이 사라지지 않게 지금 값에서 다음 값을 만든다 */
  onChange(update: (current: CategoryDraft) => CategoryDraft): void;
};

/** 이 화면의 저장을 한 번에 하나만 돌리는 잠금이다. 다른 저장이 도는 동안 부른 `run` 은 아무것도 하지 않는다 */
export type SaveLock = {
  busy: boolean;
  run(work: () => Promise<void>): Promise<void>;
};

/** 공용 범주 이름 입력 칸이다 */
export function SharedNameField({ draft, onChange }: DraftProps) {
  return (
    <label className="grid gap-1 text-sm">
      공용 범주 이름
      <input
        className="rounded-md border border-border bg-background px-3 py-2"
        value={draft.sharedName}
        maxLength={64}
        onChange={(event) =>
          onChange((current) => ({
            ...current,
            sharedName: event.target.value,
          }))
        }
      />
    </label>
  );
}

/**
 * 개인 구독 범주 목록이다. 범주 칸과 상관없이 선언을 읽지 못했거나 선언이 없다는 안내를 보인다. 문구에 서비스
 * 이름을 쓰지 않는다. 범주 이름은 선언이 갖는다.
 */
export function PersonalCategoriesSection({
  draft,
  lock,
  onChange,
}: DraftProps & { lock: SaveLock }) {
  return (
    <section className="grid gap-2" aria-label="개인 구독 범주">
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
          lock={lock}
          onChange={(update) =>
            onChange((current) => ({
              ...current,
              personal: current.personal.map((item) =>
                item.id === category.id ? update(item) : item,
              ),
            }))
          }
        />
      ))}
    </section>
  );
}

/** 모델 목록을 어디까지 믿을 수 있는지 알린다. 읽지 못해도 저장된 단계는 그대로 돈다 */
function ModelListStatus({ category }: { category: PersonalCategory }) {
  if (!category.declared) return null;
  if (!category.modelsRead) {
    const listed = category.models.some((row) => row.source === "LISTED");
    return (
      <Notice variant="warning">
        모델 목록을 읽지 못했어요.{" "}
        {listed
          ? "마지막으로 읽은 목록을 보여 드려요."
          : "저장된 모델과 직접 추가한 모델만 보여요."}{" "}
        이미 정한 단계는 그대로 돌아요.
      </Notice>
    );
  }
  return category.runtimeVersion === null ? null : (
    <p className="text-xs text-muted-foreground">
      Hermes 에 설치된 버전 {category.runtimeVersion} 에서 읽은 목록이에요.
    </p>
  );
}

type Props = {
  category: PersonalCategory;
  lock: SaveLock;
  onChange(update: (current: PersonalCategory) => PersonalCategory): void;
};

/** 켰는데 채운 단계가 없는가. 저장 단추를 끄는 데도 쓴다 */
export function personalCategoryIncomplete(
  category: PersonalCategory,
): boolean {
  return (
    category.tiers.some((item) =>
      personalTierIncomplete(item, category.models),
    ) ||
    (category.enabled && category.tiers.every((item) => item.model === null))
  );
}

/**
 * 개인 구독 범주 하나의 켜기와 단계표다. 모델은 읽은 목록과 직접 추가한 이름에서 고르고 provider 는 정하지 않는다.
 *
 * <p>선언에 없거나 Hermes 에 설치할 수 없는 범주는 새로 켜지 못한다. 이미 켜진 범주는 끌 수 있다.
 */
export function PersonalCategorySettings({ category, lock, onChange }: Props) {
  const canTurnOn = category.declared && category.installable;
  const toggleDisabled = !category.enabled && !canTurnOn;

  function updateTier(tier: ModelTierCode, patch: PersonalTierPatch) {
    onChange((current) => ({
      ...current,
      tiers: current.tiers.map((item) =>
        item.tier === tier ? { ...item, ...patch } : item,
      ),
    }));
  }

  return (
    <fieldset
      aria-label={category.categoryName}
      className="grid gap-3 rounded-md border border-border p-3"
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
      <label className="flex items-center gap-2 text-sm">
        <input
          type="checkbox"
          checked={category.enabled}
          disabled={toggleDisabled}
          onChange={(event) =>
            onChange((current) => ({
              ...current,
              enabled: event.target.checked,
            }))
          }
        />
        {category.categoryName} 켜기
      </label>
      <ModelListStatus category={category} />
      {category.tiers.map((item) => (
        <PersonalTierFields
          key={item.tier}
          item={item}
          models={category.models}
          onChange={(patch) => updateTier(item.tier, patch)}
        />
      ))}
      {category.declared ? (
        <AddedModels
          category={category}
          lock={lock}
          onSaved={(saved) =>
            onChange((current) => ({
              ...current,
              models: saved.models,
              addedModels: saved.addedModels,
              modelsRead: saved.modelsRead,
              runtimeVersion: saved.runtimeVersion,
            }))
          }
        />
      ) : null}
      {category.enabled &&
      category.tiers.every((item) => item.model === null) ? (
        <p role="alert" className="text-sm text-destructive">
          단계를 하나 이상 골라 주세요.
        </p>
      ) : null}
    </fieldset>
  );
}
