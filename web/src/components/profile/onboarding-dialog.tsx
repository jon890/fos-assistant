"use client";

import { useEffect, useState } from "react";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Notice } from "@/components/ui/notice";
import {
  ONBOARDING_QUESTIONS,
  PENDING_BADGE,
  fetchUserProfile,
  finishOnboardingStep,
  type ProfileFieldKey,
  type UserProfileView,
} from "@/lib/user-profile";
import {
  draftChanged,
  draftOf,
  type ProfileDrafts,
} from "@/lib/user-profile-draft";
import { ProfileFieldInputs } from "./profile-field-inputs";
import { saveProfileField } from "./save-profile-field";

/**
 * 사용자 프로필 온보딩 창이다(docs/features/memory/user-profile/design.md 의 「온보딩 진행(PR1)」). 남은 단계를 차례로 보인다.
 *
 * <p>값이 있는 칸은 채운 채 보인다(스펙 DECISION18). 그대로 두고 넘기면 확인 전 칸은 `confirm`, 고쳤으면 `PATCH` 를 부른 뒤
 * 단계를 `DONE` 으로 끝낸다. 건너뛰기는 `SKIPPED` 만 부르고 확인 전 칸은 그대로 둔다(스펙 DECISION31). 닫으면 남은 단계는
 * 다음 접속이나 띠에서 이어 한다.
 *
 * <p>창은 대화를 막지 않는다. 처음 온 사람도 입력란에 바로 쓸 수 있게 덮개를 두지 않고 화면 위쪽에 띄워 아래의 입력창을 가리지 않는다.
 * 창 밖을 누르면 닫히고, 남은 단계는 띠가 이어 받는다. 글을 쓰는 중에 창이 뜨면 초점을 가져가지 않는다.
 */
export function OnboardingDialog({
  steps,
  onClose,
}: {
  steps: readonly ProfileFieldKey[];
  onClose(): void;
}) {
  const [view, setView] = useState<UserProfileView | null>(null);
  const [index, setIndex] = useState(0);
  const [loadError, setLoadError] = useState(false);

  useEffect(() => {
    let cancelled = false;
    fetchUserProfile()
      .then(async (response) => {
        if (!response.ok) throw new Error("profile");
        return (await response.json()) as UserProfileView;
      })
      .then((loaded) => {
        if (!cancelled) setView(loaded);
      })
      .catch(() => {
        if (!cancelled) setLoadError(true);
      });
    return () => {
      cancelled = true;
    };
  }, []);

  const step = steps[index];
  function next(updated: UserProfileView) {
    setView(updated);
    if (index + 1 >= steps.length) onClose();
    else setIndex(index + 1);
  }

  return (
    <Dialog
      modal={false}
      open
      onOpenChange={(open) => (open ? null : onClose())}
    >
      <DialogContent
        closeLabel="프로필 채우기 닫기"
        className="top-[calc(env(safe-area-inset-top)+1rem)] max-h-[calc(100dvh-16rem)] translate-y-0 overflow-y-auto sm:max-w-lg md:top-20"
        onOpenAutoFocus={(event) => {
          if (
            document.activeElement?.matches(
              "input, textarea, [contenteditable]",
            )
          )
            event.preventDefault();
        }}
        onFocusOutside={(event) => event.preventDefault()}
        data-testid="onboarding-dialog"
      >
        <DialogHeader>
          <p className="text-xs text-muted-foreground">
            {index + 1} / {steps.length}
          </p>
          <DialogTitle>{ONBOARDING_QUESTIONS[step]}</DialogTitle>
          <DialogDescription>
            건너뛰어도 괜찮아요. 나중에 설정의 내 프로필에서 고칠 수 있어요.
          </DialogDescription>
        </DialogHeader>
        {loadError ? (
          <Notice variant="error" role="alert">
            프로필을 읽지 못했어요. 창을 닫고 잠시 뒤 다시 열어 주세요.
          </Notice>
        ) : view === null ? (
          <p className="text-sm text-muted-foreground">
            프로필을 불러오는 중이에요.
          </p>
        ) : (
          <OnboardingStep
            // 단계가 바뀌면 입력을 그 칸의 값으로 새로 맞춘다.
            key={step}
            field={step}
            view={view}
            onFinished={next}
            onRefreshed={setView}
          />
        )}
      </DialogContent>
    </Dialog>
  );
}

function OnboardingStep<K extends ProfileFieldKey>({
  field,
  view,
  onFinished,
  onRefreshed,
}: {
  field: K;
  view: UserProfileView;
  onFinished(view: UserProfileView): void;
  onRefreshed(view: UserProfileView): void;
}) {
  const [draft, setDraft] = useState<ProfileDrafts[K]>(() =>
    draftOf(view, field),
  );
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const state = view[field].state;
  const changed = draftChanged(view, field, draft);

  async function finish(result: "DONE" | "SKIPPED") {
    setBusy(true);
    setError(null);
    let current = view;
    if (result === "DONE") {
      const saved = await saveProfileField(view, field, draft);
      if (!saved.ok) {
        setBusy(false);
        setError(saved.error);
        // 그사이 다른 곳에서 바뀐 칸이면 바뀐 값을 채워 다시 보이게 한다.
        if (saved.view) {
          onRefreshed(saved.view);
          setDraft(draftOf(saved.view, field));
        }
        return;
      }
      current = saved.view;
    }
    // 값은 이미 저장됐다. 단계 끝내기가 실패하면 그 단계가 다음에 다시 보인다(design.md 의 「온보딩 진행(PR1)」).
    const finished = await finishOnboardingStep(field, result).catch(
      () => null,
    );
    setBusy(false);
    if (!finished?.ok) {
      setError("다음으로 넘어가지 못했어요. 잠시 뒤 다시 시도해 주세요.");
      return;
    }
    onFinished(current);
  }

  const primary =
    state === "PENDING" && !changed
      ? "확인"
      : changed
        ? "저장하고 다음"
        : "다음";
  return (
    <form
      className="flex flex-col gap-4"
      onSubmit={(event) => {
        event.preventDefault();
        if (!busy && (changed || state !== "EMPTY")) void finish("DONE");
      }}
    >
      {state === "PENDING" ? (
        <div>
          <Badge variant="outline">{PENDING_BADGE}</Badge>
        </div>
      ) : null}
      <ProfileFieldInputs
        field={field}
        draft={draft}
        onChange={setDraft}
        limits={view.limits}
        idPrefix={`onboarding-${field}`}
        disabled={busy}
      />
      {error ? (
        <Notice variant="error" role="alert">
          {error}
        </Notice>
      ) : null}
      <DialogFooter>
        <Button
          type="button"
          variant="outline"
          disabled={busy}
          onClick={() => void finish("SKIPPED")}
        >
          건너뛰기
        </Button>
        <Button
          type="submit"
          disabled={busy || (!changed && state === "EMPTY")}
        >
          {primary}
        </Button>
      </DialogFooter>
    </form>
  );
}
