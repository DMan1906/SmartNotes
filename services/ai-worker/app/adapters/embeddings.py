from __future__ import annotations

from abc import ABC, abstractmethod
import hashlib
import math

from app.config import Settings


class EmbeddingAdapter(ABC):
    """Produces fixed-length L2-normalized vectors compatible with pgvector."""

    @property
    @abstractmethod
    def provider_name(self) -> str:
        ...

    @abstractmethod
    async def embed(self, text: str) -> list[float]:
        ...


class DeterministicHashEmbeddingAdapter(EmbeddingAdapter):
    """
    Documented offline deterministic embedding adapter for pgvector pipeline tests
    when EMBEDDING_PROVIDER=local_fallback.
    """

    def __init__(self, dimensions: int = 1536) -> None:
        self._dimensions = dimensions

    @property
    def provider_name(self) -> str:
        return f"local_fallback:{self._dimensions}d"

    async def embed(self, text: str) -> list[float]:
        vec = [0.0] * self._dimensions
        tokens = [t for t in text.lower().split() if t]
        if not tokens:
            vec[0] = 1.0
            return vec

        for token in tokens:
            digest = hashlib.sha256(token.encode("utf-8")).digest()
            idx = int.from_bytes(digest[:4], "big") % self._dimensions
            sign = 1.0 if (digest[4] & 1) == 0 else -1.0
            vec[idx] += sign

        norm = math.sqrt(sum(v * v for v in vec)) or 1.0
        return [v / norm for v in vec]


def create_embedding_adapter(settings: Settings) -> EmbeddingAdapter:
    # Phase 6 adds live OpenAI / Gemini / Ollama HTTP embedding adapters behind this factory
    return DeterministicHashEmbeddingAdapter(dimensions=settings.embedding_dimensions)
