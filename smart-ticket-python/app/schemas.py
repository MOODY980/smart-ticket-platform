from pydantic import BaseModel, Field


class TicketClassifyRequest(BaseModel):
    """工单文本 + 元信息, 用于分类"""
    title: str = Field(..., min_length=1, max_length=255)
    description: str = Field("", description="可选描述")


class TicketClassifyResponse(BaseModel):
    category: str
    confidence: float = Field(..., ge=0.0, le=1.0)
    model_version: str
    inference_ms: float
    low_confidence: bool
    top_k: list[dict] = Field(default_factory=list, description="Top-K 类别及置信度")


class HealthResponse(BaseModel):
    status: str
    model_version: str
    model_loaded: bool