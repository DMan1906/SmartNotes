from __future__ import annotations

import base64
import io
from typing import Any, Literal
import pymupdf as fitz
from docx import Document as DocxDocument
from pydantic import BaseModel, Field


class NormalizedPoint(BaseModel):
    x: float = Field(ge=0.0, le=1.0)
    y: float = Field(ge=0.0, le=1.0)


class NormalizedOverlayStroke(BaseModel):
    page_index: int = Field(ge=0)
    tool: str = "technical_pen"
    color_hex: str = "#8B5CF6FF"
    width_ratio: float = Field(default=0.004, gt=0.0)
    points: list[NormalizedPoint] = Field(min_length=1)


class PdfTextReplacement(BaseModel):
    page_index: int = Field(ge=0)
    x0: float = Field(ge=0.0, le=1.0)
    y0: float = Field(ge=0.0, le=1.0)
    x1: float = Field(ge=0.0, le=1.0)
    y1: float = Field(ge=0.0, le=1.0)
    new_text: str
    font_size: float = 11.0


class PdfExportRequest(BaseModel):
    pdf_base64: str
    export_mode: Literal["standard_xfdf", "flattened"] = "standard_xfdf"
    strokes: list[NormalizedOverlayStroke] = Field(default_factory=list)
    text_replacements: list[PdfTextReplacement] = Field(default_factory=list)
    acroform_values: dict[str, str] = Field(default_factory=dict)


def _hex_to_rgb_unit(hex_color: str) -> tuple[float, float, float]:
    clean = hex_color.strip().lstrip("#")
    if len(clean) < 6:
        return (0.545, 0.361, 0.965)  # Electric violet default
    r = int(clean[0:2], 16) / 255.0
    g = int(clean[2:4], 16) / 255.0
    b = int(clean[4:6], 16) / 255.0
    return (r, g, b)


def extract_pdf_structure(pdf_bytes: bytes, ocr_provider: str = "native") -> dict[str, Any]:
    """
    Extracts native text blocks with normalized [0.0, 1.0] bounding boxes,
    AcroForm fields, and detects scanned/image-only pages needing OCR.
    """
    doc = fitz.open(stream=pdf_bytes, filetype="pdf")
    pages_out: list[dict[str, Any]] = []
    acroform_fields: list[dict[str, Any]] = []

    try:
        for page_idx, page in enumerate(doc):
            rect = page.rect
            w = rect.width or 1.0
            h = rect.height or 1.0

            blocks_out: list[dict[str, Any]] = []
            raw_blocks = page.get_text("blocks")
            for blk in raw_blocks:
                x0, y0, x1, y1, text, *_ = blk
                clean_text = (text or "").strip()
                if not clean_text:
                    continue
                blocks_out.append(
                    {
                        "text": clean_text,
                        "bbox_norm": {
                            "minX": round(max(0.0, min(1.0, x0 / w)), 5),
                            "minY": round(max(0.0, min(1.0, y0 / h)), 5),
                            "maxX": round(max(0.0, min(1.0, x1 / w)), 5),
                            "maxY": round(max(0.0, min(1.0, y1 / h)), 5),
                        },
                    }
                )

            for widget in page.widgets() or []:
                w_rect = widget.rect
                acroform_fields.append(
                    {
                        "page_index": page_idx,
                        "name": widget.field_name,
                        "value": widget.field_value,
                        "bbox_norm": {
                            "minX": round(w_rect.x0 / w, 5),
                            "minY": round(w_rect.y0 / h, 5),
                            "maxX": round(w_rect.x1 / w, 5),
                            "maxY": round(w_rect.y1 / h, 5),
                        },
                    }
                )

            is_scanned_candidate = len(blocks_out) == 0 and len(page.get_images()) > 0
            pages_out.append(
                {
                    "page_index": page_idx,
                    "width_pt": round(w, 2),
                    "height_pt": round(h, 2),
                    "has_native_text": len(blocks_out) > 0,
                    "needs_ocr": is_scanned_candidate,
                    "ocr_provider_configured": ocr_provider,
                    "text_blocks": blocks_out,
                }
            )
    finally:
        doc.close()

    return {
        "page_count": len(pages_out),
        "pages": pages_out,
        "acroform_fields": acroform_fields,
    }


def export_annotated_pdf(req: PdfExportRequest) -> bytes:
    """
    Dual PDF Export engine:
    - standard_xfdf: emits ISO 32000 PDF annotations (/Ink, /Highlight, /FreeText)
      editable in Adobe Acrobat / Apple Preview.
    - flattened: burns vector ink paths and punctual text replacements into the PDF page stream.
    """
    pdf_bytes = base64.b64decode(req.pdf_base64)
    doc = fitz.open(stream=pdf_bytes, filetype="pdf")
    try:
        # 1. Fill AcroForm fields if requested
        if req.acroform_values:
            for page in doc:
                for widget in page.widgets() or []:
                    if widget.field_name in req.acroform_values:
                        widget.field_value = req.acroform_values[widget.field_name]
                        widget.update()

        # 2. Apply punctual text replacements (replace_text_box)
        for rep in req.text_replacements:
            if rep.page_index >= len(doc):
                continue
            page = doc[rep.page_index]
            w, h = page.rect.width, page.rect.height
            box = fitz.Rect(rep.x0 * w, rep.y0 * h, rep.x1 * w, rep.y1 * h)
            if req.export_mode == "standard_xfdf":
                annot = page.add_freetext_annot(box, rep.new_text, fontsize=rep.font_size)
                annot.update()
            else:
                page.draw_rect(box, color=(1, 1, 1), fill=(1, 1, 1))
                page.insert_textbox(box, rep.new_text, fontsize=rep.font_size, color=(0, 0, 0))

        # 3. Apply normalized [0.0, 1.0] vector ink & highlight overlays
        for stroke in req.strokes:
            if stroke.page_index >= len(doc):
                continue
            page = doc[stroke.page_index]
            w, h = page.rect.width, page.rect.height
            rgb = _hex_to_rgb_unit(stroke.color_hex)
            pts = [(p.x * w, p.y * h) for p in stroke.points]
            stroke_width_pt = max(0.75, stroke.width_ratio * w)

            if req.export_mode == "standard_xfdf":
                if stroke.tool == "highlighter" and len(pts) >= 2:
                    xs = [p[0] for p in pts]
                    ys = [p[1] for p in pts]
                    hl_rect = fitz.Rect(
                        min(xs),
                        min(ys) - stroke_width_pt * 0.5,
                        max(xs),
                        max(ys) + stroke_width_pt * 0.5,
                    )
                    annot = page.add_highlight_annot(hl_rect)
                    annot.set_colors(stroke=rgb)
                    annot.update()
                else:
                    annot = page.add_ink_annot([pts])
                    annot.set_colors(stroke=rgb)
                    annot.set_border(width=stroke_width_pt)
                    annot.update()
            else:
                shape = page.new_shape()
                if len(pts) == 1:
                    shape.draw_circle(fitz.Point(pts[0][0], pts[0][1]), stroke_width_pt * 0.5)
                    shape.finish(color=rgb, fill=rgb)
                else:
                    shape.draw_polyline([fitz.Point(x, y) for x, y in pts])
                    opacity = 0.35 if stroke.tool == "highlighter" else 1.0
                    shape.finish(
                        color=rgb,
                        width=stroke_width_pt,
                        lineCap=1,
                        lineJoin=1,
                        stroke_opacity=opacity,
                    )
                shape.commit()

        return doc.tobytes(deflate=True)
    finally:
        doc.close()


def docx_bytes_to_prosemirror(docx_bytes: bytes) -> dict[str, Any]:
    """
    Converts a DOCX binary into an editable ProseMirror / TipTap JSON document preserving
    headings, paragraphs, bullet lists, and tables.
    """
    document = DocxDocument(io.BytesIO(docx_bytes))
    content: list[dict[str, Any]] = []

    for para in document.paragraphs:
        text = para.text.strip()
        if not text:
            continue
        style_name = (para.style.name or "").lower() if para.style else ""
        if style_name.startswith("heading"):
            digits = "".join(ch for ch in style_name if ch.isdigit())
            level = int(digits) if digits else 1
            content.append(
                {
                    "type": "heading",
                    "attrs": {"level": max(1, min(6, level))},
                    "content": [{"type": "text", "text": text}],
                }
            )
        elif "list" in style_name:
            content.append(
                {
                    "type": "bulletList",
                    "content": [
                        {
                            "type": "listItem",
                            "content": [
                                {"type": "paragraph", "content": [{"type": "text", "text": text}]}
                            ],
                        }
                    ],
                }
            )
        else:
            content.append({"type": "paragraph", "content": [{"type": "text", "text": text}]})

    for table in document.tables:
        rows_json: list[dict[str, Any]] = []
        for row in table.rows:
            cells_json = [
                {
                    "type": "tableCell",
                    "content": [
                        {
                            "type": "paragraph",
                            "content": [{"type": "text", "text": cell.text.strip()}],
                        }
                    ],
                }
                for cell in row.cells
            ]
            rows_json.append({"type": "tableRow", "content": cells_json})
        content.append({"type": "table", "content": rows_json})

    return {"type": "doc", "content": content}


def prosemirror_to_docx_bytes(pm_doc: dict[str, Any]) -> bytes:
    """
    Exports an edited ProseMirror / TipTap JSON document cleanly back into a valid DOCX binary.
    """
    doc = DocxDocument()

    def _extract_text(node: dict[str, Any]) -> str:
        if node.get("type") == "text":
            return str(node.get("text", ""))
        return "".join(_extract_text(child) for child in node.get("content", []))

    for node in pm_doc.get("content", []):
        ntype = node.get("type")
        if ntype == "heading":
            level = int(node.get("attrs", {}).get("level", 1))
            doc.add_heading(_extract_text(node), level=max(1, min(4, level)))
        elif ntype == "paragraph":
            doc.add_paragraph(_extract_text(node))
        elif ntype == "bulletList":
            for item in node.get("content", []):
                doc.add_paragraph(_extract_text(item), style="List Bullet")
        elif ntype == "table":
            rows = node.get("content", [])
            if not rows:
                continue
            col_count = max(len(r.get("content", [])) for r in rows)
            table = doc.add_table(rows=len(rows), cols=col_count)
            for r_idx, row in enumerate(rows):
                for c_idx, cell in enumerate(row.get("content", [])):
                    table.cell(r_idx, c_idx).text = _extract_text(cell)

    buf = io.BytesIO()
    doc.save(buf)
    return buf.getvalue()
