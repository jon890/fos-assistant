import {
  ONBOARDING_VISIT_KEY,
  readOnboarding,
  visitOnboarding,
  type OnboardingView,
} from "@/lib/user-profile";

/** 온보딩 진행 응답을 읽는다. 실패하면 `null` 이다. */
export async function readOnboardingView(
  request: () => Promise<Response> = readOnboarding,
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

function forgetVisit() {
  try {
    sessionStorage.removeItem(ONBOARDING_VISIT_KEY);
  } catch {
    // 표시를 지우지 못하면 다음 새 탭에서 다시 센다.
  }
}

/**
 * 이 탭에서 보낸 접속 요청이다. 개발 모드에서 effect 가 두 번 돌아도 접속을 두 번 세거나 첫 결과를 버리지 않게 같은 요청을 나눠 쓴다.
 */
let pendingVisit: Promise<OnboardingView | null> | null = null;
/** 마지막 접속 요청이다. 끝난 뒤에도 남아 「내 프로필」 이 접속이 끝났는지 기다릴 수 있다. */
let latestVisit: Promise<unknown> = Promise.resolve();

/**
 * 접속 한 번에 `visit` 을 한 번 부른다. 같은 탭의 새로 고침은 `sessionStorage` 표시가 남아 횟수를 올리지 않는 읽기만 한다
 * (사용자 프로필 스펙 DECISION24).
 */
export function visitOnce(): Promise<OnboardingView | null> {
  if (pendingVisit) return pendingVisit;
  if (!firstVisitInTab()) return readOnboardingView();
  pendingVisit = readOnboardingView(visitOnboarding).then((view) => {
    pendingVisit = null;
    // 세지 못했으면 다음 새로 고침이 다시 세게 한다.
    if (view === null) forgetVisit();
    return view;
  });
  latestVisit = pendingVisit;
  return pendingVisit;
}

/**
 * 이 탭의 접속 요청이 끝나기를 기다린다. 기억이 없는 새 사용자는 접속이 처음 나누기를 끝내 프로필을 켜므로,
 * 접속보다 먼저 읽은 프로필이 꺼져 보이면 이것을 기다린 뒤 다시 읽는다.
 */
export function visitSettled(): Promise<void> {
  return latestVisit.then(
    () => undefined,
    () => undefined,
  );
}
