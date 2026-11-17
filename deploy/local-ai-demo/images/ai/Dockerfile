FROM python:3.11-slim
RUN apt-get update && apt-get install -y --no-install-recommends libgomp1 && rm -rf /var/lib/apt/lists/*
RUN python -m venv /opt/venv && /opt/venv/bin/pip install --no-cache-dir numpy==1.26.4 pandas==2.1.4 scikit-learn==1.2.2 scipy==1.11.4 pyarrow==14.0.2 lightgbm==4.5.0 holidays==0.108
ENV PATH=/opt/venv/bin:$PATH PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
WORKDIR /ai
USER 10001:10001
CMD ["python","-m","whatif","serve","--host","127.0.0.1","--port","8000"]
