import { useState } from "react";
import {
  approveConnectorAction,
  type ConnectorAction,
} from "@/lib/connector-action";

/** 「모두 승인」 이 다음 건으로 넘어가는 결과다. 그 밖의 결과(실패, 모름, 실행하지 않음)를 만나면 멈춘다. */
const CONTINUE = ["SUCCEEDED", "EXECUTING"];

/**
 * 묶음의 「모두 승인」 을 보낸다.
 *
 * <p>건마다 차례로 승인 요청을 보내고 기간은 싣지 않는다. 요청이 실패하거나, 실행했다고 볼 수 없는 결과가 오면
 * 거기서 멈추고 오류를 남긴다. 보내는 동안 그 묶음의 줄은 `locked` 가 참이다. 앞 건이 끝나 묶음이 한 장으로
 * 바뀌어도 남은 줄의 단추가 막혀 있다.
 */
export function useBulkApproval(
  replace: (next: ConnectorAction) => void,
  reload: () => void,
) {
  const [bulk, setBulk] = useState<{ key: string; actionIds: string[] } | null>(
    null,
  );
  /** 멈춘 묶음의 key 와 오류다. 화면이 오류를 그 묶음이 있는 자리에 보인다 */
  const [error, setError] = useState<{ key: string; message: string } | null>(
    null,
  );

  async function approveAll(key: string, group: ConnectorAction[]) {
    if (bulk) return;
    setBulk({ key, actionIds: group.map((action) => action.actionId) });
    setError(null);
    for (const action of group) {
      const result = await approveConnectorAction(action.actionId, null);
      if (!result.ok) {
        setError({ key, message: result.message });
        reload();
        break;
      }
      replace(result.data);
      if (!CONTINUE.includes(result.data.status)) {
        setError({
          key,
          message:
            "한 건이 끝나지 않아 나머지는 승인하지 않았어요. 남은 건을 확인해 주세요.",
        });
        break;
      }
    }
    setBulk(null);
  }

  return {
    bulkKey: bulk?.key ?? null,
    locked: (actionId: string) => bulk?.actionIds.includes(actionId) ?? false,
    error: error?.message ?? null,
    errorKey: error?.key ?? null,
    clearError: () => setError(null),
    approveAll,
  };
}
