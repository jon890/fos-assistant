/**
 * 아바타 팩 하나의 소개다(docs/features/chat/assistant-avatars/design.md 의 「팩」).
 *
 * <p>팩은 `packs/<이름>/` 폴더 하나다. `pack.ts` 가 이 값을 `avatarPack` 으로, `figure.tsx` 가 그림을 `Figure` 로 내보내고
 * `figure.css` 가 그 그림의 스타일을 갖는다. 폴더를 더하면 생성기(`web/scripts/generate-avatar-packs.mts`)가 목록과 스타일에 함께 넣는다.
 */
export type AvatarPack = {
  /** 저장하는 이름이다. 폴더 이름과 같고, 계정에 남으므로 나중에 바꾸지 않는다. */
  name: string;
  /** 화면에 보이는 이름이다. */
  label: string;
  /** 고르는 화면에서 이름 아래에 보이는 한 줄 소개다. */
  description: string;
  /** 고르는 목록에서의 순서다. 작은 수가 앞이다. */
  order: number;
};
