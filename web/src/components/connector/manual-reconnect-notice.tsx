import { Notice } from "@/components/ui/notice";
import type { ConnectionAuth } from "@/lib/connection-oauth";

/**
 * 직접 입력한 연결의 값을 옮기지 못해 다시 연결이 필요하다는 안내다.
 * 단추 연결의 같은 표시는 단추 연결 영역이 보인다(docs/features/platform/user-secret-store/design.md).
 */
export function ManualReconnectNotice({ auth }: { auth: ConnectionAuth }) {
  if (auth.method !== "manual" || !auth.reconnectRequired) return null;
  return (
    <Notice variant="warning" role="status">
      저장해 둔 연결 값을 옮기지 못했어요. 값을 다시 넣어 연결해 주세요.
    </Notice>
  );
}
