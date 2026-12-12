import type { components } from "@/lib/contracts/generated/control-plane";

export type BriefingConnector = components["schemas"]["Connector"];
export type BriefingSetting = components["schemas"]["BriefingSetting"];

export function fetchBriefing(): Promise<Response> {
  return fetch("/api/briefing", { cache: "no-store" });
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
