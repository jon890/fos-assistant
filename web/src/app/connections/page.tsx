import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { ConnectorCatalog } from "@/components/connector/connector-catalog";

/** 연결은 이 화면에서만 한다. 에이전트 번호를 읽지 않는다(docs/features/chat/single-chat-ui/spec.md 의 DECISION54). */
export default async function ConnectionsPage() {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  return <ConnectorCatalog />;
}
