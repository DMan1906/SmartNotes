from datetime import datetime
from typing import Literal, Union
from pydantic import BaseModel, Field


class CanvasRegionRef(BaseModel):
    type: Literal["canvas_region"] = "canvas_region"
    cluster_id: str
    x: float
    y: float
    zoom: float = Field(gt=0)


class NotebookPageRef(BaseModel):
    type: Literal["notebook_page"] = "notebook_page"
    page_index: int = Field(ge=0)
    y_norm: float = Field(ge=0.0, le=1.0)


SourceRef = Union[CanvasRegionRef, NotebookPageRef]


class SummaryKeyPoint(BaseModel):
    text: str
    source_ref: SourceRef


class SummaryFormulaOrDecision(BaseModel):
    label: str
    expression_or_summary: str
    source_ref: SourceRef


class SummaryActionItem(BaseModel):
    task: str
    done: bool = False
    source_ref: SourceRef


class AISummarizeResponse(BaseModel):
    document_id: str
    scope: Literal["selection", "page", "full_document", "diff_since"]
    generated_at: datetime
    title: str
    key_points: list[SummaryKeyPoint] = Field(default_factory=list)
    formulas_and_decisions: list[SummaryFormulaOrDecision] = Field(default_factory=list)
    action_items: list[SummaryActionItem] = Field(default_factory=list)
    provider: str


class HealthStatus(BaseModel):
    status: Literal["ok", "degraded"]
    service: str = "ai-worker"
    timestamp: datetime
    adapters: dict[str, str]
