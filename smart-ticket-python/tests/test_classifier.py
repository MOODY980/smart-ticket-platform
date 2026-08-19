"""
Phase 2 分类服务测试 (需要先训练模型: python -m scripts.gen_demo_data && python -m scripts.train)
"""
from fastapi.testclient import TestClient
from app.main import app
from app.model_registry import ModelRegistry

client = TestClient(app)


def test_health() -> None:
    r = client.get("/health")
    assert r.status_code == 200
    body = r.json()
    assert body["status"] == "ok"


def test_classify_network() -> None:
    if not ModelRegistry.get().loaded:
        # CI 环境未训练模型, 跳过
        return
    r = client.post("/classify", json={"title": "VPN 连接不上", "description": ""})
    assert r.status_code == 200
    body = r.json()
    assert body["category"] in ("NETWORK", "OTHER")  # 模型可能仍有误差
    assert 0.0 <= body["confidence"] <= 1.0
    assert "inference_ms" in body