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
