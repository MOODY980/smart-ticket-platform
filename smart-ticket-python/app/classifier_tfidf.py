"""
TF-IDF + Logistic Regression 分类器 (Phase 2 基线模型)

训练: python -m scripts.train --data data/train.csv --model_dir models/tfidf_v1
推理: 由 app.model_registry 加载
"""
from __future__ import annotations

import time
from pathlib import Path

import joblib
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.linear_model import LogisticRegression
from sklearn.pipeline import Pipeline

from app.config import CATEGORIES


class TfidfClassifier:
    """封装 TF-IDF + LR 的轻量分类器"""

    def __init__(self, model_path: Path):
        self.model_path = Path(model_path)
        self.pipeline: Pipeline | None = None
        self.version = "tfidf_v1.0"
        self._load()

    def _load(self) -> None:
        if not self.model_path.exists():
            raise FileNotFoundError(f"模型文件不存在: {self.model_path}")
        self.pipeline = joblib.load(self.model_path)
        self.version = f"tfidf_v{int(time.time())}"

    def predict(self, text: str) -> tuple[str, float, list[tuple[str, float]]]:
        if self.pipeline is None:
            raise RuntimeError("模型未加载")
        # predict_proba 返回 shape (1, n_classes)
        proba = self.pipeline.predict_proba([text])[0]
        idx = int(proba.argmax())
        top_k = sorted(
            [{"category": CATEGORIES[i], "confidence": float(proba[i])} for i in range(len(CATEGORIES))],
            key=lambda x: x["confidence"],
            reverse=True,
        )[:3]
        return CATEGORIES[idx], float(proba[idx]), top_k

    @staticmethod
    def build_pipeline() -> Pipeline:
        return Pipeline([
            ("tfidf", TfidfVectorizer(
                max_features=20000,
                ngram_range=(1, 2),
                analyzer="char_wb",
                min_df=1,
            )),
            ("clf", LogisticRegression(
                max_iter=1000,
                C=1.0,
                class_weight="balanced",
                multi_class="multinomial",
            )),
        ])