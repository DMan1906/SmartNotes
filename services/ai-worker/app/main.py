from datetime import datetime, timezone
import base64
from typing import Any
from fastapi import FastAPI, File, UploadFile
from fastapi.responses import Response
from pydantic import BaseModel

from app.adapters.embeddings import create_embedding_adapter
from app.adapters.llm import create_llm_adapter
from app.config import get_settings
from app.schemas import HealthStatus
from app.services.ai_orchestrator import (
    AIExplainRequest,
    AISummarizeRequest,
    HybridAIOrchestrator,
    IndexBlockRequest,
)
from app.services.diagram_cleaner import DiagramCleanRequest, clean_diagram_and_export
from app.services.document_processor import (
    PdfExportRequest,
    docx_bytes_to_prosemirror,
    export_annotated_pdf,
    extract_pdf_structure,
    prosemirror_to_docx_bytes,
)
from app.services.math_engine import MathLineRequest, evaluate_math_notes
from app.services.spatial_clusterer import CanvasClusterRequest, cluster_canvas_strokes


class ProseMirrorDocPayload(BaseModel):
    prosemirror_doc: dict[str, Any]


def create_app() -> FastAPI:
    settings = get_settings()
    llm_adapter = create_llm_adapter(settings)
    embedding_adapter = create_embedding_adapter(settings)
    orchestrator = HybridAIOrchestrator(llm_adapter, embedding_adapter)

    app = FastAPI(
        title="Smart Notes AI & Document Worker",
        version="0.6.0",
        description=(
            "Multimodal AI Explain/Summarize + Cross-Note RAG, SymPy/Pint Math Notes, "
            "DBSCAN Spatial Clustering, Diagram-to-Clean (SVG/Mermaid), and PDF/DOCX Engine."
        ),
    )

    app.state.settings = settings
    app.state.llm_adapter = llm_adapter
    app.state.embedding_adapter = embedding_adapter
    app.state.orchestrator = orchestrator

    @app.get("/health", response_model=HealthStatus)
    async def health() -> HealthStatus:
        return HealthStatus(
            status="ok",
            timestamp=datetime.now(timezone.utc),
            adapters={
                "llm": llm_adapter.provider_name,
                "embeddings": embedding_adapter.provider_name,
                "ocr": settings.ocr_provider,
            },
        )

    # --- Phase 4: Document Import & Dual Export ---
    @app.post("/api/v1/documents/extract")
    async def extract_document(file: UploadFile = File(...)) -> dict[str, Any]:
        raw = await file.read()
        filename = (file.filename or "").lower()
        if filename.endswith(".docx"):
            return {
                "kind": "docx",
                "prosemirror_doc": docx_bytes_to_prosemirror(raw),
            }
        return {
            "kind": "pdf",
            **extract_pdf_structure(raw, ocr_provider=settings.ocr_provider),
        }

    @app.post("/api/v1/documents/export-pdf")
    async def export_pdf(req: PdfExportRequest) -> dict[str, Any]:
        out_bytes = export_annotated_pdf(req)
        return {
            "export_mode": req.export_mode,
            "byte_size": len(out_bytes),
            "pdf_base64": base64.b64encode(out_bytes).decode("ascii"),
        }

    @app.post("/api/v1/documents/docx/to-prosemirror")
    async def docx_to_pm(file: UploadFile = File(...)) -> dict[str, Any]:
        raw = await file.read()
        return {"prosemirror_doc": docx_bytes_to_prosemirror(raw)}

    @app.post("/api/v1/documents/docx/from-prosemirror")
    async def pm_to_docx(payload: ProseMirrorDocPayload) -> Response:
        out = prosemirror_to_docx_bytes(payload.prosemirror_doc)
        return Response(
            content=out,
            media_type="application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            headers={"Content-Disposition": 'attachment; filename="exported.docx"'},
        )

    # --- Phase 5: Math Notes (SymPy/Pint) & Diagram-to-Clean ---
    @app.post("/api/v1/math/evaluate")
    async def math_evaluate(req: MathLineRequest) -> dict[str, Any]:
        return evaluate_math_notes(req)

    @app.post("/api/v1/diagram/clean")
    async def diagram_clean(req: DiagramCleanRequest) -> dict[str, Any]:
        return clean_diagram_and_export(req)

    # --- Phase 6: DBSCAN Spatial Clustering, Incremental Indexer, AI Explain & Summarize ---
    @app.post("/api/v1/canvas/cluster")
    async def canvas_cluster(req: CanvasClusterRequest) -> dict[str, Any]:
        return cluster_canvas_strokes(req)

    @app.post("/api/v1/index/block")
    async def index_block(req: IndexBlockRequest) -> dict[str, Any]:
        return await orchestrator.index_block(req)

    @app.post("/api/v1/ai/explain")
    async def ai_explain(req: AIExplainRequest) -> dict[str, Any]:
        return await orchestrator.explain_selection(req)

    @app.post("/api/v1/ai/summarize")
    async def ai_summarize(req: AISummarizeRequest) -> dict[str, Any]:
        return await orchestrator.summarize_document(req)

    return app


app = create_app()
