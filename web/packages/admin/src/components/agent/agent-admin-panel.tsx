"use client";

import { useState } from "react";
import { AgentForm } from "../admin/agent-form.tsx";
import { AgentList } from "../admin/agent-list.tsx";
import { describeAdminError } from "@fos/shared/components/error-message.ts";
import { Notice } from "@fos/shared/components/ui/notice.tsx";
import { createAdminAgent, fetchAdminAgents } from "../../lib/agent-api.ts";
import { PRIVATE_VISIBILITY, type AdminAgent } from "@fos/shared/lib/agent.ts";

export type { AdminAgent } from "@fos/shared/lib/agent.ts";

type Props = {
  initialAgents: readonly AdminAgent[];
  ownerEmail: string;
  currentUserId: number;
};

async function payload<T>(response: Response): Promise<T> {
  return (await response.json()) as T;
}

export function AgentAdminPanel({
  initialAgents,
  ownerEmail,
  currentUserId,
}: Props) {
  const [agents, setAgents] = useState(initialAgents);
  const [error, setError] = useState<string | null>(null);
  const [creating, setCreating] = useState(false);

  async function reload() {
    const response = await fetchAdminAgents();
    if (!response.ok)
      throw await payload<{ code: string; message: string }>(response);
    setAgents(await payload<AdminAgent[]>(response));
  }

  async function create(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const formElement = event.currentTarget;
    setCreating(true);
    setError(null);
    try {
      const form = new FormData(formElement);
      const response = await createAdminAgent({
        code: form.get("code"),
        name: form.get("name"),
        hermesProfile: form.get("hermesProfile"),
        apiBaseUrl: form.get("apiBaseUrl"),
        costMode: form.get("costMode"),
        credentialScope: form.get("credentialScope"),
        visibility: PRIVATE_VISIBILITY,
        ownerEmail: form.get("ownerEmail"),
      });
      if (response.ok) {
        formElement.reset();
        await reload();
      } else {
        const result = await payload<{ code: string; message: string }>(
          response,
        );
        setError(describeAdminError(result.code, result.message));
      }
    } finally {
      setCreating(false);
    }
  }

  return (
    <div className="mx-auto w-full max-w-4xl">
      <h1 className="mb-6 text-xl font-semibold">에이전트</h1>
      <AgentForm
        ownerEmail={ownerEmail}
        busy={creating}
        creating={creating}
        onCreate={(event) => void create(event)}
      />
      {error ? (
        <Notice variant="error" className="mb-4">
          {error}
        </Notice>
      ) : null}
      <AgentList agents={agents} currentUserId={currentUserId} />
    </div>
  );
}
