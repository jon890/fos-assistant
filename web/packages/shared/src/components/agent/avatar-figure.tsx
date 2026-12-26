"use client";

import { type ComponentType, createContext, useContext } from "react";
import type { AvatarFigureProps } from "./avatar-canvas";

/** 아바타 팩 하나의 그림 컴포넌트다 */
export type AvatarFigureComponent = ComponentType<AvatarFigureProps>;

const AvatarFigureContext = createContext<AvatarFigureComponent | null>(null);

/** 사용자가 고른 아바타 팩의 그림을 화면 전체에 알린다. 화면 틀 위의 `AppearanceProvider` 가 준다 */
export const AvatarFigureProvider = AvatarFigureContext.Provider;

/**
 * 고른 아바타 팩으로 그린 캐릭터다. 비서와 에이전트를 그리는 모든 자리가 이 부품을 쓰고 팩의 이름을 보지 않는다
 * (docs/features/chat/assistant-avatars/design.md 의 「그리는 자리」). 로그인 전 화면만 기본 팩의 그림을 바로 쓴다.
 */
export function AvatarFigure(props: AvatarFigureProps) {
  const Figure = useContext(AvatarFigureContext);
  if (Figure === null) throw new Error("AvatarFigureProvider 안에서만 쓴다");
  // oxlint-disable-next-line react/static-components -- 렌더 중에 만든 부품이 아니라 팩 폴더에 선언한 부품 가운데 고른 하나다.
  return <Figure {...props} />;
}
