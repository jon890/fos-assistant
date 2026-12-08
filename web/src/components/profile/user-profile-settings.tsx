"use client";

import { cn } from "cn";
import { useEffect, useRef, useState, type FormEvent } from "react";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import {
  PROFILE_FIELDS,
  PROFILE_FIELD_LABELS,
  fetchUserProfile,
  profileErrorOf,
  type ProfileFieldKey,
  type UserProfileView,
} from "@/lib/user-profile";
import {
  draftChanged,
  draftOf,
  type ProfileDrafts,
} from "@/lib/user-profile-draft";
import { ProfileFieldInputs } from "./profile-field-inputs";
import {
  clearProfileField,
  confirmProfileField,
  saveProfileField,
  type SaveResult,
} from "./save-profile-field";

/** 확인 전 칸의 표시다(스펙 REQ7, DECISION31). 온보딩도 같은 글을 쓴다. */
export const PENDING_BADGE = "기억에서 가져온 값, 확인 전";

/**
 * 설정의 「내 프로필」 이다(docs/features/memory/user-profile/design.md 의 「화면(PR3)」). 다섯 칸을 칸마다 저장하고 비우며,
 * 확인 전 칸은 확인 단추를 둔다. `confirm` 은 기억 화면 표시에서 온 칸 키이고 그 칸으로 스크롤해 강조한다.
 */
export function UserProfileSettings({
  confirm,
}: {
  confirm?: ProfileFieldKey;
}) {
  const [view, setView] = useState<UserProfileView | null>(null);
  const [error, setError] = useState<string | null>(null);
  /** 마지막으로 저장한 칸이다. 저장하면 칸을 새 값으로 다시 그리므로 표시를 여기 둔다. */
  const [savedField, setSavedField] = useState<ProfileFieldKey | null>(null);

  useEffect(() => {
    let cancelled = false;
    fetchUserProfile()
      .then(async (response) => {
        if (!response.ok) throw new Error(await profileErrorOf(response));
        return response.json() as Promise<UserProfileView>;
      })
      .then((loaded) => {
        if (!cancelled) setView(loaded);
      })
      .catch(() => {
        if (!cancelled)
          setError("프로필을 읽지 못했어요. 잠시 뒤 다시 열어 주세요.");
      });
    return () => {
      cancelled = true;
    };
  }, []);

  return (
    <div className="w-full">
      <h1 className="text-xl font-semibold">내 프로필</h1>
      <p className="mt-1 mb-4 text-sm text-muted-foreground">
        비서가 나를 부르는 이름과 말투, 알아 둘 날짜와 지역, 하는 일을 정해요.
        나만 보고 고칠 수 있어요.
      </p>
      {error ? (
        <Notice variant="error" role="alert" className="mb-3">
          {error}
        </Notice>
      ) : null}
      {view === null ? (
        error ? null : (
          <p className="text-sm text-muted-foreground">
            프로필을 불러오는 중이에요.
          </p>
        )
      ) : (
        <>
          {view.active ? null : (
            <Notice className="mb-4" data-testid="profile-not-ready">
              비서가 지금까지의 기억을 정리하고 있어요. 정리가 끝나면 프로필을
              고칠 수 있어요.
            </Notice>
          )}
          <div className="flex flex-col gap-4">
            {PROFILE_FIELDS.map((field) => (
              <ProfileFieldSection
                // 서버 값이 바뀌면 입력을 그 값으로 다시 맞춘다.
                key={`${field}:${JSON.stringify(view[field])}`}
                field={field}
                view={view}
                focused={confirm === field}
                saved={savedField === field}
                onSaved={(next) => {
                  setSavedField(field);
                  setView(next);
                }}
                onEdit={() => setSavedField(null)}
              />
            ))}
          </div>
        </>
      )}
    </div>
  );
}

function ProfileFieldSection<K extends ProfileFieldKey>({
  field,
  view,
  focused,
  saved,
  onSaved,
  onEdit,
}: {
  field: K;
  view: UserProfileView;
  focused: boolean;
  saved: boolean;
  onSaved(next: UserProfileView): void;
  onEdit(): void;
}) {
  const [draft, setDraft] = useState<ProfileDrafts[K]>(() =>
    draftOf(view, field),
  );
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const ref = useRef<HTMLElement>(null);
  const state = view[field].state;
  const changed = draftChanged(view, field, draft);
  const headingId = `profile-${field}-heading`;

  useEffect(() => {
    if (focused) ref.current?.scrollIntoView({ block: "center" });
  }, [focused]);

  async function run(action: () => Promise<SaveResult>) {
    setBusy(true);
    setError(null);
    onEdit();
    const result = await action();
    setBusy(false);
    if (!result.ok) {
      setError(result.error);
      return;
    }
    onSaved(result.view);
  }

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!changed || busy) return;
    void run(() => saveProfileField(view, field, draft));
  }

  return (
    <section
      ref={ref}
      id={`profile-${field}`}
      aria-labelledby={headingId}
      data-focused={focused || undefined}
      className={cn(
        "rounded-lg border border-border p-4",
        focused && state === "PENDING" && "ring-3 ring-primary/40",
      )}
    >
      <div className="mb-3 flex flex-wrap items-center gap-2">
        <h2 id={headingId} className="font-semibold">
          {PROFILE_FIELD_LABELS[field]}
        </h2>
        {state === "PENDING" ? (
          <Badge variant="outline">{PENDING_BADGE}</Badge>
        ) : null}
      </div>
      <form onSubmit={submit} className="flex flex-col gap-3">
        <ProfileFieldInputs
          field={field}
          draft={draft}
          onChange={(next) => {
            setDraft(next);
            onEdit();
          }}
          limits={view.limits}
          idPrefix={`profile-${field}`}
          disabled={!view.active || busy}
        />
        {error ? (
          <Notice variant="error" role="alert">
            {error}
          </Notice>
        ) : null}
        {view.active ? (
          <div className="flex flex-wrap items-center gap-2">
            {state === "PENDING" && !changed ? (
              <Button
                type="button"
                disabled={busy}
                onClick={() => void run(() => confirmProfileField(view, field))}
              >
                확인
              </Button>
            ) : (
              <Button type="submit" disabled={busy || !changed}>
                {busy ? "저장하는 중" : "저장"}
              </Button>
            )}
            {state !== "EMPTY" ? (
              <Button
                type="button"
                variant="outline"
                disabled={busy}
                onClick={() => void run(() => clearProfileField(view, field))}
              >
                비우기
              </Button>
            ) : null}
            {saved ? (
              <span role="status" className="text-sm text-muted-foreground">
                저장했어요
              </span>
            ) : null}
          </div>
        ) : null}
      </form>
    </section>
  );
}
