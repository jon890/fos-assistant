import { DEFAULT_AVATAR_PACK } from "./default-avatar-pack.ts";
import { AVATAR_PACKS, type AvatarPackName } from "./generated/avatar-packs.ts";

/** 목록에 있는 팩의 이름이면 그 이름을, 아니면 `null` 을 준다. */
export function knownAvatarPack(name: unknown): AvatarPackName | null {
  return AVATAR_PACKS.find((pack) => pack.name === name)?.name ?? null;
}

/**
 * 계정에서 읽은 이름으로 보일 팩을 정한다. 고른 적이 없거나, 팩이 목록에서 사라졌거나, 로그인하지 않았거나, 내 정보를 읽지
 * 못했으면 기본 팩이다(docs/features/chat/assistant-avatars/design.md 의 「저장」).
 */
export function shownAvatarPack(
  account: string | null | undefined,
): AvatarPackName {
  return knownAvatarPack(account) ?? DEFAULT_AVATAR_PACK;
}
