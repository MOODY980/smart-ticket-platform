"""
训练 TF-IDF + Logistic Regression 分类器

用法:
  python -m scripts.train --data data/train.csv --model_dir models

训练数据格式 (CSV, 必须含两列):
  text,label
  "VPN 连接不上",NETWORK
  "Outlook 崩溃",SOFTWARE
"""
from __future__ import annotations

import argparse
from pathlib import Path

import joblib
import pandas as pd
from sklearn.metrics import classification_report
from sklearn.model_selection import train_test_split

from app.classifier_tfidf import TfidfClassifier
from app.config import CATEGORIES


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--data", type=Path, required=True, help="训练 CSV 路径")
    parser.add_argument("--model_dir", type=Path, default=Path("models"), help="模型输出目录")
    parser.add_argument("--model_name", type=str, default="tfidf_v1", help="模型文件名")
    args = parser.parse_args()

    df = pd.read_csv(args.data)
    if "text" not in df.columns or "label" not in df.columns:
        raise ValueError("CSV 必须包含 text 和 label 两列")

    df = df.dropna(subset=["text", "label"])
    df = df[df["label"].isin(CATEGORIES)]
    if df.empty:
        raise ValueError("过滤后无有效样本")

    X_train, X_test, y_train, y_test = train_test_split(
        df["text"].astype(str).tolist(),
        df["label"].astype(str).tolist(),
        test_size=0.2,
        random_state=42,
        stratify=df["label"],
    )

    pipe = TfidfClassifier.build_pipeline()
    pipe.fit(X_train, y_train)

    pred = pipe.predict(X_test)
    print("=== 评估报告 ===")
    print(classification_report(y_test, pred, labels=CATEGORIES, zero_division=0))

    args.model_dir.mkdir(parents=True, exist_ok=True)
    out_path = args.model_dir / f"{args.model_name}.joblib"
    joblib.dump(pipe, out_path)
    print(f"模型已保存: {out_path}")


if __name__ == "__main__":
    main()