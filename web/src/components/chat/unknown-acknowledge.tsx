"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import type { ConnectorAction } from "@/lib/connector-action";
import { acknowledgeConnectorAction } from "@/lib/connector-action-acknowledge";

/** 일반 승인 카드가 결과를 모르는 줄에 보이는 안내다. */
export const UNKNOWN_ACTION_NOTICE =
  "실행했는지 알 수 없어요. 그 서비스에서 확인한 뒤 「확인했어요」를 눌러 주세요. 다시 실행하지 않아요.";

/** 원고 저장 카드가 결과를 모르는 줄에 보이는 안내다. */
export const UNKNOWN_DRAFT_NOTICE =
  "임시저장했는지 확인하지 못했어요. 블로그의 임시저장 글에서 직접 확인한 뒤 「확인했어요」를 눌러 주세요.";

/** 결과를 모르는 승인 줄 가운데 주인이 아직 확인하지 않아 기다림으로 세는 줄인가. */
export function awaitingAcknowledge(
  action: Pick<ConnectorAction, "status" | "acknowledgedAt">,
) {
  return action.status === "UNKNOWN" && !action.acknowledgedAt;
}

/**
 * 결과를 모르는 승인 카드의 「확인했어요」 단추다. 동작은 `docs/features/connectors/connector-policy/README.md` 의 「화면」 이 갖는다.
 *
 * <p>누르면 확인 요청을 보내고 성공하면 바뀐 줄을 `onChanged` 에 넘긴다. 상태는 `UNKNOWN` 그대로이고 확인 시각만 찬다.
 * 실패하면 오류를 보이고 `null` 을 넘겨 목록을 다시 읽게 한다. `notice` 가 있으면 단추 위에 경고로 보인다.
 */
export function UnknownAcknowledge({
  actionId,
  notice,
  testId,
  onChanged,
}: {
  actionId: string;
  notice?: string;
  testId: string;
  onChanged(next: ConnectorAction | null): void;
}) {
  const [sending, setSending] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function acknowledge() {
    if (sending) return;
    setSending(true);
    setError(null);
    const result = await acknowledgeConnectorAction(actionId);
    setSending(false);
    if (result.ok) return onChanged(result.data);
    setError(result.message);
    onChanged(null);
  }

  return (
    <>
      {notice ? (
        <Notice variant="warning" role="status">
          {notice}
        </Notice>
      ) : null}
      <div>
        <Button
          size="sm"
          variant="outline"
          data-testid={testId}
          loading={sending}
          onClick={() => void acknowledge()}
        >
          확인했어요
        </Button>
      </div>
      {error ? (
        <Notice variant="error" role="alert">
          {error}
        </Notice>
      ) : null}
    </>
  );
}
