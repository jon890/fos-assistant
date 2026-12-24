"use client";

import { Check } from "lucide-react";
import { cn } from "cn";
import type { ModelCategory } from "@/lib/model-tiers";
import { sharedCategoryName } from "@/lib/provider-label";

/** 범주의 화면 이름이다. 공용 범주는 관리자가 정한 이름이나 첫 칸의 provider 이름이고, 쓸 수 없는 범주는 뒤에 그 사실을 붙인다. */
export function categoryName(category: ModelCategory): string {
  const name =
    category.kind === "SHARED"
      ? sharedCategoryName(category.name, category.nameSource)
      : (category.name ?? "");
  return category.available ? name : `${name}(쓸 수 없음)`;
}

/** 범주를 radio 값으로 바꾼다. 공용 범주의 id 는 null 이라 빈 글로 둔다. */
export function categoryKey(category: ModelCategory): string {
  return category.id ?? "";
}

type Props = {
  categories: readonly ModelCategory[];
  selected: string;
  disabled: boolean;
  name: string;
  labelledBy: string;
  onPick(category: string): void;
};

/**
 * 범주를 고르는 줄이다(Claude 구독 스펙 REQ14). 범주가 둘 이상일 때만 단계 목록 위에 그린다.
 *
 * <p>쓸 수 없는 범주는 고른 상태로만 보이고 다시 고를 수 없다. 단계 목록과 같은 radio 묶음 모양이라 방향키로 움직인다.
 */
export function ModelCategoryList({
  categories,
  selected,
  disabled,
  name,
  labelledBy,
  onPick,
}: Props) {
  return (
    <div
      role="radiogroup"
      aria-labelledby={labelledBy}
      data-testid="model-category-list"
      className="-mx-2 mt-3 grid gap-0.5"
    >
      {categories.map((category) => {
        const key = categoryKey(category);
        const label = categoryName(category);
        return (
          <label
            key={key}
            className={cn(
              "relative flex min-h-11 min-w-0 cursor-pointer items-center gap-3 rounded-md px-2 py-2",
              "has-checked:bg-accent has-focus-visible:ring-2 has-focus-visible:ring-ring",
              !category.available && "cursor-not-allowed opacity-70",
            )}
          >
            <input
              type="radio"
              name={name}
              value={key}
              checked={selected === key}
              disabled={disabled || !category.available}
              aria-label={label}
              onChange={() => onPick(key)}
              data-testid={`model-category-${key === "" ? "shared" : key}`}
              className="peer absolute inset-0 z-10 m-0 cursor-pointer opacity-0 disabled:cursor-not-allowed"
            />
            <span
              data-testid="model-category-name"
              className="min-w-0 flex-1 truncate text-sm font-medium text-foreground"
            >
              {label}
            </span>
            <Check
              aria-hidden="true"
              className="invisible size-4 shrink-0 text-foreground peer-checked:visible"
            />
          </label>
        );
      })}
    </div>
  );
}
