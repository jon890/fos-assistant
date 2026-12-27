"use client";

import { cn } from "cn";
import { useEffect, useRef, useState, type FormEvent } from "react";
import {
  SETTINGS_BUTTON,
  SETTINGS_CARD,
} from "@/components/settings/settings-style";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import {
  PENDING_BADGE,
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
  withField,
  type SaveResult,
} from "./save-profile-field";
import { visitSettled } from "./onboarding-visit";

/** 칸 아래 한 줄 안내다. 저장하면 칸을 새 값으로 다시 그리므로 칸 밖에 둔다. */
type FieldMessage = {
  field: ProfileFieldKey;
  kind: "saved" | "error";
  text: string;
};

async function loadProfile(): Promise<UserProfileView> {
  const response = await fetchUserProfile();
  if (!response.ok) throw new Error(await profileErrorOf(response));
  return (await response.json()) as UserProfileView;
}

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
  const [message, setMessage] = useState<FieldMessage | null>(null);

  useEffect(() => {
    let cancelled = false;
    loadProfile()
      // 새 사용자는 접속(셸의 visit)이 프로필을 켠다. 그보다 먼저 읽어 꺼져 보이면 접속이 끝난 뒤 한 번 더 읽는다.
      .then((loaded) =>
        loaded.active ? loaded : visitSettled().then(loadProfile),
      )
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
              비서가 지금까지의 기억을 정리하고 있어요. 따로 하실 일은 없고,
              정리가 끝나면 여기서 프로필을 고칠 수 있어요.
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
                message={message?.field === field ? message : null}
                onResult={(result) => {
                  const next = result.view;
                  if (next)
                    setView((current) =>
                      current ? withField(current, next, field) : next,
                    );
                  setMessage(
                    result.ok
                      ? { field, kind: "saved", text: "저장했어요" }
                      : { field, kind: "error", text: result.error },
                  );
                }}
                onEdit={() =>
                  setMessage((current) =>
                    current?.field === field ? null : current,
                  )
                }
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
  message,
  onResult,
  onEdit,
}: {
  field: K;
  view: UserProfileView;
  focused: boolean;
  message: FieldMessage | null;
  onResult(result: SaveResult): void;
  onEdit(): void;
}) {
  const [draft, setDraft] = useState<ProfileDrafts[K]>(() =>
    draftOf(view, field),
  );
  const [busy, setBusy] = useState(false);
  const ref = useRef<HTMLElement>(null);
  const state = view[field].state;
  const changed = draftChanged(view, field, draft);
  const headingId = `profile-${field}-heading`;

  useEffect(() => {
    if (focused) ref.current?.scrollIntoView({ block: "center" });
  }, [focused]);

  async function run(action: () => Promise<SaveResult>) {
    setBusy(true);
    onEdit();
    const result = await action();
    setBusy(false);
    onResult(result);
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
        SETTINGS_CARD,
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
        {message?.kind === "error" ? (
          <Notice variant="error" role="alert">
            {message.text}
          </Notice>
        ) : null}
        {view.active ? (
          <div className="flex flex-wrap items-center gap-x-2 gap-y-3">
            {state === "PENDING" && !changed ? (
              <Button
                type="button"
                className={SETTINGS_BUTTON}
                disabled={busy}
                onClick={() => void run(() => confirmProfileField(view, field))}
              >
                확인
              </Button>
            ) : (
              <Button
                type="submit"
                className={SETTINGS_BUTTON}
                disabled={busy || !changed}
              >
                {busy ? "저장하는 중" : "저장"}
              </Button>
            )}
            {state !== "EMPTY" ? (
              <Button
                type="button"
                variant="outline"
                className={SETTINGS_BUTTON}
                disabled={busy}
                onClick={() => void run(() => clearProfileField(view, field))}
              >
                비우기
              </Button>
            ) : null}
            {message?.kind === "saved" ? (
              <span role="status" className="text-sm text-muted-foreground">
                {message.text}
              </span>
            ) : null}
          </div>
        ) : null}
      </form>
    </section>
  );
}
