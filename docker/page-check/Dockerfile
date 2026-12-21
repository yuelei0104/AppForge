FROM debian:bookworm-slim

# Build once with network access. Runtime containers have --network none and never install packages.
RUN apt-get update && apt-get install -y --no-install-recommends \
      chromium python3 ca-certificates fonts-noto-cjk \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --gid 10001 appforge \
    && useradd --uid 10001 --gid 10001 --home-dir /tmp appforge
COPY appforge-backend/src/main/resources/browser/page_check.py /opt/appforge/page_check.py
ENV HOME=/tmp PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
USER 10001:10001
ENTRYPOINT ["python3", "-I", "/opt/appforge/page_check.py"]
