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
import {
  ONBOARDING_VISIT_KEY,
  readOnboarding,
  remainingSteps,
  visitOnboarding,
  type OnboardingView,
  type ProfileFieldKey,
} from "@/lib/user-profile";
import { OnboardingDialog } from "./onboarding-dialog";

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

async function readView(
  request: () => Promise<Response>,
): Promise<OnboardingView | null> {
  try {
    const response = await request();
    return response.ok ? ((await response.json()) as OnboardingView) : null;
  } catch {
    return null;
  }
}

/** 이 탭에서 접속을 처음 세는지 정하고 표시를 남긴다. 저장소를 쓸 수 없으면 세지 않는다. */
function firstVisitInTab(): boolean {
  try {
    if (sessionStorage.getItem(ONBOARDING_VISIT_KEY) !== null) return false;
    sessionStorage.setItem(ONBOARDING_VISIT_KEY, "1");
    return true;
  } catch {
    return false;
  }
}

/**
 * 이 탭에서 보낸 접속 요청이다. 개발 모드에서 effect 가 두 번 돌아도 접속을 두 번 세거나 첫 결과를 버리지 않게 같은 요청을 나눠 쓴다.
 */
let pendingVisit: Promise<OnboardingView | null> | null = null;

function visitOnce(): Promise<OnboardingView | null> {
  if (pendingVisit) return pendingVisit;
  if (!firstVisitInTab()) return readView(readOnboarding);
  pendingVisit = readView(visitOnboarding).then((view) => {
    pendingVisit = null;
    // 세지 못했으면 다음 새로 고침이 다시 세게 한다.
    if (view === null) forgetVisit();
    return view;
  });
  return pendingVisit;
}

function forgetVisit() {
  try {
    sessionStorage.removeItem(ONBOARDING_VISIT_KEY);
  } catch {
    // 표시를 지우지 못하면 다음 새 탭에서 다시 센다.
  }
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
    void readView(readOnboarding).then((view) => {
      const remaining = view ? remainingSteps(view) : [];
      if (remaining.length > 0) setSteps(remaining);
      else setBanner(false);
    });
  }, []);

  const close = useCallback(() => {
    setSteps(null);
    // 남은 단계가 있으면 띠로 이어 하게 한다. 모두 끝냈으면 띠가 사라진다.
    void readView(readOnboarding).then((view) =>
      setBanner(view?.banner ?? false),
    );
  }, []);

  const value = useMemo(() => ({ banner, resume }), [banner, resume]);
  return (
    <OnboardingContext.Provider value={value}>
      {children}
      {steps ? <OnboardingDialog steps={steps} onClose={close} /> : null}
    </OnboardingContext.Provider>
  );
}
