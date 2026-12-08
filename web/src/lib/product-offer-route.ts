import type { components } from "@/lib/contracts/generated/control-plane";
import type { ContractFieldsCovered } from "@/lib/contract-fields";
import type { ProductOffer } from "@/lib/product-offer";
import { callControlPlane } from "@/lib/control-plane";
import type { ControlPlaneResult } from "@/lib/control-plane-result";
import {
  connectorActionResponse,
  invalidConnectorActionRequest,
} from "@/lib/connector-action-route";
import { safeProductOffer, safeProductOffers } from "@/lib/product-offer";

export { connectorActionResponse as productOfferResponse };
export { invalidConnectorActionRequest as invalidProductOfferRequest };

/**
 * 상품 고르기 카드의 Control Plane 호출이다. 응답은 계약 칸만 옮기고, 모양이 틀려 읽다가 던지면 고정 오류로 돌린다.
 * 오류 문구는 승인 줄과 같은 표(`connector-action-error.ts`)에서 코드로 다시 정한다.
 */
export async function productOfferCall<T>(
  target: string | (() => Promise<ControlPlaneResult<unknown>>),
  kind: "list" | "one",
  init: {
    method?: string;
    body?: unknown;
    headers?: Record<string, string>;
  } = {},
): Promise<ControlPlaneResult<T>> {
  try {
    const result =
      typeof target === "string"
        ? await callControlPlane<unknown>(target, init)
        : await target();
    if (!result.ok) return result;
    const data =
      kind === "list"
        ? safeProductOffers(result.data)
        : safeProductOffer(result.data);
    return { ...result, data: data as T };
  } catch {
    return { ok: false, status: 502, code: "INTERNAL_ERROR", message: "" };
  }
}

type S = components["schemas"];

/** 상품 고르기 카드 화면 타입이 계약의 칸을 모두 받는지 타입 검사가 본다 */
export const PRODUCT_OFFER_CONTRACT_FIELDS: ContractFieldsCovered<
  S["OfferView"],
  ProductOffer
> = {};
