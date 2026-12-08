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
  path: string,
  kind: "list" | "one",
  init: {
    method?: string;
    body?: unknown;
    headers?: Record<string, string>;
  } = {},
): Promise<ControlPlaneResult<T>> {
  try {
    const result = await callControlPlane<unknown>(path, init);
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
