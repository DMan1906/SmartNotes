from __future__ import annotations

from html import escape
import math
from typing import Literal
from pydantic import BaseModel, Field


class SketchedNodeInput(BaseModel):
    id: str
    label: str
    shape: Literal["rect", "diamond", "ellipse"] = "rect"
    x: float
    y: float
    width: float = Field(gt=0)
    height: float = Field(gt=0)


class SketchedConnectorInput(BaseModel):
    start_x: float
    start_y: float
    end_x: float
    end_y: float
    label: str = ""


class DiagramCleanRequest(BaseModel):
    nodes: list[SketchedNodeInput] = Field(min_length=1)
    connectors: list[SketchedConnectorInput] = Field(default_factory=list)


def _nearest_node(x: float, y: float, nodes: list[SketchedNodeInput]) -> SketchedNodeInput:
    def dist(n: SketchedNodeInput) -> float:
        cx = n.x + n.width * 0.5
        cy = n.y + n.height * 0.5
        return math.hypot(x - cx, y - cy)

    return min(nodes, key=dist)


def clean_diagram_and_export(req: DiagramCleanRequest) -> dict[str, object]:
    """
    Converts sketched flowchart blocks & freehand arrows into aligned editable vector nodes,
    magnetic edges anchored to node IDs, valid SVG, and valid Mermaid (flowchart TD).
    """
    # Snap node coordinates onto a crisp 20px architectural grid
    clean_nodes = [
        {
            "id": n.id,
            "label": n.label.strip() or n.id,
            "shape": n.shape,
            "x": round(n.x / 20.0) * 20.0,
            "y": round(n.y / 20.0) * 20.0,
            "width": max(120.0, round(n.width / 20.0) * 20.0),
            "height": max(56.0, round(n.height / 20.0) * 20.0),
        }
        for n in req.nodes
    ]
    node_by_id = {n["id"]: n for n in clean_nodes}

    clean_edges: list[dict[str, object]] = []
    for idx, conn in enumerate(req.connectors):
        src = _nearest_node(conn.start_x, conn.start_y, req.nodes)
        dst = _nearest_node(conn.end_x, conn.end_y, req.nodes)
        if src.id == dst.id and len(req.nodes) > 1:
            others = [n for n in req.nodes if n.id != src.id]
            dst = _nearest_node(conn.end_x, conn.end_y, others)
        clean_edges.append(
            {
                "id": f"edge_{idx + 1}",
                "from_node_id": src.id,
                "to_node_id": dst.id,
                "label": conn.label.strip(),
                "magnetic_anchor": True,
            }
        )

    # Generate valid Mermaid flowchart TD
    mermaid_lines = ["flowchart TD"]
    for n in clean_nodes:
        safe_label = str(n["label"]).replace('"', "'")
        if n["shape"] == "diamond":
            mermaid_lines.append(f'    {n["id"]}{{"{safe_label}"}}')
        elif n["shape"] == "ellipse":
            mermaid_lines.append(f'    {n["id"]}(["{safe_label}"])')
        else:
            mermaid_lines.append(f'    {n["id"]}["{safe_label}"]')

    for e in clean_edges:
        lbl = str(e["label"])
        if lbl:
            mermaid_lines.append(f'    {e["from_node_id"]} -->|"{lbl}"| {e["to_node_id"]}')
        else:
            mermaid_lines.append(f'    {e["from_node_id"]} --> {e["to_node_id"]}')

    # Generate standalone SVG
    max_x = max(float(n["x"]) + float(n["width"]) for n in clean_nodes) + 60
    max_y = max(float(n["y"]) + float(n["height"]) for n in clean_nodes) + 60
    svg_parts = [
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {int(max_x)} {int(max_y)}" width="{int(max_x)}" height="{int(max_y)}">',
        '<defs><marker id="arrow" markerWidth="10" markerHeight="7" refX="9" refY="3.5" orient="auto">'
        '<polygon points="0 0, 10 3.5, 0 7" fill="#8B5CF6"/></marker></defs>',
        '<rect width="100%" height="100%" fill="#0D0E12"/>',
    ]

    for e in clean_edges:
        s = node_by_id[str(e["from_node_id"])]
        t = node_by_id[str(e["to_node_id"])]
        x1 = float(s["x"]) + float(s["width"]) * 0.5
        y1 = float(s["y"]) + float(s["height"])
        x2 = float(t["x"]) + float(t["width"]) * 0.5
        y2 = float(t["y"])
        svg_parts.append(
            f'<line x1="{x1:.1f}" y1="{y1:.1f}" x2="{x2:.1f}" y2="{y2:.1f}" '
            f'stroke="#8B5CF6" stroke-width="2.5" marker-end="url(#arrow)"/>'
        )

    for n in clean_nodes:
        x, y, w, h = float(n["x"]), float(n["y"]), float(n["width"]), float(n["height"])
        cx, cy = x + w * 0.5, y + h * 0.5
        if n["shape"] == "ellipse":
            svg_parts.append(
                f'<ellipse cx="{cx:.1f}" cy="{cy:.1f}" rx="{w*0.5:.1f}" ry="{h*0.5:.1f}" '
                f'fill="#181A22" stroke="#8B5CF6" stroke-width="2"/>'
            )
        elif n["shape"] == "diamond":
            pts = f"{cx:.1f},{y:.1f} {x+w:.1f},{cy:.1f} {cx:.1f},{y+h:.1f} {x:.1f},{cy:.1f}"
            svg_parts.append(
                f'<polygon points="{pts}" fill="#181A22" stroke="#8B5CF6" stroke-width="2"/>'
            )
        else:
            svg_parts.append(
                f'<rect x="{x:.1f}" y="{y:.1f}" width="{w:.1f}" height="{h:.1f}" rx="12" '
                f'fill="#181A22" stroke="#8B5CF6" stroke-width="2"/>'
            )
        svg_parts.append(
            f'<text x="{cx:.1f}" y="{cy+4:.1f}" fill="#F8FAFC" font-family="sans-serif" '
            f'font-size="14" text-anchor="middle">{escape(str(n["label"]))}</text>'
        )

    svg_parts.append("</svg>")

    return {
        "nodes": clean_nodes,
        "edges": clean_edges,
        "mermaid": "\n".join(mermaid_lines),
        "svg": "".join(svg_parts),
    }
