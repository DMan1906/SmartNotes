from __future__ import annotations

import base64
from datetime import datetime, timedelta, timezone
import io
import pymupdf as fitz
from docx import Document as DocxDocument
from fastapi.testclient import TestClient

from app.main import create_app


def _make_sample_pdf() -> bytes:
    doc = fitz.open()
    page = doc.new_page(width=595, height=842)
    page.insert_text((72, 100), "Smart Notes Physics Lecture: F = m * a", fontsize=14)
    data = doc.tobytes()
    doc.close()
    return data


def _make_sample_docx() -> bytes:
    doc = DocxDocument()
    doc.add_heading("Project Specification", level=1)
    doc.add_paragraph("Offline-first CRDT notes on Xiaomi Pad 8 Pro.")
    table = doc.add_table(rows=2, cols=2)
    table.cell(0, 0).text = "Metric"
    table.cell(0, 1).text = "Value"
    table.cell(1, 0).text = "Pressure Levels"
    table.cell(1, 1).text = "16384"
    buf = io.BytesIO()
    doc.save(buf)
    return buf.getvalue()


def test_phase4_pdf_extract_and_dual_export_xfdf_and_flattened() -> None:
    client = TestClient(create_app())
    pdf_bytes = _make_sample_pdf()

    # 1. Native PDF extraction with normalized [0..1] bounding boxes
    ext_res = client.post(
        "/api/v1/documents/extract",
        files={"file": ("physics.pdf", pdf_bytes, "application/pdf")},
    )
    assert ext_res.status_code == 200
    ext = ext_res.json()
    assert ext["page_count"] == 1
    assert ext["pages"][0]["has_native_text"] is True
    bbox = ext["pages"][0]["text_blocks"][0]["bbox_norm"]
    assert 0.0 <= bbox["minX"] < bbox["maxX"] <= 1.0
    assert 0.0 <= bbox["minY"] < bbox["maxY"] <= 1.0

    pdf_b64 = base64.b64encode(pdf_bytes).decode("ascii")
    common_strokes = [
        {
            "page_index": 0,
            "tool": "technical_pen",
            "color_hex": "#8B5CF6FF",
            "width_ratio": 0.005,
            "points": [{"x": 0.1, "y": 0.2}, {"x": 0.4, "y": 0.25}, {"x": 0.6, "y": 0.22}],
        },
        {
            "page_index": 0,
            "tool": "highlighter",
            "color_hex": "#FDE04766",
            "width_ratio": 0.02,
            "points": [{"x": 0.12, "y": 0.11}, {"x": 0.55, "y": 0.11}],
        },
    ]

    # 2a. Dual Export Mode 1: standard_xfdf (ISO 32000 editable annotations)
    xfdf_res = client.post(
        "/api/v1/documents/export-pdf",
        json={"pdf_base64": pdf_b64, "export_mode": "standard_xfdf", "strokes": common_strokes},
    )
    assert xfdf_res.status_code == 200
    xfdf_pdf = base64.b64decode(xfdf_res.json()["pdf_base64"])
    assert xfdf_pdf.startswith(b"%PDF-")
    doc_xfdf = fitz.open(stream=xfdf_pdf, filetype="pdf")
    annots = list(doc_xfdf[0].annots() or [])
    doc_xfdf.close()
    assert len(annots) == 2

    # 2b. Dual Export Mode 2: flattened (burned into PDF content stream, 0 annot objects)
    flat_res = client.post(
        "/api/v1/documents/export-pdf",
        json={
            "pdf_base64": pdf_b64,
            "export_mode": "flattened",
            "strokes": common_strokes,
            "text_replacements": [
                {"page_index": 0, "x0": 0.1, "y0": 0.3, "x1": 0.5, "y1": 0.36, "new_text": "Edited Box"}
            ],
        },
    )
    assert flat_res.status_code == 200
    flat_pdf = base64.b64decode(flat_res.json()["pdf_base64"])
    doc_flat = fitz.open(stream=flat_pdf, filetype="pdf")
    assert len(list(doc_flat[0].annots() or [])) == 0
    assert "Edited Box" in doc_flat[0].get_text()
    doc_flat.close()


def test_phase4_docx_prosemirror_round_trip() -> None:
    client = TestClient(create_app())
    docx_bytes = _make_sample_docx()

    to_pm = client.post(
        "/api/v1/documents/docx/to-prosemirror",
        files={
            "file": (
                "spec.docx",
                docx_bytes,
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            )
        },
    )
    assert to_pm.status_code == 200
    pm_doc = to_pm.json()["prosemirror_doc"]
    assert pm_doc["type"] == "doc"
    assert any(n["type"] == "heading" for n in pm_doc["content"])
    assert any(n["type"] == "table" for n in pm_doc["content"])

    # Edit ProseMirror JSON & export back to valid DOCX
    pm_doc["content"].append(
        {"type": "paragraph", "content": [{"type": "text", "text": "Added via Smart Notes editor."}]}
    )
    back_docx = client.post("/api/v1/documents/docx/from-prosemirror", json={"prosemirror_doc": pm_doc})
    assert back_docx.status_code == 200
    reloaded = DocxDocument(io.BytesIO(back_docx.content))
    all_text = "\n".join(p.text for p in reloaded.paragraphs)
    assert "Added via Smart Notes editor." in all_text
    assert len(reloaded.tables) == 1


def test_phase5_math_notes_persistent_vars_mixed_units_and_2d_plot() -> None:
    client = TestClient(create_app())

    # 1. Persistent variables + mixed unit conversion + 2D interactive plot
    res1 = client.post(
        "/api/v1/math/evaluate",
        json={
            "lines": [
                "m = 2.5 kg",
                "a = 9.81 m/s^2",
                "F = m * a =",
                "120 mm + 4.5 inch =",
                "y = 2x^2 - 3",
            ]
        },
    )
    assert res1.status_code == 200
    results = res1.json()["results"]
    force_res = next(r for r in results if r.get("variable") == "F")
    assert abs(force_res["numeric_value"] - 24.525) < 0.01
    assert force_res["unit"] == "N"

    unit_res = next(r for r in results if r["input"] == "120 mm + 4.5 inch =")
    assert abs(unit_res["numeric_value"] - 234.3) < 0.05
    assert unit_res["unit"] == "mm"

    plot_res = next(r for r in results if r["kind"] == "plot_2d")
    assert len(plot_res["plot"]["points"]) == 81

    # 2. Live recalculation when upstream variable 'm' changes to 5 kg
    res2 = client.post(
        "/api/v1/math/evaluate",
        json={"lines": ["m = 5 kg", "a = 9.81 m/s^2", "F = m * a ="]},
    )
    force2 = next(r for r in res2.json()["results"] if r.get("variable") == "F")
    assert abs(force2["numeric_value"] - 49.05) < 0.01


def test_phase5_diagram_to_clean_exports_valid_svg_and_mermaid() -> None:
    client = TestClient(create_app())
    res = client.post(
        "/api/v1/diagram/clean",
        json={
            "nodes": [
                {"id": "n1", "label": "Focus Pen Input", "shape": "rect", "x": 103, "y": 42, "width": 165, "height": 62},
                {"id": "n2", "label": "Jetpack Ink 120Hz", "shape": "ellipse", "x": 107, "y": 218, "width": 170, "height": 60},
            ],
            "connectors": [
                {"start_x": 185, "start_y": 102, "end_x": 190, "end_y": 218, "label": "predict"}
            ],
        },
    )
    assert res.status_code == 200
    body = res.json()
    assert body["edges"][0]["from_node_id"] == "n1"
    assert body["edges"][0]["to_node_id"] == "n2"
    assert body["edges"][0]["magnetic_anchor"] is True
    assert body["mermaid"].startswith("flowchart TD")
    assert 'n1 -->|"predict"| n2' in body["mermaid"]
    assert body["svg"].startswith("<svg") and body["svg"].endswith("</svg>")


def test_phase6_dbscan_clustering_incremental_rag_explain_and_summarize_deeplinks() -> None:
    client = TestClient(create_app())

    # 1. DBSCAN spatial clustering separates two distant canvas clusters cleanly
    cluster_res = client.post(
        "/api/v1/canvas/cluster",
        json={
            "document_id": "doc_arch_board",
            "eps": 150.0,
            "strokes": [
                {"stroke_id": "s1", "minX": 100, "minY": 100, "maxX": 160, "maxY": 130, "text_hint": "CRDT Yjs sync"},
                {"stroke_id": "s2", "minX": 140, "minY": 120, "maxX": 200, "maxY": 150, "text_hint": "offline Room"},
                {"stroke_id": "s3", "minX": 1400, "minY": 850, "maxX": 1520, "maxY": 900, "text_hint": "TODO: Test Focus Pen latency"},
            ],
        },
    )
    assert cluster_res.status_code == 200
    clusters = cluster_res.json()["clusters"]
    assert len(clusters) == 2

    # 2. Index a cross-note reference in another notebook + 2 blocks in doc_arch_board
    now = datetime.now(timezone.utc)
    older = now - timedelta(hours=4)

    r_other = client.post(
        "/api/v1/index/block",
        json={
            "document_id": "doc_other_notebook",
            "document_title": "Distributed Systems Handbook",
            "block_id": "page_0",
            "ocr_text": "CRDT Yjs conflict-free replicated data types enable offline sync merge.",
            "source_ref": {"type": "notebook_page", "page_index": 0, "y_norm": 0.25},
            "updated_at": older.isoformat(),
        },
    )
    assert r_other.status_code == 200 and r_other.json()["indexed"] is True

    # Re-indexing identical content skips embedding via content_hash deduplication
    r_dup = client.post(
        "/api/v1/index/block",
        json={
            "document_id": "doc_other_notebook",
            "document_title": "Distributed Systems Handbook",
            "block_id": "page_0",
            "ocr_text": "CRDT Yjs conflict-free replicated data types enable offline sync merge.",
            "source_ref": {"type": "notebook_page", "page_index": 0, "y_norm": 0.25},
        },
    )
    assert r_dup.json()["indexed"] is False
    assert r_dup.json()["reason"] == "unchanged_content_hash"

    client.post(
        "/api/v1/index/block",
        json={
            "document_id": "doc_arch_board",
            "document_title": "Architecture Endless Board",
            "block_id": clusters[0]["cluster_id"],
            "ocr_text": "CRDT Yjs sync offline Room\nF = m * a",
            "source_ref": clusters[0]["source_ref"],
            "updated_at": older.isoformat(),
        },
    )
    client.post(
        "/api/v1/index/block",
        json={
            "document_id": "doc_arch_board",
            "document_title": "Architecture Endless Board",
            "block_id": clusters[1]["cluster_id"],
            "ocr_text": "TODO: Test Focus Pen latency on Pad 8 Pro",
            "source_ref": clusters[1]["source_ref"],
            "updated_at": now.isoformat(),
        },
    )

    # 3. AI Explain (audit_fix) pulls Cross-Note RAG match & targets lyr_ai_notes
    explain_res = client.post(
        "/api/v1/ai/explain",
        json={
            "document_id": "doc_arch_board",
            "mode": "audit_fix",
            "locale": "ro",
            "selection_ocr_text": "CRDT Yjs offline sync F = m * a",
            "neighbor_context": ["Room SQLite local outbox"],
            "source_ref": clusters[0]["source_ref"],
        },
    )
    assert explain_res.status_code == 200
    exp_body = explain_res.json()
    assert exp_body["pin_target_layer"] == "lyr_ai_notes"
    assert len(exp_body["cross_note_references"]) >= 1
    assert exp_body["cross_note_references"][0]["document_id"] == "doc_other_notebook"

    # 4. AI Summarize (full_document) with Spatial Deep-Links + Visual Cleanup Mermaid
    sum_res = client.post(
        "/api/v1/ai/summarize",
        json={
            "document_id": "doc_arch_board",
            "scope": "full_document",
            "locale": "ro",
            "include_visual_cleanup_mermaid": True,
        },
    )
    assert sum_res.status_code == 200
    summary = sum_res.json()
    assert len(summary["key_points"]) >= 1
    assert len(summary["formulas_and_decisions"]) >= 1
    assert len(summary["action_items"]) == 1
    assert summary["action_items"][0]["source_ref"]["type"] == "canvas_region"
    assert "flowchart TD" in summary["visual_cleanup_mermaid"]

    # 5. Diff-Summary filters to only recent modifications after timestamp
    diff_res = client.post(
        "/api/v1/ai/summarize",
        json={
            "document_id": "doc_arch_board",
            "scope": "diff_since",
            "since": (now - timedelta(minutes=10)).isoformat(),
        },
    )
    assert diff_res.status_code == 200
    diff = diff_res.json()
    assert len(diff["action_items"]) == 1
    assert len(diff["formulas_and_decisions"]) == 0
