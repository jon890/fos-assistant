import type { components } from "@/lib/contracts/generated/control-plane";
import { callConnectorApi } from "@/lib/connector-action";

export type SiteChange = components["schemas"]["SiteChangeView"];
export type SiteChoice = components["schemas"]["SiteChangeRequest"]["choice"];

export const readSiteChanges = (conversationId: string) =>
  callConnectorApi<SiteChange[]>(
    `/api/chat/conversations/${conversationId}/login/site-changes`,
  );

export const chooseSite = (
  conversationId: string,
  cardId: string,
  choice: SiteChoice,
) =>
  callConnectorApi<SiteChange>(
    `/api/chat/conversations/${conversationId}/login/site-changes/${cardId}`,
    { method: "POST", body: { choice } },
  );
