"use client";

import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useLayoutEffect,
  useMemo,
  useState,
} from "react";
import { DEFAULT_AVATAR_PACK } from "@/avatars/default-avatar-pack";
import { AVATAR_FIGURES } from "@/avatars/generated/avatar-figures";
import { AvatarFigureProvider } from "@/components/agent/avatar-figure";
import {
  alignThemePack,
  saveThemePack,
  saveTransparency,
} from "@/lib/appearance-api";
import { createLatestSave, type LatestSaveState } from "@/lib/latest-save";
import type { Appearance } from "@/themes/appearance";
import type { ThemePackName } from "@/themes/generated/theme-packs";

type AppearanceContextValue = {
  pack: LatestSaveState<ThemePackName>;
  choosePack: (name: ThemePackName) => void;
  transparency: LatestSaveState<boolean>;
  reduceTransparency: (reduced: boolean) => void;
  /** 이미 본 저장 실패 알림을 지운다. */
  dismissFailures: () => void;
};

const AppearanceContext = createContext<AppearanceContextValue | null>(null);

function useLatestSave<T>(initial: T, send: (value: T) => Promise<T | null>) {
  const [state, setState] = useState<LatestSaveState<T>>({
    shown: initial,
    previous: null,
    failed: false,
  });
  const [save] = useState(() => createLatestSave(initial, send, setState));
  return [state, save] as const;
}

/**
 * 지금 보이는 팩과 투명도를 갖고 `<html>` 의 속성을 바꾼다(docs/features/platform/ui-redesign/design.md 의 "실패와 일관성").
 *
 * <p>레이아웃은 화면을 옮길 때 다시 그려지지 않아 처음 읽은 값을 계속 준다. 고른 값과 보내는 중인 요청을 화면 틀 위에 두어,
 * "화면 모양" 을 떠났다 돌아와도 고른 팩이 표시되고 저장 중에 떠나도 끝까지 저장된다.
 */
export function AppearanceProvider({
  initial,
  children,
}: {
  /** 레이아웃이 계정과 쿠키에서 읽어 첫 HTML 에 붙인 값이다 */
  initial: Appearance;
  children: React.ReactNode;
}) {
  const [pack, packSave] = useLatestSave(initial.themePack, saveThemePack);
  const [transparency, transparencySave] = useLatestSave(
    initial.reduced,
    saveTransparency,
  );

  // 이 기기의 쿠키가 계정과 다르면 화면이 뜬 뒤 한 번 맞춘다. 처음 읽은 값으로만 정한다. 화면을 옮길 때마다 부르지 않는다.
  const [align] = useState(initial.align);
  useEffect(() => {
    if (align) packSave.align(alignThemePack);
  }, [align, packSave]);

  // 화면을 새로 읽으면 레이아웃이 `<html>` 의 속성을 그때의 계정과 쿠키로 다시 쓸 수 있어, 그 값이 바뀔 때도 보이는 값으로 맞춘다.
  useLayoutEffect(() => {
    document.documentElement.dataset.themePack = pack.shown;
  }, [pack.shown, initial.themePack]);
  useLayoutEffect(() => {
    const { dataset } = document.documentElement;
    if (transparency.shown) dataset.transparency = "reduced";
    else delete dataset.transparency;
  }, [transparency.shown, initial.reduced]);

  const dismissFailures = useCallback(() => {
    packSave.dismiss();
    transparencySave.dismiss();
  }, [packSave, transparencySave]);

  const value = useMemo(
    () => ({
      pack,
      choosePack: packSave.choose,
      transparency,
      reduceTransparency: transparencySave.choose,
      dismissFailures,
    }),
    [pack, packSave, transparency, transparencySave, dismissFailures],
  );
  return (
    <AppearanceContext.Provider value={value}>
      <AvatarFigureProvider value={AVATAR_FIGURES[DEFAULT_AVATAR_PACK]}>
        {children}
      </AvatarFigureProvider>
    </AppearanceContext.Provider>
  );
}

export function useAppearance(): AppearanceContextValue {
  const value = useContext(AppearanceContext);
  if (value === null) throw new Error("AppearanceProvider 안에서만 쓴다");
  return value;
}
