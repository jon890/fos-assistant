import {
  changeUserProfile,
  confirmUserProfileField,
  fetchUserProfile,
  profileErrorOf,
  type ProfileFieldKey,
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

async function read(
  response: Response,
  limits: UserProfileView["limits"],
): Promise<SaveResult> {
  if (!response.ok)
    return { ok: false, error: await profileErrorOf(response, limits) };
  return { ok: true, view: (await response.json()) as UserProfileView };
}

/**
 * 쓰기 직전에 프로필을 다시 읽어 그 칸이 화면의 값과 같은지 본다. `PATCH` 는 칸 전체를 바꾸므로, 그사이 비서가 대화로 기념일을
 * 더했는데 옛 화면 값으로 저장하면 새 기념일이 사라진다(rule-68). 다르면 쓰지 않고 새 값을 돌려준다.
 * 다시 읽은 뒤 쓰기까지의 짧은 틈은 남는다. 서버에 버전 조건을 두지 않고 화면에서 막는 범위다.
 */
async function changedElsewhere(
  view: UserProfileView,
  field: ProfileFieldKey,
): Promise<SaveResult | null> {
  const response = await fetchUserProfile();
  if (!response.ok)
    return { ok: false, error: await profileErrorOf(response, view.limits) };
  const fresh = (await response.json()) as UserProfileView;
  if (JSON.stringify(fresh[field]) === JSON.stringify(view[field])) return null;
  return { ok: false, error: STALE_FIELD_TEXT, view: fresh };
}

async function guarded(
  view: UserProfileView,
  field: ProfileFieldKey,
  write: () => Promise<Response>,
  failure: string,
): Promise<SaveResult> {
  try {
    const stale = await changedElsewhere(view, field);
    if (stale) return stale;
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
  const failure = "저장하지 못했어요. 잠시 뒤 다시 시도해 주세요.";
  if (draftChanged(view, field, draft))
    return guarded(
      view,
      field,
      () => changeUserProfile(patchOf(field, draft)),
      failure,
    );
  if (view[field].state === "PENDING")
    return guarded(view, field, () => confirmUserProfileField(field), failure);
  return { ok: true, view };
}

/** 칸을 비운다. 기억에서 가져온 값이어도 옛 기억을 되살리지 않는다(스펙 REQ9). */
export function clearProfileField(
  view: UserProfileView,
  field: ProfileFieldKey,
): Promise<SaveResult> {
  return guarded(
    view,
    field,
    () => changeUserProfile({ [field]: null }),
    "비우지 못했어요. 잠시 뒤 다시 시도해 주세요.",
  );
}

/** 확인 전 칸을 그 값으로 확인한다. */
export function confirmProfileField(
  view: UserProfileView,
  field: ProfileFieldKey,
): Promise<SaveResult> {
  return guarded(
    view,
    field,
    () => confirmUserProfileField(field),
    "확인하지 못했어요. 잠시 뒤 다시 시도해 주세요.",
  );
}

/** 응답에서 그 칸만 옮긴다. 늦게 온 다른 칸의 응답이 먼저 저장한 칸을 옛 값으로 되돌리지 않게 한다(rule-68). */
export function withField(
  current: UserProfileView,
  next: UserProfileView,
  field: ProfileFieldKey,
): UserProfileView {
  return { ...current, active: next.active, [field]: next[field] };
}
