"""
Phase 2 分类服务 - FastAPI 入口

提供接口:
  POST /classify       - 单条工单分类
  POST /classify/batch - 批量分类
  GET  /health         - 健康检查
  GET  /version        - 模型版本
"""
from __future__ import annotations

import time
from contextlib import asynccontextmanager

from fastapi import FastAPI, HTTPException
from app.config import LOW_CONFIDENCE_THRESHOLD
from app.model_registry import ModelRegistry
from app.schemas import HealthResponse, TicketClassifyRequest, TicketClassifyResponse

registry = ModelRegistry.get()


@asynccontextmanager
async def lifespan(_app: FastAPI):
    """启动时加载模型; 生产环境应改为独立推理服务并预热"""
    try:
        registry.load()
    except FileNotFoundError as e:
        print(f"[WARN] 模型加载失败: {e}")
    yield


app = FastAPI(
    title="工单分类服务",
    description="Phase 2: TF-IDF + Logistic Regression (后续替换为 Transformer)",
    version="0.1.0",
    lifespan=lifespan,
)


@app.get("/health", response_model=HealthResponse)
def health() -> HealthResponse:
    return HealthResponse(
        status="ok",
        model_version=registry.version,
        model_loaded=registry.loaded,
    )


@app.get("/version")
def version() -> dict:
    return {"model_version": registry.version, "model_name": registry._model_name}


@app.post("/classify", response_model=TicketClassifyResponse)
def classify(req: TicketClassifyRequest) -> TicketClassifyResponse:
    if not registry.loaded:
        raise HTTPException(status_code=503, detail="模型未加载")

    text = (req.title + " " + req.description).strip()
    if not text:
        raise HTTPException(status_code=400, detail="title 与 description 不能同时为空")

    t0 = time.perf_counter()
    try:
        category, confidence, top_k = registry.predict(text)
    except Exception as e:
        raise HTTPException(status_code=500, detail=f"推理失败: {e}") from e
    elapsed_ms = (time.perf_counter() - t0) * 1000.0

    return TicketClassifyResponse(
        category=category,
        confidence=round(confidence, 4),
        model_version=registry.version,
        inference_ms=round(elapsed_ms, 2),
        low_confidence=confidence < LOW_CONFIDENCE_THRESHOLD,
        top_k=top_k,
    )


@app.post("/classify/batch")
def classify_batch(reqs: list[TicketClassifyRequest]) -> list[TicketClassifyResponse]:
    if not registry.loaded:
        raise HTTPException(status_code=503, detail="模型未加载")
    if len(reqs) > 200:
        raise HTTPException(status_code=400, detail="单批最多 200 条")
    return [classify(r) for r in reqs]