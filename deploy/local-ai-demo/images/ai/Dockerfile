FROM python:3.11-slim
RUN apt-get update && apt-get install -y --no-install-recommends libgomp1 && rm -rf /var/lib/apt/lists/*
RUN python -m venv /opt/venv && /opt/venv/bin/pip install --no-cache-dir numpy==1.26.4 pandas==2.1.4 scikit-learn==1.2.2 scipy==1.11.4 pyarrow==14.0.2 lightgbm==4.5.0 holidays==0.108
# 채택안(2026-11-27): TabPFN v2 작업자 전용 가상환경(scikit-learn>=1.4 필요 → v3.2 venv 와 분리). 모델·자료는 COPY 하지 않음
RUN python -m venv /opt/adopted && /opt/adopted/bin/pip install --no-cache-dir torch==2.15.0 --index-url https://download.pytorch.org/whl/cpu  && /opt/adopted/bin/pip install --no-cache-dir tabpfn==10.2.0 numpy==1.26.4 pandas==2.1.4 pyarrow==14.0.2 scikit-learn==1.9.1
ENV PATH=/opt/venv/bin:$PATH PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1     WHATIF_ADOPTED_PYTHON=/opt/adopted/bin/python HOME=/tmp MPLCONFIGDIR=/tmp/mpl TABPFN_DISABLE_TELEMETRY=1 HF_HUB_OFFLINE=1
WORKDIR /ai
USER 10001:10001
CMD ["python","-m","whatif","serve","--host","127.0.0.1","--port","8000"]
