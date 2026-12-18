from __future__ import annotations

import hashlib
import json
import numpy as np
from pydantic import BaseModel, Field
from sklearn.cluster import DBSCAN


class StrokeClusterInput(BaseModel):
    stroke_id: str
    minX: float
    minY: float
    maxX: float
    maxY: float
    text_hint: str = ""
    updated_at: int = 0


class CanvasClusterRequest(BaseModel):
    document_id: str
    strokes: list[StrokeClusterInput] = Field(default_factory=list)
    eps: float = Field(default=180.0, gt=1.0)
    min_samples: int = Field(default=1, ge=1)


def cluster_canvas_strokes(req: CanvasClusterRequest) -> dict[str, object]:
    """
    Groups Endless Canvas strokes into semantic spatial clusters using DBSCAN,
    computing bounding boxes, Spatial Deep-Link camera targets (x, y, zoom),
    and deterministic SHA-256 content hashes for incremental dirty-block indexing.
    """
    if not req.strokes:
        return {"document_id": req.document_id, "clusters": []}

    centroids = np.array(
        [[(s.minX + s.maxX) * 0.5, (s.minY + s.maxY) * 0.5] for s in req.strokes],
        dtype=np.float64,
    )
    labels = DBSCAN(eps=req.eps, min_samples=req.min_samples).fit_predict(centroids)

    grouped: dict[int, list[StrokeClusterInput]] = {}
    for stroke, lbl in zip(req.strokes, labels):
        grouped.setdefault(int(lbl), []).append(stroke)

    clusters: list[dict[str, object]] = []
    for idx, (_lbl, items) in enumerate(sorted(grouped.items(), key=lambda kv: kv[0]), start=1):
        min_x = min(s.minX for s in items)
        min_y = min(s.minY for s in items)
        max_x = max(s.maxX for s in items)
        max_y = max(s.maxY for s in items)
        width = max(1.0, max_x - min_x)
        height = max(1.0, max_y - min_y)
        cx = (min_x + max_x) * 0.5
        cy = (min_y + max_y) * 0.5
        zoom = round(max(0.5, min(2.5, 900.0 / max(width, height))), 2)

        canonical_sig = json.dumps(
            sorted([(s.stroke_id, round(s.minX, 2), round(s.minY, 2), s.text_hint) for s in items]),
            separators=(",", ":"),
        )
        content_hash = hashlib.sha256(canonical_sig.encode("utf-8")).hexdigest()
        combined_text = " ".join(s.text_hint.strip() for s in items if s.text_hint.strip())

        clusters.append(
            {
                "cluster_id": f"cls_{idx:02d}",
                "stroke_ids": [s.stroke_id for s in items],
                "bbox": {"minX": min_x, "minY": min_y, "maxX": max_x, "maxY": max_y},
                "source_ref": {
                    "type": "canvas_region",
                    "cluster_id": f"cls_{idx:02d}",
                    "x": round(cx, 2),
                    "y": round(cy, 2),
                    "zoom": zoom,
                },
                "content_hash": content_hash,
                "combined_text": combined_text,
                "latest_updated_at": max((s.updated_at for s in items), default=0),
            }
        )

    return {"document_id": req.document_id, "clusters": clusters}
