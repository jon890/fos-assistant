"""사용자가 연결한 Grok 구독으로 모델을 부르는 Hermes provider 다.

Hermes 의 `xai-oauth` 는 profile 에 로그인이 없으면 공용 로그인으로 답한다. 그래서 이름과 env 를 나누고, 토큰이 없거나 거절돼도
다른 로그인으로 넘어가지 않게 한다(docs/features/admin/ai-subscription-providers/design.md 「공용 계정과의 구분」).

접근 토큰만 읽는다. 갱신은 Control Plane 이 하고 새 토큰을 profile 의 `.env` 에 쓴다. 이 플러그인은 회사에 갱신을 요청하지 않는다.
"""

from __future__ import annotations

from hermes_cli.auth_constants import DEFAULT_XAI_OAUTH_BASE_URL
from providers import register_provider
from providers.base import ProviderProfile

NAME = "grok-subscription"
TOKEN_ENV = "FOS_GROK_SUBSCRIPTION_TOKEN"
# xAI 가 끝난 접근 토큰을 401 대신 403 으로 알릴 때 쓰는 글이다.
EXPIRED = "bad-credentials"
# 한도를 다 썼을 때와 구독이 없을 때 같은 글이 온다. 스트림 안의 오류로 오면 상태 코드가 없다.
REFUSED = ("out of available resources", "active grok subscription")
SPENDING_LIMIT = "personal-team-blocked:spending-limit"
# 어느 모델에서도 긴 대화로 보는 토큰 수다.
LONG_CONVERSATION = 10**9


def _token() -> str:
    """지금 profile 의 `.env` 에 있는 접근 토큰이다. 부를 때마다 파일을 읽는다.

    `get_env_value_prefer_dotenv` 를 쓰지 않는다. 그 함수는 파일에 없으면 프로세스 환경을 봐서, 앞서 다른 profile 에서 읽은
    토큰을 돌려줄 수 있다.
    """
    from hermes_cli.secret_snapshot import current_profile_secret_snapshot

    return (current_profile_secret_snapshot().values.get(TOKEN_ENV) or "").strip()


def _classify(error, *, status_code, error_code, message, body, model):
    """로그인과 한도의 실패를 나누고, 어떤 실패에서도 다른 로그인과 다른 provider 로 넘기지 않게 한다.

    `message` 는 Hermes 가 소문자로 바꾼 글이다. 한도와 결제를 함께 `billing` 으로 답하는 까닭은 그래야 회사의 글이 실행 결과에
    남기 때문이다. Control Plane 은 그 글을 선언의 `failures` 로 다시 나눈다.
    """
    text = "%s %s" % (error_code or "", message or "")
    stay = {"should_rotate_credential": False, "should_fallback": False}
    if status_code == 402 or SPENDING_LIMIT in text or any(part in text for part in REFUSED):
        return {"reason": "billing", "retryable": False, **stay}
    if status_code == 429:
        # 잠깐 몰린 요청일 수 있어 같은 토큰으로 몇 번 다시 보내는 Hermes 의 기본 동작을 둔다.
        return {"reason": "rate_limit", **stay}
    if status_code in (401, 403) or EXPIRED in text:
        return {"reason": "auth", "retryable": False, **stay}
    # 그 밖은 까닭을 몰라도 넘기지 않는다. 200 스트림 안의 오류는 상태 코드가 없고 글도 정해져 있지 않다. Hermes 가 스스로
    # 나눈 결과를 받아 넘기기만 끈다. provider 이름을 주지 않아 이 훅을 다시 부르지 않는다.
    from agent.error_classifier import classify_api_error

    found = classify_api_error(error, model=model or "")
    if status_code is not None:
        # 글이 짧은 400 은 긴 대화에서만 길이 초과다. 훅은 대화의 길이를 받지 못해, 길이에 따라 답이 갈리면 Hermes 가 정하게 한다.
        # 이 답만 넘기기를 끄지 못하고 profile 의 빈 `fallback_providers` 가 막는다. 연결 끊김은 넘기지 않는 쪽이 먼저라 여기 들지 않는다.
        longer = classify_api_error(error, model=model or "", approx_tokens=LONG_CONVERSATION)
        if longer.should_compress and not found.should_compress:
            return None
    return {"reason": found.reason, "retryable": found.retryable, "should_compress": found.should_compress,
            "error_context": found.error_context, **stay}


class GrokSubscription(ProviderProfile):
    def resolve_api_key_secret(self):
        # 토큰이 없어도 None 을 돌려주지 않는다. None 이면 Hermes 가 다른 자리에서 로그인을 찾는다.
        return _token(), TOKEN_ENV

    def seed_pool_credentials(self, *, suppressed_sources, explicitly_configured):
        # 토큰을 credential pool 파일에 옮기지 않는다. 옮기면 갱신한 뒤에도 옛 토큰이 남는다.
        return []

    def api_mode_for_model(self, model, *, api_key=None):
        return "codex_responses"

    def refresh_runtime_credentials(self, *, reason):
        token = _token()
        return (token, None) if token else None

    def is_stale_credential_error(self, *, status_code, message):
        # 스트림 안의 오류로 오면 상태 코드가 없다.
        return status_code in (None, 403) and EXPIRED in (message or "").lower()


register_provider(GrokSubscription(
    name=NAME, display_name="Grok 구독", api_mode="codex_responses", auth_type="api_key",
    env_vars=(TOKEN_ENV,), secret_env_vars=(TOKEN_ENV,), base_url=DEFAULT_XAI_OAUTH_BASE_URL,
    # 공용 실행이 env 만 보고 이 provider 를 스스로 고르지 않게 한다. `hostnames` 도 같은 까닭으로 선언하지 않는다.
    ambient_credentials=True, supports_model_listing=False, models_dev_id="xai", classify_api_error=_classify,
))
