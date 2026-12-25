"use client";

import {
  useId,
  useRef,
  useState,
  type Dispatch,
  type SetStateAction,
} from "react";
import { Check, ChevronDown } from "lucide-react";
import { Popover } from "radix-ui";
import { cn } from "cn";
import { Button } from "@/components/ui/button";
import {
  MODEL_TIER_LABELS,
  tierModelLine,
  type ModelCategory,
  type ModelSelectionMode,
  type ModelTier,
  type ModelTierCode,
  type ModelTiers,
} from "@/lib/model-tiers";
import {
  categoryKey,
  categoryName,
  ModelCategoryList,
} from "./model-category-list";
import { SHARED_QUOTA_RESET } from "./shared-quota-notice";

/**
 * 저장한 결과다. 실패하면 단추가 이전 값으로 돌아간다.
 *
 * <p>`reported` 는 실패했지만 부르는 쪽이 이미 알렸다는 뜻이다. 빈 대화를 만들지 못하면 입력창이 알리므로
 * 이 부품은 안내를 더 띄우지 않는다. 두 안내가 겹치면 무엇이 실패했는지 읽기 어렵다.
 */
export type ModelTierSaveResult = "saved" | "failed" | "reported";

type Props = {
  /** 고를 단계와 범주, 오늘 공용 사용량이다. 아직 읽지 못했으면 null 이고 단추를 막는다 */
  data: ModelTiers | null;
  /** 저장한 선택을 읽어 둔 목록에 반영한다 */
  onDataChange: Dispatch<SetStateAction<ModelTiers | null>>;
  /** 목록을 열었다. 부르는 쪽이 오늘 공용 사용량을 다시 읽는다 */
  onOpen(): void;
  mode: ModelSelectionMode | null;
  tier: ModelTierCode | null;
  disabled: boolean;
  /** `category` 가 빈 글이면 공용 범주다. 범주를 바꾸면 서버가 이어 쓸 단계를 정한다 */
  onChange(
    mode: "TIER",
    tier: ModelTierCode | null,
    category: string,
  ): Promise<ModelTierSaveResult>;
  /**
   * 저장 실패 안내를 보일지 알린다. 안내는 부르는 쪽이 단추 줄 밖에 그린다. 입력창 아래 줄 안에 그리면 좁은 폭에서
   * 줄이 늘어나 「＋」 와 보내기가 밀린다(docs/features/chat/app-shell/spec.md 의 REQ8).
   */
  onFailedChange(failed: boolean): void;
};

/**
 * 처음 위치다. 대화에 적힌 칸, 사용자 기본 칸, 그룹 기본 칸 차례다.
 *
 * <p>사용자 기본 칸은 사용자가 마지막으로 고른 칸이다. 고른 칸을 다음 새 대화에 남기는 ChatGPT 의 동작을 따른다
 * (ADR-20261101 / model-setting 의 「기본 칸」).
 */
function initialTier(
  mode: ModelSelectionMode | null,
  tier: ModelTierCode | null,
  data: ModelTiers | null,
): ModelTierCode | null {
  if (mode === "TIER" && tier !== null) return tier;
  return data?.userDefaultTier ?? data?.groupDefaultTier ?? null;
}

/**
 * 고른 범주에서 보일 칸이다. 그 칸이 비었으면 서버가 그 범주의 기본 칸으로 돌리므로 그 칸을 보인다(Claude 구독 스펙 REQ5, DECISION36).
 * 범주가 모두 비었으면 기본 칸도 없어 칸 이름을 보이지 않는다.
 */
function categoryTier(
  category: ModelCategory | null,
  shown: ModelTierCode | null,
): ModelTierCode | null {
  if (category === null) return shown;
  if (category.tiers.some((item) => item.tier === shown)) return shown;
  return category.defaultTier;
}

/** 저장을 기다리는 선택이다. 칸과 범주를 한 쌍으로 저장한다 */
type TierPick = { tier: ModelTierCode | null; category: string };

/**
 * 저장한 뒤의 목록이다. 서버가 같은 트랜잭션에서 사용자 기본값도 바꿨으므로 같은 화면에서 새 대화를 열어도 이 쌍에서 시작한다.
 * 범주를 바꿨으면 쓸 수 없던 범주는 이 대화의 목록에서도 사라진다(Claude 구독 스펙 REQ14).
 */
function afterSave(data: ModelTiers, target: TierPick): ModelTiers {
  return {
    ...data,
    userDefaultTier:
      target.category === "" && target.tier !== null
        ? target.tier
        : data.userDefaultTier,
    selectedCategory: target.category === "" ? null : target.category,
    categories: data.categories.filter(
      (item) => item.available || categoryKey(item) === target.category,
    ),
  };
}

/**
 * 입력창 아래의 모델 단추다. 누르면 칸을 고르는 세로 목록이 열린다.
 *
 * <p>관리자가 비운 칸은 보이지 않고, 칸이 하나도 없으면 단추를 그리지 않는다. 줄마다 그 칸의 모델과 effort 를
 * 역할과 상관없이 보인다(ADR-20261119 / tier-model-names). provider 는 그리지 않는다. 닫힌 단추는 칸 이름만 보인다.
 *
 * <p>칸은 radio 묶음으로 그린다. 방향키로 움직이면 고른 칸이 바로 저장되고, 앞 저장이 끝나기 전에 또 고르면 마지막
 * 칸만 이어서 저장한다. 저장이 겹쳐 늦게 끝난 요청이 마지막 선택을 덮지 않게 한다.
 */
export function ModelTierPicker({
  data,
  onDataChange,
  onOpen,
  mode,
  tier,
  disabled,
  onChange,
  onFailedChange,
}: Props) {
  const [open, setOpen] = useState(false);
  /** 저장하는 동안 먼저 보이는 칸이다. 저장이 끝나면 비우고 대화에 적힌 칸을 다시 보인다 */
  const [draft, setDraft] = useState<TierPick | null>(null);
  const pending = useRef<TierPick | null>(null);
  const saving = useRef(false);
  const groupName = useId();
  const categoryGroup = useId();

  const categories = data?.categories ?? [];
  const selectedKey = draft?.category ?? data?.selectedCategory ?? "";
  const selected =
    categories.find((item) => categoryKey(item) === selectedKey) ?? null;
  const tiers: readonly ModelTier[] =
    selected === null || selected.kind === "SHARED"
      ? (data?.tiers ?? [])
      : selected.tiers;
  // 범주가 하나뿐이고 관리자가 칸을 하나도 채우지 않았으면 고를 것이 없다. 단추를 그리지 않고 Hermes profile 의 값으로 돈다.
  if (data !== null && tiers.length === 0 && categories.length <= 1)
    return null;

  const shown =
    draft !== null
      ? draft.tier
      : categoryTier(selected, initialTier(mode, tier, data));
  const tierLabel = shown === null ? "모델" : MODEL_TIER_LABELS[shown];
  // 범주가 둘 이상이면 닫힌 단추에 범주 이름도 보인다. 하나면 지금처럼 칸 이름만 보인다(스펙 DECISION30).
  const label =
    categories.length > 1 && selected !== null
      ? `${categoryName(selected)} · ${tierLabel}`
      : tierLabel;

  async function choose(next: TierPick) {
    setDraft(next);
    onFailedChange(false);
    pending.current = next;
    if (saving.current) return;
    saving.current = true;
    while (pending.current !== null) {
      const target = pending.current;
      pending.current = null;
      const result = await onChange("TIER", target.tier, target.category);
      if (result !== "saved") {
        pending.current = null;
        if (result === "failed") onFailedChange(true);
        break;
      }
      onDataChange((current) =>
        current === null ? null : afterSave(current, target),
      );
    }
    saving.current = false;
    setDraft(null);
  }

  return (
    <div className="flex min-w-0 max-w-full flex-col items-start gap-1">
      <Popover.Root
        open={open}
        onOpenChange={(next) => {
          setOpen(next);
          if (next) onOpen();
        }}
      >
        <Popover.Trigger asChild>
          <Button
            type="button"
            variant="ghost"
            size="sm"
            data-testid="model-tier-picker"
            aria-label={`모델 단계 고르기, 지금 ${label}`}
            disabled={disabled || data === null}
            className="max-w-full min-w-0 text-xs text-muted-foreground"
          >
            <span className="truncate">{label}</span>
            <ChevronDown aria-hidden="true" />
          </Button>
        </Popover.Trigger>
        <Popover.Portal>
          <Popover.Content
            side="top"
            align="start"
            sideOffset={6}
            collisionPadding={8}
            // 열리는 순간에는 아직 자리를 잡기 전이라, 기본 초점 이동이 화면을 그 자리로 스크롤한다. 스크롤 없이
            // 고른 칸에 초점을 둔다. 방향키로 바로 옮길 수 있다.
            onOpenAutoFocus={(event) => {
              event.preventDefault();
              const content = event.currentTarget as HTMLElement;
              const target =
                content.querySelector<HTMLInputElement>("input:checked") ??
                content.querySelector<HTMLInputElement>("input");
              target?.focus({ preventScroll: true });
            }}
            data-testid="model-tier-list"
            className="z-50 max-h-(--radix-popover-content-available-height) w-[min(22rem,calc(100vw-1rem))] overflow-x-hidden overflow-y-auto rounded-lg border bg-popover p-4 text-popover-foreground shadow-float outline-none"
          >
            <p
              id={`${groupName}-title`}
              className="text-sm font-medium text-foreground"
            >
              모델 단계
            </p>
            <p className="mt-1 text-xs text-muted-foreground">
              고른 단계는 이 대화와 다음 새 대화에 쓰여요.
            </p>
            {categories.length > 1 ? (
              <ModelCategoryList
                categories={categories}
                selected={selectedKey}
                disabled={disabled}
                name={categoryGroup}
                labelledBy={`${groupName}-title`}
                onPick={(next) => void choose({ tier: shown, category: next })}
              />
            ) : null}
            <TierList
              tiers={tiers}
              shown={shown}
              disabled={disabled || (selected !== null && !selected.available)}
              name={groupName}
              labelledBy={`${groupName}-title`}
              onPick={(next) =>
                void choose({ tier: next, category: selectedKey })
              }
            />
            {data === null || data.sharedQuota === null ? null : (
              <p
                data-testid="shared-quota"
                className="mt-4 border-t pt-3 text-xs text-muted-foreground"
              >
                <span className="flex justify-between gap-3 text-sm text-foreground">
                  <span>오늘 공용 사용량</span>
                  <span className="shrink-0 font-medium">
                    {data.sharedQuota.remainingPercent}% 남음
                  </span>
                </span>
                {SHARED_QUOTA_RESET}
              </p>
            )}
          </Popover.Content>
        </Popover.Portal>
      </Popover.Root>
    </div>
  );
}

type ListProps = {
  tiers: readonly ModelTier[];
  shown: ModelTierCode | null;
  disabled: boolean;
  name: string;
  labelledBy: string;
  onPick(tier: ModelTierCode): void;
};

/**
 * 칸을 고르는 세로 목록이다. 같은 이름의 radio 묶음이라 방향키로 움직이고, 고른 줄에 체크 표시가 붙는다.
 *
 * <p>줄마다 칸 이름 아래에 모델과 effort 를 보인다. 가로 슬라이더는 휴대폰 폭에서 한 칸이 좁아 모델 이름이 들어가지
 * 않는다. radio 의 이름은 칸 이름만으로 두고 모델 줄은 설명으로 붙인다. 브라우저 테스트가 칸 이름으로 바로 고른다.
 */
function TierList({
  tiers,
  shown,
  disabled,
  name,
  labelledBy,
  onPick,
}: ListProps) {
  return (
    <div
      role="radiogroup"
      aria-labelledby={labelledBy}
      className="-mx-2 mt-3 -mb-2 grid gap-0.5"
    >
      {tiers.map((item) => {
        const line = tierModelLine(item);
        const lineId = `${name}-${item.tier}-model`;
        return (
          <label
            key={item.tier}
            className={cn(
              "group/row relative flex min-h-11 min-w-0 cursor-pointer items-center gap-3 rounded-md px-2 py-2",
              "has-checked:bg-accent has-focus-visible:ring-2 has-focus-visible:ring-ring",
            )}
          >
            <input
              type="radio"
              name={name}
              value={item.tier}
              checked={shown === item.tier}
              disabled={disabled}
              aria-label={item.label}
              aria-describedby={line === null ? undefined : lineId}
              onChange={() => onPick(item.tier)}
              data-testid={`model-tier-${item.tier.toLowerCase()}`}
              // 줄 전체를 덮는 투명한 radio 다. 줄 어디를 눌러도 radio 가 직접 받는다.
              className="peer absolute inset-0 z-10 m-0 cursor-pointer opacity-0 disabled:cursor-not-allowed"
            />
            <span className="grid min-w-0 flex-1">
              <span
                data-testid="model-tier-name"
                className="text-sm font-medium whitespace-nowrap text-foreground"
              >
                {item.label}
              </span>
              {line === null ? null : (
                <span
                  id={lineId}
                  data-testid="model-tier-model"
                  className="truncate text-xs text-muted-foreground group-has-checked/row:text-foreground-soft"
                >
                  {line}
                </span>
              )}
            </span>
            <Check
              aria-hidden="true"
              data-testid="model-tier-check"
              className="invisible size-4 shrink-0 text-foreground peer-checked:visible"
            />
          </label>
        );
      })}
    </div>
  );
}
