FROM python:3.13-alpine
WORKDIR /app
COPY server.py .
CMD ["python", "-u", "server.py"]
