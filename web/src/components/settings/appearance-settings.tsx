"use client";

import { useEffect, useId, useSyncExternalStore } from "react";
import { useTheme } from "next-themes";
import { Check } from "lucide-react";
import { cn } from "cn";
import { AVATAR_FIGURES } from "@/avatars/generated/avatar-figures";
import { AVATAR_PACKS } from "@/avatars/generated/avatar-packs";
import { AvatarPicker } from "@/components/settings/avatar-picker";
import { SETTINGS_BUTTON } from "@/components/settings/settings-style";
import { useAppearance } from "@/components/shell/appearance";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { PageFrame } from "@/components/ui/page-frame";
import { Switch } from "@/components/ui/switch";
import { useMediaQuery } from "@/components/ui/use-media-query";
import {
  THEME_PACKS,
  type ThemePackName,
} from "@/themes/generated/theme-packs";

/** "화면 밝기" 가 고르는 값이다. `next-themes` 의 값과 화면 이름을 함께 둔다. */
const BRIGHTNESS = [
  { value: "light", label: "밝게" },
  { value: "dark", label: "어둡게" },
  { value: "system", label: "기기 설정" },
] as const;

function subscribeNothing(): () => void {
  return () => {};
}

/**
 * 설정의 "화면 모양" 이다(docs/features/platform/ui-redesign/spec.md 의 REQ3, REQ4). 누르면 저장 단추 없이 바로 바뀐다.
 */
export function AppearanceSettings() {
  const { pack, choosePack, avatar, chooseAvatar, dismissFailures } =
    useAppearance();
  const { previous } = pack;
  // 본 알림은 떠날 때 지운다. 떠난 뒤에 실패한 것은 다음에 이 화면을 열 때 한 번 보인다.
  useEffect(() => dismissFailures, [dismissFailures]);
  return (
    <PageFrame title="화면 모양">
      <div className="max-w-xl space-y-3">
        <PackPicker selected={pack.shown} onChoose={choosePack} />
        {/* 팩을 누르는 순간 아래가 밀리지 않게, 되돌리기와 알림이 들어갈 자리를 늘 비워 둔다. */}
        <div className="flex min-h-(--control-height) items-center justify-end">
          {pack.failed ? (
            <Notice variant="error" role="alert" className="w-full">
              저장하지 못해 앞의 모양으로 되돌렸어요.
            </Notice>
          ) : null}
          {previous === null ? null : (
            <Button
              variant="outline"
              className={SETTINGS_BUTTON}
              onClick={() => choosePack(previous)}
            >
              되돌리기
            </Button>
          )}
        </div>
        <div className="space-y-6">
          <AvatarPicker
            packs={AVATAR_PACKS}
            figures={AVATAR_FIGURES}
            selected={avatar.shown}
            failed={avatar.failed}
            onChoose={chooseAvatar}
          />
          <BrightnessPicker />
          <TransparencySwitch />
        </div>
      </div>
    </PageFrame>
  );
}

function PackPicker({
  selected,
  onChoose,
}: {
  selected: ThemePackName;
  onChoose: (name: ThemePackName) => void;
}) {
  const groupName = useId();
  return (
    <fieldset>
      <legend className="sr-only">화면 모양</legend>
      <div className="grid grid-cols-[repeat(auto-fit,minmax(6rem,1fr))] gap-2">
        {THEME_PACKS.map(({ name, label }) => {
          const checked = name === selected;
          return (
            <label
              key={name}
              className={cn(
                "relative flex cursor-pointer flex-col gap-2 rounded-lg border-2 bg-card p-1.5 text-sm has-focus-visible:control-focus",
                checked ? "border-primary font-medium" : "border-border",
              )}
            >
              <input
                type="radio"
                name={groupName}
                value={name}
                checked={checked}
                onChange={() => onChoose(name)}
                className="sr-only"
              />
              <PackPreview name={name} />
              <span className="flex items-center justify-center gap-1 pb-1">
                {checked ? (
                  <Check aria-hidden="true" className="size-4 shrink-0" />
                ) : null}
                {label}
              </span>
            </label>
          );
        })}
      </div>
    </fieldset>
  );
}

/**
 * 팩의 작은 미리보기다. 팩의 속성을 단 상자라 그 팩의 값으로 그려진다. 글자색과 크기는 바깥에서 계산된 값이 상속되므로 여기서 다시
 * 단다. 유리는 흐리지 않고 불투명한 면으로 그린다.
 */
function PackPreview({ name }: { name: ThemePackName }) {
  return (
    <span
      aria-hidden="true"
      data-theme-pack={name}
      className="flex flex-col gap-1.5 rounded-lg border border-border bg-background backdrop-waves p-2 text-sm font-normal text-foreground"
    >
      <span className="self-start rounded-md bg-card px-2 py-1 shadow-card">
        안녕
      </span>
      <span className="self-end rounded-md bg-primary px-2 py-1 text-primary-foreground">
        반가워
      </span>
      <span className="glass mt-1 h-5 rounded-full [--glass-filter:none] [--glass-opacity:100%]" />
    </span>
  );
}

function BrightnessPicker() {
  const groupName = useId();
  const { theme, setTheme } = useTheme();
  // 서버와 hydration 동안은 저장된 밝기를 모르므로 라디오를 고르지 않은 채 둔다.
  const mounted = useSyncExternalStore(
    subscribeNothing,
    () => true,
    () => false,
  );
  return (
    <fieldset>
      <legend className="pb-2 text-base font-semibold">화면 밝기</legend>
      <div className="flex flex-wrap gap-2">
        {BRIGHTNESS.map((option) => {
          const checked = mounted && theme === option.value;
          return (
            <label
              key={option.value}
              className={cn(
                "relative flex h-(--control-height) cursor-pointer items-center gap-1 rounded-md border bg-card px-control-x-md text-sm has-focus-visible:control-focus",
                SETTINGS_BUTTON,
                checked ? "border-primary font-medium" : "border-border",
              )}
            >
              <input
                type="radio"
                name={groupName}
                value={option.value}
                checked={checked}
                onChange={() => setTheme(option.value)}
                className="sr-only"
              />
              {checked ? (
                <Check aria-hidden="true" className="size-4 shrink-0" />
              ) : null}
              {option.label}
            </label>
          );
        })}
      </div>
    </fieldset>
  );
}

function TransparencySwitch() {
  const id = useId();
  const { transparency, reduceTransparency } = useAppearance();
  // 기기 설정은 화면의 스위치와 상관없이 CSS 가 바로 따른다. 여기서는 왜 비치지 않는지만 알린다.
  const byDevice = useMediaQuery("(prefers-reduced-transparency: reduce)");
  return (
    <div className="space-y-2">
      <div className="flex min-h-11 items-center justify-between gap-4">
        <Label htmlFor={id} className="text-base font-semibold">
          투명도 줄이기
        </Label>
        <Switch
          id={id}
          aria-describedby={byDevice ? `${id}-device` : undefined}
          checked={transparency.shown}
          onCheckedChange={reduceTransparency}
        />
      </div>
      {byDevice ? (
        <p id={`${id}-device`} className="text-sm text-muted-foreground">
          기기 설정으로 이미 줄이고 있어요.
        </p>
      ) : null}
      {transparency.failed ? (
        <Notice variant="error" role="alert">
          저장하지 못했어요. 다시 눌러 주세요.
        </Notice>
      ) : null}
    </div>
  );
}
