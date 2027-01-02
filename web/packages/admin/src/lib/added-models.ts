import {
  changeAddedModel,
  getGroupModelTiers,
  type AddedModelChange,
  type PersonalCategory,
} from "@fos/shared/lib/model-tiers.ts";

/** 범주 하나에 둘 수 있는 이름 수다. Control Plane 이 저장할 때 다시 본다 */
export const ADDED_MODELS_MAX = 20;

export type AddedModelResult =
  | { ok: true; category: PersonalCategory }
  /** `UNREAD` 는 저장은 됐지만 바뀐 설정을 다시 읽지 못한 것이다 */
  | { ok: false; reason: UnusableModel | "REJECTED" | "FAILED" | "UNREAD" };

/** 이름은 맞지만 개인 구독에서 쓸 수 없는 모델이라고 서버가 답한 오류 코드다 */
type UnusableModel = "MODEL_NO_IMAGE_INPUT" | "MODEL_NO_TEXT_OUTPUT";

const isUnusable = (code: string | undefined): code is UnusableModel =>
  code === "MODEL_NO_IMAGE_INPUT" || code === "MODEL_NO_TEXT_OUTPUT";

/**
 * 모델 이름 하나만 바로 추가하거나 지우고, 서버가 만든 표시 이름과 강도가 든 범주를 돌려준다. 이름의 형식은 서버만 안다.
 * 단계표와 다른 이름은 보내지 않아, 그사이 다른 관리자가 저장한 값을 덮지 않는다.
 */
export async function saveAddedModel(
  categoryId: string,
  change: AddedModelChange,
  model: string,
): Promise<AddedModelResult> {
  const saved = await changeAddedModel(categoryId, change, model);
  if (!saved.ok && isUnusable(saved.code))
    return { ok: false, reason: saved.code };
  if (!saved.ok)
    return { ok: false, reason: saved.status === 400 ? "REJECTED" : "FAILED" };
  const after = await getGroupModelTiers();
  const category = after.ok
    ? after.data.personal.find((item) => item.id === categoryId)
    : undefined;
  return category === undefined
    ? { ok: false, reason: "UNREAD" }
    : { ok: true, category };
}
