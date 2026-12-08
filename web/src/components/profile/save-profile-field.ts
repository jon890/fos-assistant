import {
  changeUserProfile,
  confirmUserProfileField,
  profileErrorOf,
  type ProfileFieldKey,
  type UserProfileView,
} from "@/lib/user-profile";
import {
  draftChanged,
  patchOf,
  type ProfileDrafts,
} from "@/lib/user-profile-draft";

export type SaveResult =
  { ok: true; view: UserProfileView } | { ok: false; error: string };

async function read(response: Response, limits: UserProfileView["limits"]) {
  if (!response.ok)
    return {
      ok: false,
      error: await profileErrorOf(response, limits),
    } as const;
  return {
    ok: true,
    view: (await response.json()) as UserProfileView,
  } as const;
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
  try {
    if (draftChanged(view, field, draft))
      return await read(
        await changeUserProfile(patchOf(field, draft)),
        view.limits,
      );
    if (view[field].state === "PENDING")
      return await read(await confirmUserProfileField(field), view.limits);
    return { ok: true, view };
  } catch {
    return {
      ok: false,
      error: "저장하지 못했어요. 잠시 뒤 다시 시도해 주세요.",
    };
  }
}

/** 칸을 비운다. 기억에서 가져온 값이어도 옛 기억을 되살리지 않는다(스펙 REQ9). */
export async function clearProfileField(
  view: UserProfileView,
  field: ProfileFieldKey,
): Promise<SaveResult> {
  try {
    return await read(await changeUserProfile({ [field]: null }), view.limits);
  } catch {
    return { ok: false, error: "비우지 못했어요. 잠시 뒤 다시 시도해 주세요." };
  }
}

/** 확인 전 칸을 그 값으로 확인한다. */
export async function confirmProfileField(
  view: UserProfileView,
  field: ProfileFieldKey,
): Promise<SaveResult> {
  try {
    return await read(await confirmUserProfileField(field), view.limits);
  } catch {
    return {
      ok: false,
      error: "확인하지 못했어요. 잠시 뒤 다시 시도해 주세요.",
    };
  }
}
