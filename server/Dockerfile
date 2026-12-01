FROM python:3.11-alpine
WORKDIR /app
COPY moment_server.py /app/moment_server.py
VOLUME ["/data"]
ENV MOMENT_PORT=47833
ENV MOMENT_DATA_DIR=/data
ENV MOMENT_TOKEN=""
EXPOSE 47833
CMD ["python3", "/app/moment_server.py"]
