import type { components } from "@/lib/contracts/generated/control-plane";

export type BriefingConnector = components["schemas"]["Connector"];
export type BriefingSetting = components["schemas"]["BriefingSetting"];
export type BriefingWebService = components["schemas"]["BriefingWebService"];
export type BriefingWebServiceRequest =
  components["schemas"]["BriefingWebServiceRequest"];

/** 브리핑이 내 브라우저로 읽을 웹 서비스를 더한다. 바뀐 설정 전체가 온다. */
export function addBriefingWebService(
  input: BriefingWebServiceRequest,
): Promise<Response> {
  return fetch("/api/briefing/web-services", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(input),
  });
}

/** 그 웹 서비스의 켜짐이나 읽을 것을 바꾼다. 준 칸만 바꾼다. */
export function updateBriefingWebService(
  id: string,
  patch: { enabled?: boolean; read?: string },
): Promise<Response> {
  return fetch(`/api/briefing/web-services/${encodeURIComponent(id)}`, {
    method: "PATCH",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(patch),
  });
}

/** 그 웹 서비스와 읽을 것을 지운다. */
export function deleteBriefingWebService(id: string): Promise<Response> {
  return fetch(`/api/briefing/web-services/${encodeURIComponent(id)}`, {
    method: "DELETE",
  });
}

export function fetchBriefing(): Promise<Response> {
  return fetch("/api/briefing", { cache: "no-store" });
}

/** 예정 시각을 기다리지 않고 한 번 돌린다. */
export function runBriefingNow(): Promise<Response> {
  return fetch("/api/briefing/runs", { method: "POST" });
}

export function saveBriefing(
  input: Pick<BriefingSetting, "enabled" | "time">,
): Promise<Response> {
  return fetch("/api/briefing", {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(input),
  });
}

export function saveBriefingConnector(
  connectorId: string,
  enabled: boolean,
): Promise<Response> {
  return fetch(`/api/briefing/connectors/${encodeURIComponent(connectorId)}`, {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ enabled }),
  });
}

/** 브리핑 전체 지침을 바꾼다. 빈 글은 비우기다. */
export function saveBriefingInstruction(
  instruction: string,
): Promise<Response> {
  return fetch("/api/briefing/instruction", {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ instruction }),
  });
}

/** 그 서비스의 브리핑 지침을 바꾼다. 빈 글은 비우기다. */
export function saveBriefingConnectorInstruction(
  connectorId: string,
  instruction: string,
): Promise<Response> {
  return fetch(
    `/api/briefing/connectors/${encodeURIComponent(connectorId)}/instruction`,
    {
      method: "PUT",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ instruction }),
    },
  );
}
