import {
  changeUserProfile,
  confirmUserProfileField,
  fetchUserProfile,
  profileErrorOf,
  type ProfileFieldKey,
  type UserProfilePatch,
  type UserProfileView,
} from "@/lib/user-profile";
import {
  draftChanged,
  patchOf,
  type ProfileDrafts,
} from "@/lib/user-profile-draft";

/**
 * 칸 하나를 바꾼 결과다. 실패해도 `view` 가 있으면 그 칸이 화면을 연 뒤 다른 곳(대화, 다른 탭)에서 바뀐 것이고,
 * 화면은 그 새 값으로 칸을 다시 그린다.
 */
export type SaveResult =
  | { ok: true; view: UserProfileView }
  | { ok: false; error: string; view?: UserProfileView };

/** 화면을 연 뒤 그 칸이 바뀌었을 때의 안내다. 사용자가 새 값을 보고 다시 고치게 한다. */
export const STALE_FIELD_TEXT =
  "그사이 이 칸이 다른 곳에서 바뀌었어요. 바뀐 값을 불러왔으니 확인하고 다시 저장해 주세요.";

/** 바뀐 값을 다시 읽어 알린다. 다시 읽지 못하면 안내만 한다. */
async function staleResult(): Promise<SaveResult> {
  const response = await fetchUserProfile().catch(() => null);
  if (!response?.ok) return { ok: false, error: STALE_FIELD_TEXT };
  return {
    ok: false,
    error: STALE_FIELD_TEXT,
    view: (await response.json()) as UserProfileView,
  };
}

async function read(
  response: Response,
  limits: UserProfileView["limits"],
): Promise<SaveResult> {
  if (response.ok)
    return { ok: true, view: (await response.json()) as UserProfileView };
  const payload = (await response
    .clone()
    .json()
    .catch(() => null)) as { code?: string } | null;
  if (payload?.code === "PROFILE_FIELD_CHANGED") return staleResult();
  return { ok: false, error: await profileErrorOf(response, limits) };
}

/**
 * 칸을 바꾸는 `PATCH` 에 화면이 본 그 칸의 값(`expected`)을 함께 보낸다. `PATCH` 는 칸 전체를 바꾸므로, 그사이 비서가 대화로
 * 기념일을 더했는데 옛 화면 값으로 저장하면 새 기념일이 사라진다(rule-68). 서버가 사용자 줄을 잠근 뒤 비교해 다르면
 * `PROFILE_FIELD_CHANGED` 로 거절하고, 화면은 바뀐 값을 불러와 알린다.
 */
function patchWithExpected(
  view: UserProfileView,
  field: ProfileFieldKey,
  patch: UserProfilePatch,
): Promise<Response> {
  return changeUserProfile({
    ...patch,
    expected: { [field]: view[field].value ?? null },
  });
}

async function attempt(
  view: UserProfileView,
  write: () => Promise<Response>,
  failure: string,
): Promise<SaveResult> {
  try {
    return await read(await write(), view.limits);
  } catch {
    return { ok: false, error: failure };
  }
}

/**
 * 칸 하나를 저장한다. 입력이 바뀌었으면 `PATCH`, 그대로인 확인 전 칸이면 그 값으로 확인한다
 * (docs/features/memory/user-profile/design.md 의 「온보딩 진행(PR1)」). 그대로인 확정 칸과 빈 칸은 부르지 않는다.
 */
export async function saveProfileField<K extends ProfileFieldKey>(
  view: UserProfileView,
  field: K,
  draft: ProfileDrafts[K],
): Promise<SaveResult> {
  if (draftChanged(view, field, draft))
    return attempt(
      view,
      () => patchWithExpected(view, field, patchOf(field, draft)),
      "저장하지 못했어요. 잠시 뒤 다시 시도해 주세요.",
    );
  if (view[field].state === "PENDING") return confirmProfileField(view, field);
  return { ok: true, view };
}

/** 칸을 비운다. 기억에서 가져온 값이어도 옛 기억을 되살리지 않는다(스펙 REQ9). */
export function clearProfileField(
  view: UserProfileView,
  field: ProfileFieldKey,
): Promise<SaveResult> {
  return attempt(
    view,
    () => patchWithExpected(view, field, { [field]: null }),
    "비우지 못했어요. 잠시 뒤 다시 시도해 주세요.",
  );
}

/**
 * 확인 전 칸을 그 값으로 확인한다. 확인은 서버의 지금 값을 확정하므로, 화면을 연 뒤 값이 바뀌었으면 사용자가 보지 않은 값을 확인하지 않게
 * 먼저 다시 읽어 비교한다.
 */
export async function confirmProfileField(
  view: UserProfileView,
  field: ProfileFieldKey,
): Promise<SaveResult> {
  const failure = "확인하지 못했어요. 잠시 뒤 다시 시도해 주세요.";
  try {
    const response = await fetchUserProfile();
    if (!response.ok)
      return { ok: false, error: await profileErrorOf(response, view.limits) };
    const fresh = (await response.json()) as UserProfileView;
    if (JSON.stringify(fresh[field]) !== JSON.stringify(view[field]))
      return { ok: false, error: STALE_FIELD_TEXT, view: fresh };
    return await read(await confirmUserProfileField(field), view.limits);
  } catch {
    return { ok: false, error: failure };
  }
}

/** 응답에서 그 칸만 옮긴다. 늦게 온 다른 칸의 응답이 먼저 저장한 칸을 옛 값으로 되돌리지 않게 한다(rule-68). */
export function withField(
  current: UserProfileView,
  next: UserProfileView,
  field: ProfileFieldKey,
): UserProfileView {
  return { ...current, active: next.active, [field]: next[field] };
}
