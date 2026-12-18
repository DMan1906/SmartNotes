import asyncio
from fastapi.testclient import TestClient
from app.adapters.embeddings import DeterministicHashEmbeddingAdapter
from app.main import create_app


def test_health_endpoint_returns_200_and_adapter_metadata() -> None:
    client = TestClient(create_app())
    response = client.get("/health")
    assert response.status_code == 200
    payload = response.json()
    assert payload["status"] == "ok"
    assert payload["service"] == "ai-worker"
    assert payload["adapters"]["llm"] == "local_fallback"
    assert payload["adapters"]["embeddings"].startswith("local_fallback:")


def test_deterministic_embedding_is_unit_normalized() -> None:
    adapter = DeterministicHashEmbeddingAdapter(dimensions=1536)
    vec = asyncio.run(adapter.embed("Newton second law F = m * a"))
    assert len(vec) == 1536
    norm_sq = sum(v * v for v in vec)
    assert abs(norm_sq - 1.0) < 1e-6
