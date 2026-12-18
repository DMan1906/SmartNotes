from __future__ import annotations

from abc import ABC, abstractmethod
from typing import Any
import httpx

from app.config import Settings


class LLMProviderAdapter(ABC):
    """Unified interface for multimodal LLM providers configured via .env."""

    @property
    @abstractmethod
    def provider_name(self) -> str:
        ...

    @abstractmethod
    async def generate_json(
        self,
        system_prompt: str,
        user_prompt: str,
        image_base64: str | None = None,
    ) -> dict[str, Any]:
        ...


class OpenAICompatibleAdapter(LLMProviderAdapter):
    def __init__(self, settings: Settings) -> None:
        self._api_key = settings.llm_api_key
        self._base_url = settings.llm_base_url.rstrip("/")
        self._model = settings.llm_model

    @property
    def provider_name(self) -> str:
        return f"openai:{self._model}"

    async def generate_json(
        self,
        system_prompt: str,
        user_prompt: str,
        image_base64: str | None = None,
    ) -> dict[str, Any]:
        if not self._api_key:
            raise RuntimeError("LLM_API_KEY is required when LLM_PROVIDER=openai")

        content: list[dict[str, Any]] = [{"type": "text", "text": user_prompt}]
        if image_base64:
            content.append(
                {
                    "type": "image_url",
                    "image_url": {"url": f"data:image/png;base64,{image_base64}"},
                }
            )

        async with httpx.AsyncClient(timeout=60.0) as client:
            resp = await client.post(
                f"{self._base_url}/chat/completions",
                headers={"Authorization": f"Bearer {self._api_key}"},
                json={
                    "model": self._model,
                    "response_format": {"type": "json_object"},
                    "messages": [
                        {"role": "system", "content": system_prompt},
                        {"role": "user", "content": content},
                    ],
                },
            )
            resp.raise_for_status()
            data = resp.json()
            return {"raw_content": data["choices"][0]["message"]["content"], "provider": self.provider_name}


class OllamaAdapter(LLMProviderAdapter):
    def __init__(self, settings: Settings) -> None:
        self._base_url = settings.ollama_base_url.rstrip("/")
        self._model = settings.llm_model

    @property
    def provider_name(self) -> str:
        return f"ollama:{self._model}"

    async def generate_json(
        self,
        system_prompt: str,
        user_prompt: str,
        image_base64: str | None = None,
    ) -> dict[str, Any]:
        payload: dict[str, Any] = {
            "model": self._model,
            "stream": False,
            "format": "json",
            "prompt": f"{system_prompt}\n\n{user_prompt}",
        }
        if image_base64:
            payload["images"] = [image_base64]

        async with httpx.AsyncClient(timeout=90.0) as client:
            resp = await client.post(f"{self._base_url}/api/generate", json=payload)
            resp.raise_for_status()
            return {"raw_content": resp.json().get("response", "{}"), "provider": self.provider_name}


class GeminiAdapter(LLMProviderAdapter):
    def __init__(self, settings: Settings) -> None:
        self._api_key = settings.llm_api_key
        self._model = settings.llm_model

    @property
    def provider_name(self) -> str:
        return f"gemini:{self._model}"

    async def generate_json(
        self,
        system_prompt: str,
        user_prompt: str,
        image_base64: str | None = None,
    ) -> dict[str, Any]:
        if not self._api_key:
            raise RuntimeError("LLM_API_KEY is required when LLM_PROVIDER=gemini")

        parts: list[dict[str, Any]] = [{"text": f"{system_prompt}\n\n{user_prompt}"}]
        if image_base64:
            parts.append({"inline_data": {"mime_type": "image/png", "data": image_base64}})

        url = f"https://generativelanguage.googleapis.com/v1beta/models/{self._model}:generateContent"
        async with httpx.AsyncClient(timeout=60.0) as client:
            resp = await client.post(
                url,
                params={"key": self._api_key},
                json={
                    "contents": [{"parts": parts}],
                    "generationConfig": {"responseMimeType": "application/json"},
                },
            )
            resp.raise_for_status()
            body = resp.json()
            text = body["candidates"][0]["content"]["parts"][0]["text"]
            return {"raw_content": text, "provider": self.provider_name}


class DeterministicLocalLLMAdapter(LLMProviderAdapter):
    """
    Documented offline/local fallback adapter used when LLM_PROVIDER=local_fallback.
    Never silently disguises itself as a remote model: always tags responses with local_fallback.
    """

    @property
    def provider_name(self) -> str:
        return "local_fallback"

    async def generate_json(
        self,
        system_prompt: str,
        user_prompt: str,
        image_base64: str | None = None,
    ) -> dict[str, Any]:
        return {
            "provider": self.provider_name,
            "has_image": image_base64 is not None,
            "prompt_preview": user_prompt[:200],
            "note": "Configured with LLM_PROVIDER=local_fallback. Set LLM_PROVIDER=openai|gemini|ollama in .env for live multimodal inference.",
        }


def create_llm_adapter(settings: Settings) -> LLMProviderAdapter:
    if settings.llm_provider == "openai":
        return OpenAICompatibleAdapter(settings)
    if settings.llm_provider == "gemini":
        return GeminiAdapter(settings)
    if settings.llm_provider == "ollama":
        return OllamaAdapter(settings)
    return DeterministicLocalLLMAdapter()
