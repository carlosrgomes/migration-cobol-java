FROM python:3.12-slim
WORKDIR /workspace
COPY tests/requirements.txt ./tests/requirements.txt
RUN pip install --no-cache-dir -r ./tests/requirements.txt
COPY mainframe ./mainframe
COPY tests ./tests
CMD ["pytest", "-v", "-s", "tests/test_parity.py"]
