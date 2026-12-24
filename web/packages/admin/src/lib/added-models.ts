import {
  getGroupModelTiers,
  saveGroupTiers,
  type PersonalCategory,
} from "@fos/shared/lib/model-tiers.ts";

/** 범주 하나에 둘 수 있는 이름 수다. Control Plane 이 저장할 때 다시 본다 */
export const ADDED_MODELS_MAX = 20;

export type AddedModelsResult =
  | { ok: true; category: PersonalCategory }
  /** `UNREAD` 는 저장은 됐지만 바뀐 설정을 다시 읽지 못한 것이다 */
  | { ok: false; reason: "REJECTED" | "FAILED" | "UNREAD" };

/**
 * 추가한 모델 이름만 바로 저장하고, 서버가 만든 표시 이름과 강도가 든 범주를 돌려준다. 이름의 형식은 서버만 안다.
 *
 * <p>저장 API 가 단계표 전체를 받으므로 지금 저장된 값을 다시 읽어 함께 보낸다. 화면에서 고치던 단계는 보내지 않는다.
 * 읽고 보내는 사이에 단계가 저장되면 옛 단계로 덮으므로, 부르는 쪽이 단계 저장과 겹치지 않게 막는다.
 */
export async function changeAddedModels(
  categoryId: string,
  change: (names: readonly string[]) => string[],
): Promise<AddedModelsResult> {
  const before = await getGroupModelTiers();
  const stored = before.ok
    ? findCategory(before.data.personal, categoryId)
    : null;
  if (!before.ok || stored === null) return { ok: false, reason: "FAILED" };
  const saved = await saveGroupTiers(
    before.data.tiers,
    before.data.groupDefaultTier,
    {
      personal: {
        [categoryId]: {
          enabled: stored.enabled,
          tiers: stored.tiers,
          addedModels: change(stored.addedModels),
        },
      },
    },
  );
  if (!saved.ok)
    return { ok: false, reason: saved.status === 400 ? "REJECTED" : "FAILED" };
  const after = await getGroupModelTiers();
  const category = after.ok
    ? findCategory(after.data.personal, categoryId)
    : null;
  return category === null
    ? { ok: false, reason: "UNREAD" }
    : { ok: true, category };
}

function findCategory(
  personal: readonly PersonalCategory[],
  id: string,
): PersonalCategory | null {
  return personal.find((item) => item.id === id) ?? null;
}
