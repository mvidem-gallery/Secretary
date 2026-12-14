"""The dataset record of the shared contract (`DatasetRow` in `.agents/contracts/openapi.yaml`)."""

from typing import Literal

from pydantic import BaseModel, Field

LabelSource = Literal["manual", "rule", "behavior_click", "behavior_swipe"]


class DatasetRow(BaseModel):
    """Every field is required, as in the contract; `category` and `channel` may be null. Unknown fields are ignored."""

    id: str
    app: str
    app_label: str
    category: str | None
    channel: str | None
    title: str
    text: str
    posted_at: int
    label: Literal[0, 1]  # 1 = important, 0 = noise
    label_source: LabelSource
    weight: float = Field(ge=0, allow_inf_nan=False)
    duplicates: int = Field(ge=1)
    rule_decision: str
    schema_version: Literal[1]
