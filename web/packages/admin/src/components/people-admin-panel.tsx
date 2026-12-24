"use client";

import { useState } from "react";
import { PersonForm } from "./admin/person-form.tsx";
import { PersonList } from "./admin/person-list.tsx";
import { describeAdminError } from "@fos/shared/components/error-message.ts";
import { Notice } from "@fos/shared/components/ui/notice.tsx";
import {
  createPerson,
  fetchPeople,
  setPersonEnabled,
} from "../lib/people-api.ts";
import type { Person } from "../lib/people.ts";

type Props = { initialPeople: readonly Person[]; initialReadAt: string };

type Failure = { code: string; message: string };

async function payload<T>(response: Response): Promise<T> {
  return (await response.json()) as T;
}

export function PeopleAdminPanel({ initialPeople, initialReadAt }: Props) {
  const [people, setPeople] = useState(initialPeople);
  const [readAt, setReadAt] = useState(initialReadAt);
  const [error, setError] = useState<string | null>(null);
  /** 도는 요청이다. 누른 단추에만 회전 표시를 두려고 더하기인지 누구를 켜고 끄는지 기억한다. */
  const [pending, setPending] = useState<
    { action: "create" } | { action: "enabled"; id: Person["id"] } | null
  >(null);
  const busy = pending !== null;

  async function reload() {
    const response = await fetchPeople();
    if (!response.ok) throw await payload<Failure>(response);
    setPeople(await payload<Person[]>(response));
    setReadAt(new Date().toISOString());
  }

  async function create(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const formElement = event.currentTarget;
    setPending({ action: "create" });
    setError(null);
    try {
      const form = new FormData(formElement);
      const response = await createPerson({
        email: form.get("email"),
        displayName: form.get("displayName"),
        hermesProfile: form.get("hermesProfile"),
      });
      if (response.ok) {
        formElement.reset();
        await reload();
      } else {
        const result = await payload<Failure>(response);
        setError(describeAdminError(result.code, result.message));
      }
    } finally {
      setPending(null);
    }
  }

  async function changeEnabled(person: Person) {
    setPending({ action: "enabled", id: person.id });
    setError(null);
    try {
      const response = await setPersonEnabled(person.id, !person.enabled);
      if (response.ok) await reload();
      else {
        const result = await payload<Failure>(response);
        setError(describeAdminError(result.code, result.message));
      }
    } finally {
      setPending(null);
    }
  }

  return (
    <div className="mx-auto w-full max-w-4xl">
      <h1 className="mb-2 text-xl font-semibold">사용자 관리</h1>
      <p className="mb-6 max-w-2xl text-sm leading-6 text-muted-foreground">
        여기서 사용자를 추가하면 기본 profile이 만들어져요. 에이전트는 그
        사용자가 처음 로그인할 때 만들어져요.
      </p>
      <PersonForm
        busy={busy}
        creating={pending?.action === "create"}
        onCreate={(event) => void create(event)}
      />
      {error ? (
        <Notice
          variant="error"
          role="alert"
          data-testid="people-error"
          className="mb-4"
        >
          {error}
        </Notice>
      ) : null}
      <PersonList
        people={people}
        busy={busy}
        pendingId={pending?.action === "enabled" ? pending.id : null}
        readAt={readAt}
        onEnabledChange={(person) => void changeEnabled(person)}
        onQuotaSaved={(saved) =>
          setPeople((current) =>
            current.map((person) => (person.id === saved.id ? saved : person)),
          )
        }
      />
    </div>
  );
}
