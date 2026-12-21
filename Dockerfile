FROM python:3.11-slim

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    APP_ENV=production \
    PORT=8000

WORKDIR /app

# Dependencias del backend
COPY backend/requirements.txt /app/backend/requirements.txt
RUN pip install --no-cache-dir -r /app/backend/requirements.txt

# Código del backend y handlers oficiales de Alexa Skill (sin .env ni .db)
COPY backend /app/backend
COPY alexa-skill/handlers /app/alexa-skill/handlers

# Elimina cualquier archivo temporal local si existiera en contexto de build
RUN rm -rf /app/backend/.venv /app/backend/.env /app/backend/data /app/backend/tests

EXPOSE 8000

CMD ["sh", "-c", "uvicorn main:app --app-dir /app/backend --host 0.0.0.0 --port ${PORT:-8000}"]
