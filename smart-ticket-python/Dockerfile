FROM python:3.11-slim

WORKDIR /app

# System deps
RUN apt-get update && apt-get install -y --no-install-recommends \
        build-essential && rm -rf /var/lib/apt/lists/*

COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY app/ ./app/
COPY scripts/ ./scripts/

# 数据与模型目录 (可通过 -v 挂载覆盖)
RUN mkdir -p data models

ENV PYTHONUNBUFFERED=1
EXPOSE 8001

# 启动命令 (训练后再加载模型)
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8001"]