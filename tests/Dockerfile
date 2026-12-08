FROM python:3.12-slim
WORKDIR /workspace
RUN addgroup --system appgroup && adduser --system --ingroup appgroup appuser \
    && chown -R appuser:appgroup /workspace
COPY --chown=appuser:appgroup tests/requirements.txt ./tests/requirements.txt
RUN pip install --no-cache-dir -r ./tests/requirements.txt
COPY --chown=appuser:appgroup mainframe ./mainframe
COPY --chown=appuser:appgroup tests ./tests
USER appuser
HEALTHCHECK --interval=30s --timeout=5s --retries=3 \
    CMD python3 -c "import pytest, requests" || exit 1
CMD ["pytest", "-v", "-s", "tests/test_parity.py"]
