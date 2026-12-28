import { describeFailure } from "../components/error-message.ts";
import type { components } from "../../build/contracts/control-plane.ts";

/** ChatGPT 의 Thinking 슬라이더 칸이다. 이 차례로 그린다(ADR-20261101 / model-setting). */
export type ModelTierCode = components["schemas"]["ModelTier"];

/** 칸 이름은 옮기지 않고 ChatGPT 의 이름을 그대로 쓴다. */
export const MODEL_TIER_LABELS: Record<ModelTierCode, string> = {
  INSTANT: "Instant",
  MEDIUM: "Medium",
  HIGH: "High",
  EXTRA_HIGH: "Extra High",
  PRO: "Pro",
};

/** 지난 단계 이름이다. 실행 기록과 사용량은 그때 고른 이름을 그대로 갖는다. */
const LEGACY_TIER_LABELS: Record<string, string> = {
  FAST: "빠르게",
  BALANCED: "균형",
  DEEP: "깊게",
};

/** 실행 기록에 남은 단계 이름을 화면 이름으로 바꾼다. 모르는 이름은 그대로 보인다. */
export function recordedTierLabel(tier: string): string {
  return (
    MODEL_TIER_LABELS[tier as ModelTierCode] ?? LEGACY_TIER_LABELS[tier] ?? tier
  );
}
export type ModelSelectionMode = "TIER";

export type ModelTier = components["schemas"]["Tier"];

/** 관리자 화면에 보이는 모델 이름이다. 읽기 쉬운 이름과 원래 이름을 함께 보이고, 둘이 같거나 이름이 없으면 원래 이름만 보인다 */
export function modelNameWithId(label: string | null, id: string): string {
  return label === null || label === id ? id : `${label} (${id})`;
}

/**
 * 단계를 고르는 곳에 보이는 `<모델> · <강도>` 다. 강도가 비면 모델만이고, 모델이 비면 null 이다.
 * 서버가 보일 이름을 함께 보내면 그 이름을 쓰고, 없으면 모델 id 를 그대로 보인다.
 * 강도는 저장된 값을 그대로 보인다.
 */
export function tierModelLine(
  tier: Pick<ModelTier, "model" | "reasoningEffort"> &
    Partial<Pick<ModelTier, "modelLabel">>,
): string | null {
  if (tier.model === null) return null;
  const name = tier.modelLabel ?? tier.model;
  return tier.reasoningEffort === null
    ? name
    : `${name} · ${tier.reasoningEffort}`;
}

/**
 * 입력창에서 고르는 범주 하나다. `id` 가 null 이면 공용 범주다.
 * `available` 이 거짓이면 대화가 고른 범주를 토큰이 없어 쓸 수 없다. 고른 상태로만 보이고 다시 고를 수 없다.
 * `defaultTier` 는 단계가 빈 대화가 이 범주에서 도는 단계다.
 */
export type ModelCategory = components["schemas"]["Category"];

/** 고를 수 있는 단계와 범주다. 범주는 공용 범주가 맨 앞이고, `selectedCategory` 가 null 이면 공용 범주에서 돈다 */
export type ModelTiers = components["schemas"]["ModelTierOptions"];

type RequestResult<T> =
  | { ok: true; data: T }
  /** `status` 와 `code` 는 서버가 답한 HTTP 상태와 오류 코드다. 답을 받지 못했으면 없다 */
  | { ok: false; message: string; status?: number; code?: string };

/** 오류 응답의 code 다. 본문이 우리 오류 모양이 아니면 없다 */
async function errorCodeOf(response: Response): Promise<string | undefined> {
  try {
    const payload = (await response.json()) as { code?: unknown } | null;
    return typeof payload?.code === "string" ? payload.code : undefined;
  } catch {
    return undefined;
  }
}

async function request<T>(
  path: string,
  init?: RequestInit,
): Promise<RequestResult<T | null>> {
  try {
    const response = await fetch(path, { cache: "no-store", ...init });
    if (!response.ok) {
      const code = await errorCodeOf(response.clone());
      return {
        ok: false,
        message: await describeFailure(response),
        status: response.status,
        ...(code === undefined ? {} : { code }),
      };
    }
    if (response.status === 204) return { ok: true, data: null };
    return { ok: true, data: (await response.json()) as T };
  } catch {
    return { ok: false, message: "요청을 처리하지 못했어요." };
  }
}

export async function getModelTiers(
  agentCode: string,
  conversationId: string | null = null,
): Promise<RequestResult<ModelTiers>> {
  const query = new URLSearchParams({ agentCode });
  if (conversationId !== null) query.set("conversationId", conversationId);
  const result = await request<ModelTiers>(
    `/api/chat/model-tiers?${query.toString()}`,
  );
  return result.ok && result.data !== null
    ? {
        ok: true,
        data: {
          ...result.data,
          categories: result.data.categories ?? [],
          selectedCategory: result.data.selectedCategory ?? null,
        },
      }
    : {
        ok: false,
        message: result.ok ? "단계를 읽지 못했어요." : result.message,
      };
}

export type PersonalCategory = components["schemas"]["PersonalCategoryView"];
export type AddedModelChange = components["schemas"]["AddedModelChange"];
export type GroupModelTiers = components["schemas"]["GroupModelTiers"];

/** 저장 본문의 공용 이름과 개인 구독 범주다. 빈 이름은 이름을 지운다 */
export type GroupCategoryChanges = {
  sharedName: string;
  personal: Record<string, { enabled: boolean; tiers: readonly ModelTier[] }>;
};

/** 관리자가 고칠 그룹의 단계 정의다. 에이전트 없이 읽고, provider 를 비운 단계는 비운 채 온다. */
export async function getGroupModelTiers(): Promise<
  RequestResult<GroupModelTiers>
> {
  const result = await request<GroupModelTiers>("/api/admin/model-tiers");
  return result.ok && result.data !== null
    ? {
        ok: true,
        data: {
          ...result.data,
          groupDefaultCategory: result.data.groupDefaultCategory ?? null,
          sharedName: result.data.sharedName ?? null,
          nameSource: result.data.nameSource ?? null,
          providersRead: result.data.providersRead ?? false,
          personal: result.data.personal ?? [],
        },
      }
    : {
        ok: false,
        message: result.ok ? "단계를 읽지 못했어요." : result.message,
      };
}

/** 그룹 기본은 범주와 단계를 한 쌍으로 보낸다. 범주가 null 이면 공용 범주다. */
export async function saveGroupTiers(
  tiers: readonly ModelTier[],
  groupDefault: { category: string | null; tier: ModelTierCode | null },
  changes?: GroupCategoryChanges,
): Promise<RequestResult<null>> {
  return request("/api/chat/model-tiers/group", {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({
      tiers,
      defaultTier: groupDefault.tier,
      defaultCategory: groupDefault.category,
      ...changes,
    }),
  });
}

/**
 * 대화의 범주와 단계를 저장한다. `category` 가 빈 글이면 공용 범주다.
 * 범주를 바꾸면 서버가 바꾼 범주에서 이어 쓸 단계를 정한다.
 */
export function saveConversationTier<T>(
  conversationId: string,
  mode: "TIER",
  tier: ModelTierCode | null,
  category: string,
): Promise<RequestResult<T>> {
  return request<T>(`/api/chat/conversations/${conversationId}/model-tier`, {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ mode, tier, category }),
  }).then((result) =>
    result.ok && result.data !== null
      ? { ok: true, data: result.data }
      : {
          ok: false,
          message: result.ok ? "단계를 저장하지 못했어요." : result.message,
        },
  );
}

/** 관리자가 개인 구독 범주에 모델 이름 하나만 추가하거나 지운다. 단계표와 다른 이름은 그대로 남는다. */
export function changeAddedModel(
  categoryId: string,
  change: AddedModelChange,
  model: string,
): Promise<RequestResult<null>> {
  return request(
    `/api/admin/model-tiers/personal/${encodeURIComponent(categoryId)}/added-models`,
    {
      method: "PATCH",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ change, model }),
    },
  );
}
