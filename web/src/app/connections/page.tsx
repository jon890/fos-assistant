import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { ConnectorCatalog } from "@/components/connector/connector-catalog";
import { connectionFilterOf } from "@/lib/connection-filter";

/**
 * 「외부 서비스 연결」 화면이다. 연결한 플러그인과 저장한 로그인을 한 목록으로 보고 끊는다. 새 연결은 대화에서 한다
 * (chat-service-connection spec REQ4). 에이전트 번호를 읽지 않는다(single-chat-ui spec DECISION54).
 * 필터는 주소의 `filter` 로 받고 모르는 값은 전체로 읽는다.
 */
export default async function ConnectionsPage({
  searchParams,
}: {
  searchParams: Promise<{ filter?: string | string[] }>;
}) {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  const { filter } = await searchParams;
  return <ConnectorCatalog filter={connectionFilterOf(filter)} />;
}
