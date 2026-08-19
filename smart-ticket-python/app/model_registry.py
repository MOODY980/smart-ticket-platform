"""
模型注册表: 支持热加载 TF-IDF 与未来的 Transformer 模型
"""
from __future__ import annotations

import threading
from pathlib import Path

from app.classifier_tfidf import TfidfClassifier

DEFAULT_MODEL_DIR = Path("models")


class ModelRegistry:
    _instance: "ModelRegistry | None" = None
    _lock = threading.Lock()

    def __init__(self) -> None:
        self._classifier: TfidfClassifier | None = None
        self._model_name: str = ""

    @classmethod
    def get(cls) -> "ModelRegistry":
        with cls._lock:
            if cls._instance is None:
                cls._instance = cls()
            return cls._instance

    def load(self, model_name: str = "tfidf_v1", model_dir: Path = DEFAULT_MODEL_DIR) -> None:
        model_path = Path(model_dir) / f"{model_name}.joblib"
        self._classifier = TfidfClassifier(model_path)
        self._model_name = model_name

    @property
    def loaded(self) -> bool:
        return self._classifier is not None

    @property
    def version(self) -> str:
        return self._classifier.version if self._classifier else "unloaded"

    def predict(self, text: str):
        if self._classifier is None:
            raise RuntimeError("模型未加载, 请先调用 load()")
        return self._classifier.predict(text)