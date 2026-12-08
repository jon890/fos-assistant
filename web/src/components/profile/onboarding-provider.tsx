"use client";

import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from "react";
import { remainingSteps, type ProfileFieldKey } from "@/lib/user-profile";
import { OnboardingDialog } from "./onboarding-dialog";
import { readOnboardingView, visitOnce } from "./onboarding-visit";

type OnboardingState = {
  /** 대화 화면 위 「프로필 채우기 이어 하기」 띠를 보일지다. */
  banner: boolean;
  /** 띠를 눌렀을 때 남은 단계부터 연다. */
  resume(): void;
};

const OnboardingContext = createContext<OnboardingState>({
  banner: false,
  resume: () => {},
});

export function useOnboarding(): OnboardingState {
  return useContext(OnboardingContext);
}

/**
 * 사용자 프로필 온보딩의 접속 판정과 창, 띠 상태다(docs/features/memory/user-profile/design.md 의 「온보딩 진행(PR1)」).
 *
 * <p>접속 한 번에 `visit` 을 한 번 부르고 `autoOpen` 이면 남은 단계부터 창을 띄운다. 접속은 로그인하거나 앱을 새로 연 것이고,
 * 같은 탭의 새로 고침은 `sessionStorage` 표시가 남아 세지 않는다(스펙 DECISION24). 표시가 있으면 횟수를 올리지 않는 읽기로
 * 띠만 정한다. 처음 나누기가 끝나지 않은 사용자(`active=false`)는 서버가 띄우지도 띠를 보이지도 않는다.
 */
export function OnboardingProvider({
  enabled,
  children,
}: {
  enabled: boolean;
  children: ReactNode;
}) {
  const [banner, setBanner] = useState(false);
  const [steps, setSteps] = useState<ProfileFieldKey[] | null>(null);

  useEffect(() => {
    if (!enabled) return;
    let stale = false;
    void visitOnce().then((view) => {
      if (view === null || stale) return;
      if (view.autoOpen && remainingSteps(view).length > 0) {
        setSteps(remainingSteps(view));
        setBanner(false);
        return;
      }
      setBanner(view.banner);
    });
    return () => {
      stale = true;
    };
  }, [enabled]);

  const resume = useCallback(() => {
    void readOnboardingView().then((view) => {
      const remaining = view ? remainingSteps(view) : [];
      if (remaining.length > 0) setSteps(remaining);
      else setBanner(false);
    });
  }, []);

  const close = useCallback(() => {
    setSteps(null);
    // 남은 단계가 있으면 띠로 이어 하게 한다. 모두 끝냈으면 띠가 사라진다.
    void readOnboardingView().then((view) => setBanner(view?.banner ?? false));
  }, []);

  const value = useMemo(() => ({ banner, resume }), [banner, resume]);
  return (
    <OnboardingContext.Provider value={value}>
      {children}
      {steps ? <OnboardingDialog steps={steps} onClose={close} /> : null}
    </OnboardingContext.Provider>
  );
}
