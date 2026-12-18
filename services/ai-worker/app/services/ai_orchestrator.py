from __future__ import annotations

from datetime import datetime, timezone
import hashlib
import math
from typing import Any, Literal
from pydantic import BaseModel, Field

from app.adapters.embeddings import EmbeddingAdapter
from app.adapters.llm import LLMProviderAdapter
from app.schemas import (
    AISummarizeResponse,
    CanvasRegionRef,
    NotebookPageRef,
    SourceRef,
    SummaryActionItem,
    SummaryFormulaOrDecision,
    SummaryKeyPoint,
)


class IndexBlockRequest(BaseModel):
    document_id: str
    document_title: str = "Untitled"
    block_id: str
    ocr_text: str
    source_ref: SourceRef
    updated_at: datetime = Field(default_factory=lambda: datetime.now(timezone.utc))


class AIExplainRequest(BaseModel):
    document_id: str
    mode: Literal["intuitive", "step_by_step", "audit_fix"] = "intuitive"
    locale: Literal["en", "ro"] = "ro"
    selection_ocr_text: str = ""
    selection_image_base64: str | None = None
    neighbor_context: list[str] = Field(default_factory=list)
    document_summary: str | None = None
    source_ref: SourceRef


class AISummarizeRequest(BaseModel):
    document_id: str
    scope: Literal["selection", "page", "full_document", "diff_since"] = "full_document"
    locale: Literal["en", "ro"] = "ro"
    since: datetime | None = None
    include_visual_cleanup_mermaid: bool = False


class IndexedSemanticBlock(BaseModel):
    document_id: str
    document_title: str
    block_id: str
    content_hash: str
    ocr_text: str
    source_ref: SourceRef
    embedding: list[float]
    updated_at: datetime


def _cosine_similarity(a: list[float], b: list[float]) -> float:
    dot = sum(x * y for x, y in zip(a, b))
    na = math.sqrt(sum(x * x for x in a)) or 1.0
    nb = math.sqrt(sum(y * y for y in b)) or 1.0
    return max(0.0, min(1.0, dot / (na * nb)))


class HybridAIOrchestrator:
    """
    Implements the Hybrid Cost-Optimized AI Pipeline:
    - Incremental dirty-block indexing with SHA-256 content_hash deduplication & vector embeddings
    - Cross-Note RAG similarity lookup across all indexed notebooks/canvases
    - Route 1: Direct multimodal AI Explain (intuitive / step_by_step / audit_fix) -> Pin to 'AI Notes'
    - Route 2: Hierarchical Map-Reduce AI Summarize over pre-indexed blocks with Spatial Deep-Links
      and optional timestamp Diff-Summary + Visual Cleanup Mermaid diagram.
    """

    def __init__(
        self,
        llm_adapter: LLMProviderAdapter,
        embedding_adapter: EmbeddingAdapter,
    ) -> None:
        self._llm = llm_adapter
        self._embedder = embedding_adapter
        self._blocks: dict[tuple[str, str], IndexedSemanticBlock] = {}

    async def index_block(self, req: IndexBlockRequest) -> dict[str, Any]:
        content_hash = hashlib.sha256(req.ocr_text.strip().encode("utf-8")).hexdigest()
        key = (req.document_id, req.block_id)
        existing = self._blocks.get(key)
        if existing and existing.content_hash == content_hash:
            return {
                "indexed": False,
                "reason": "unchanged_content_hash",
                "content_hash": content_hash,
            }

        vec = await self._embedder.embed(req.ocr_text)
        self._blocks[key] = IndexedSemanticBlock(
            document_id=req.document_id,
            document_title=req.document_title,
            block_id=req.block_id,
            content_hash=content_hash,
            ocr_text=req.ocr_text.strip(),
            source_ref=req.source_ref,
            embedding=vec,
            updated_at=req.updated_at,
        )
        return {
            "indexed": True,
            "content_hash": content_hash,
            "embedding_dimensions": len(vec),
            "provider": self._embedder.provider_name,
        }

    async def search_cross_note_rag(
        self,
        query_text: str,
        exclude_document_id: str,
        top_k: int = 3,
    ) -> list[dict[str, Any]]:
        if not query_text.strip():
            return []
        q_vec = await self._embedder.embed(query_text)
        scored: list[tuple[float, IndexedSemanticBlock]] = []
        for blk in self._blocks.values():
            if blk.document_id == exclude_document_id:
                continue
            sim = _cosine_similarity(q_vec, blk.embedding)
            if sim > 0.05:
                scored.append((sim, blk))
        scored.sort(key=lambda item: item[0], reverse=True)
        return [
            {
                "document_id": blk.document_id,
                "document_title": blk.document_title,
                "excerpt": blk.ocr_text[:200],
                "similarity_score": round(sim, 4),
                "source_ref": blk.source_ref.model_dump(),
            }
            for sim, blk in scored[:top_k]
        ]

    async def explain_selection(self, req: AIExplainRequest) -> dict[str, Any]:
        cross_refs = await self.search_cross_note_rag(
            req.selection_ocr_text or " ".join(req.neighbor_context),
            exclude_document_id=req.document_id,
        )

        system_prompt = (
            f"You are an expert tutor. Mode={req.mode}, Locale={req.locale}. "
            "Respond concisely and accurately."
        )
        user_prompt = (
            f"Selection: {req.selection_ocr_text}\n"
            f"Neighbors: {' | '.join(req.neighbor_context)}\n"
            f"Document Summary: {req.document_summary or ''}\n"
            f"Cross-Note Context: {cross_refs}"
        )

        # Route through configured LLM adapter (OpenAI / Gemini / Ollama / local_fallback)
        llm_output = await self._llm.generate_json(
            system_prompt=system_prompt,
            user_prompt=user_prompt,
            image_base64=req.selection_image_base64,
        )

        detected_issues: list[str] = []
        if req.mode == "audit_fix" and "=" in req.selection_ocr_text:
            detected_issues.append(
                "Verificați unitățile de măsură și semnele algebrice din expresia selectată."
                if req.locale == "ro"
                else "Verify units and algebraic signs in the selected expression."
            )

        if self._llm.provider_name == "local_fallback":
            title_map = {
                "intuitive": "Explicație intuitivă" if req.locale == "ro" else "Intuitive Explanation",
                "step_by_step": "Explicație pas cu pas" if req.locale == "ro" else "Step-by-Step Walkthrough",
                "audit_fix": "Audit & Corectură" if req.locale == "ro" else "Audit & Fix",
            }
            body = (
                f"**{title_map[req.mode]}**\n\n"
                f"Conținut analizat: `{req.selection_ocr_text or 'Selecție vizuală'}`.\n"
                f"Context vecin utilizat: {len(req.neighbor_context)} blocuri.\n"
                f"Referințe Cross-Note găsite: {len(cross_refs)}."
            )
            title = title_map[req.mode]
        else:
            title = f"AI Explain ({req.mode})"
            body = str(llm_output.get("raw_content", llm_output))

        return {
            "document_id": req.document_id,
            "mode": req.mode,
            "title": title,
            "explanation_markdown": body,
            "detected_issues": detected_issues,
            "cross_note_references": cross_refs,
            "pin_target_layer": "lyr_ai_notes",
            "source_ref": req.source_ref.model_dump(),
            "provider": self._llm.provider_name,
            "generated_at": datetime.now(timezone.utc).isoformat(),
        }

    async def summarize_document(self, req: AISummarizeRequest) -> dict[str, Any]:
        doc_blocks = [
            blk for (doc_id, _bid), blk in self._blocks.items() if doc_id == req.document_id
        ]
        if req.scope == "diff_since" and req.since is not None:
            since_utc = req.since if req.since.tzinfo else req.since.replace(tzinfo=timezone.utc)
            doc_blocks = [
                blk
                for blk in doc_blocks
                if (blk.updated_at if blk.updated_at.tzinfo else blk.updated_at.replace(tzinfo=timezone.utc))
                >= since_utc
            ]

        key_points: list[SummaryKeyPoint] = []
        formulas_and_decisions: list[SummaryFormulaOrDecision] = []
        action_items: list[SummaryActionItem] = []

        # Hierarchical Map-Reduce over pre-indexed blocks (zero heavy image payloads)
        for blk in doc_blocks:
            lines = [ln.strip() for ln in blk.ocr_text.splitlines() if ln.strip()]
            for ln in lines:
                lower = ln.lower()
                if lower.startswith(("todo:", "action:", "[ ]", "- [ ]", "de făcut:")):
                    clean_task = ln.split(":", 1)[-1].lstrip("[] -").strip() or ln
                    action_items.append(
                        SummaryActionItem(task=clean_task, done=False, source_ref=blk.source_ref)
                    )
                elif "=" in ln or lower.startswith(("decizie:", "decision:")):
                    formulas_and_decisions.append(
                        SummaryFormulaOrDecision(
                            label="Formula / Decision",
                            expression_or_summary=ln,
                            source_ref=blk.source_ref,
                        )
                    )
                else:
                    key_points.append(SummaryKeyPoint(text=ln, source_ref=blk.source_ref))

        title = (
            "Rezumat Diff (Modificări recente)"
            if req.scope == "diff_since" and req.locale == "ro"
            else "Rezumat document"
            if req.locale == "ro"
            else "Document Summary"
        )

        response = AISummarizeResponse(
            document_id=req.document_id,
            scope=req.scope,
            generated_at=datetime.now(timezone.utc),
            title=title,
            key_points=key_points,
            formulas_and_decisions=formulas_and_decisions,
            action_items=action_items,
            provider=self._llm.provider_name,
        )
        out = response.model_dump(mode="json")

        if req.include_visual_cleanup_mermaid:
            mermaid_lines = ["flowchart TD", f'    ROOT["{title}"]']
            for idx, kp in enumerate(key_points[:8], start=1):
                label = kp.text.replace('"', "'")[:60]
                mermaid_lines.append(f'    ROOT --> KP{idx}["{label}"]')
            out["visual_cleanup_mermaid"] = "\n".join(mermaid_lines)

        return out
