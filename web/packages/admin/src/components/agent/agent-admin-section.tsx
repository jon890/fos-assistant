"use client";

import { useState } from "react";
import { Badge } from "@fos/shared/components/ui/badge.tsx";
import { Button } from "@fos/shared/components/ui/button.tsx";
import { Input } from "@fos/shared/components/ui/input.tsx";
import { Label } from "@fos/shared/components/ui/label.tsx";
import { Notice } from "@fos/shared/components/ui/notice.tsx";
import { Switch } from "@fos/shared/components/ui/switch.tsx";
import { describeAdminError } from "@fos/shared/components/error-message.ts";
import {
  CONNECTOR_REMOVED_NOTICE,
  type AdminAgent,
} from "@fos/shared/lib/agent.ts";
import { updateAdminAgent } from "../../lib/agent-api.ts";

type AgentAction = "enabled" | "address";

type Props = {
  initialAgent: AdminAgent;
  /**
   * 지금 공개 범위다. 「공개와 삭제」 절이 바꾸므로 이 절이 처음 받은 값을 쓰지 않고,
   * 저장할 때마다 이 값을 그대로 보내 그 절의 변경을 되돌리지 않는다.
   */
  visibility: AdminAgent["visibility"];
};

async function payload<T>(response: Response): Promise<T> {
  return (await response.json()) as T;
}

/** 관리자가 에이전트 하나의 실행과 연결 설정을 고친다. */
export function AgentAdminSection({ initialAgent, visibility }: Props) {
  const [agent, setAgent] = useState(initialAgent);
  const [pending, setPending] = useState<AgentAction | null>(null);
  const [error, setError] = useState<string | null>(null);
  const busy = pending !== null;

  async function update(
    changes: Partial<Pick<AdminAgent, "enabled" | "apiBaseUrl">>,
    action: AgentAction,
  ): Promise<void> {
    setPending(action);
    setError(null);
    try {
      const response = await updateAdminAgent(agent.code, {
        enabled: changes.enabled ?? agent.enabled,
        visibility,
        // 공개 범위는 바꾸지 않는다. 주인은 바꿀 수 없다.
        apiBaseUrl: changes.apiBaseUrl,
      });
      if (!response.ok) {
        const result = await payload<{ code: string; message: string }>(
          response,
        );
        setError(describeAdminError(result.code, result.message));
        return;
      }
      setAgent(await payload<AdminAgent>(response));
    } finally {
      setPending(null);
    }
  }

  async function saveAddress(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    await update(
      { apiBaseUrl: String(form.get("apiBaseUrl") ?? "") },
      "address",
    );
  }

  return (
    <section
      aria-label="관리"
      className="mt-8 rounded-md border border-border bg-card p-4"
    >
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h2 className="font-semibold">관리</h2>
          <p className="mt-1 text-sm text-muted-foreground">
            사용 여부와 연결 설정을 고칠 수 있어요.
          </p>
        </div>
        <div className="flex flex-wrap gap-2">
          <Badge variant={agent.enabled ? "success" : "warning"}>
            {agent.enabled ? "사용 중" : "꺼짐"}
          </Badge>
          {/* 수정 응답은 이 표시를 채우지 않으므로 처음 읽은 목록 값을 쓴다. */}
          {initialAgent.connectorRemoved ? (
            <Badge variant="warning">{CONNECTOR_REMOVED_NOTICE}</Badge>
          ) : null}
        </div>
      </div>
      {error ? (
        <Notice variant="error" role="alert" className="mt-4">
          {error}
        </Notice>
      ) : null}
      <form onSubmit={(event) => void saveAddress(event)} className="mt-4">
        <div className="grid gap-1.5">
          <Label htmlFor="agent-api-base-url">에이전트 연결 주소</Label>
          <Input
            id="agent-api-base-url"
            name="apiBaseUrl"
            key={agent.apiBaseUrl}
            defaultValue={agent.apiBaseUrl}
            aria-label={`${agent.name} 에이전트 연결 주소`}
          />
        </div>
        <p className="mt-2 text-xs text-muted-foreground">
          저장하기 전에 이 주소에 연결되는지 확인해 주세요.
        </p>
        <Button
          type="submit"
          size="sm"
          variant="outline"
          disabled={busy}
          loading={pending === "address"}
          loadingText="확인하는 중"
          className="mt-2"
        >
          주소 저장
        </Button>
      </form>
      <div className="mt-4 flex flex-wrap gap-x-2 gap-y-3">
        <Button
          size="sm"
          variant="ghost"
          disabled={busy}
          loading={pending === "enabled"}
          loadingText={agent.enabled ? "중지하는 중" : "켜는 중"}
          onClick={() => void update({ enabled: !agent.enabled }, "enabled")}
        >
          {agent.enabled ? "사용 중지" : "다시 사용"}
        </Button>
      </div>
    </section>
  );
}
