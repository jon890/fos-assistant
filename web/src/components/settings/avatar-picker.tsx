"use client";

import { useId } from "react";
import { Check } from "lucide-react";
import { cn } from "cn";
import type { AvatarFigureComponent } from "@/components/agent/avatar-figure";
import { Notice } from "@/components/ui/notice";

/** 고를 수 있는 아바타 팩 하나다. */
export type AvatarChoice<Name extends string> = {
  name: Name;
  label: string;
  description: string;
};

/**
 * 비서의 모습을 고르는 칸이다(docs/features/chat/assistant-avatars/README.md 의 「고르는 화면」). 팩마다 멈춘 그림, 이름, 한 줄 소개를
 * 보이고 누르면 저장 단추 없이 바로 바뀐다. 지금 쓰는 팩은 체크 표시와 굵은 이름으로도 알린다. 고를 것이 하나뿐이면 그리지 않는다.
 */
export function AvatarPicker<Name extends string>({
  packs,
  figures,
  selected,
  failed,
  onChoose,
}: {
  packs: readonly AvatarChoice<Name>[];
  figures: Record<Name, AvatarFigureComponent>;
  selected: Name;
  failed: boolean;
  onChoose: (name: Name) => void;
}) {
  const id = useId();
  if (packs.length < 2) return null;
  return (
    <fieldset>
      <legend className="pb-2 text-base font-semibold">비서 모습</legend>
      <div className="grid grid-cols-[repeat(auto-fill,minmax(min(100%,14rem),1fr))] gap-2">
        {packs.map(({ name, label, description }) => {
          const checked = name === selected;
          const Figure: AvatarFigureComponent = figures[name];
          return (
            <label
              key={name}
              className={cn(
                "relative flex cursor-pointer items-center gap-3 rounded-lg border-2 bg-card p-3 text-sm has-focus-visible:control-focus",
                checked ? "border-primary" : "border-border",
              )}
            >
              <input
                type="radio"
                name={id}
                value={name}
                checked={checked}
                aria-labelledby={`${id}-${name}`}
                aria-describedby={`${id}-${name}-description`}
                onChange={() => onChoose(name)}
                className="sr-only"
              />
              <Figure mood="idle" motion="still" className="size-12" />
              <span className="min-w-0 flex-1">
                <span
                  id={`${id}-${name}`}
                  className={cn("block", checked && "font-medium")}
                >
                  {label}
                </span>
                <span
                  id={`${id}-${name}-description`}
                  className="block text-muted-foreground"
                >
                  {description}
                </span>
              </span>
              {checked ? (
                <Check aria-hidden="true" className="size-4 shrink-0" />
              ) : null}
            </label>
          );
        })}
      </div>
      {failed ? (
        <Notice variant="error" role="alert" className="mt-2">
          저장하지 못해 앞의 모습으로 되돌렸어요.
        </Notice>
      ) : null}
    </fieldset>
  );
}
