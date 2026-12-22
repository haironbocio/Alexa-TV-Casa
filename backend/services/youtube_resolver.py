from __future__ import annotations

import logging
import re
import time
from urllib.parse import quote

import httpx

logger = logging.getLogger(__name__)

_PRIMARY_VIDEO_RE = re.compile(r'"videoRenderer":\{"videoId":"([A-Za-z0-9_-]{11})"')
_FALLBACK_VIDEO_RE = re.compile(r'"videoId":"([A-Za-z0-9_-]{11})"')

# Caché ligero en memoria (TTL 10 min, máx 100 búsquedas recientes)
_CACHE: dict[str, tuple[str, float]] = {}
_CACHE_TTL_SECONDS = 600.0


def extract_first_youtube_video_id(html_chunk: str) -> str | None:
    if not html_chunk:
        return None
    match = _PRIMARY_VIDEO_RE.search(html_chunk)
    if match:
        return match.group(1)
    fallback = _FALLBACK_VIDEO_RE.search(html_chunk)
    return fallback.group(1) if fallback else None


async def resolve_youtube_video_id(query: str, timeout_seconds: float = 2.8) -> str | None:
    """
    Resuelve rápidamente el primer videoId público de YouTube para una búsqueda en español/inglés.
    Lee por streaming con Cookie SOCS=CAI y corta en cuanto encuentra el primer videoRenderer,
    evitando sobrecargar la CPU/Wi-Fi del TV Box.
    """
    clean = query.strip()
    if not clean:
        return None

    cache_key = clean.lower()
    now = time.monotonic()
    cached = _CACHE.get(cache_key)
    if cached and (now - cached[1]) < _CACHE_TTL_SECONDS:
        return cached[0]

    url = f"https://www.youtube.com/results?search_query={quote(clean)}"
    headers = {
        "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/122.0.0.0 Safari/537.36",
        "Accept-Language": "es-MX,es;q=0.9,en;q=0.8",
        "Cookie": "SOCS=CAI",
    }

    try:
        async with httpx.AsyncClient(timeout=timeout_seconds, follow_redirects=True) as client:
            async with client.stream("GET", url, headers=headers) as resp:
                if resp.status_code != 200:
                    return None
                buffer = ""
                total_bytes = 0
                async for chunk in resp.aiter_bytes(chunk_size=32768):
                    total_bytes += len(chunk)
                    buffer += chunk.decode("utf-8", errors="ignore")
                    primary = _PRIMARY_VIDEO_RE.search(buffer)
                    if primary:
                        vid = primary.group(1)
                        if len(_CACHE) >= 100:
                            _CACHE.clear()
                        _CACHE[cache_key] = (vid, now)
                        return vid
                    if total_bytes >= 1_400_000:
                        break
                    if len(buffer) > 8192:
                        buffer = buffer[-2048:]
                vid = extract_first_youtube_video_id(buffer)
                if vid:
                    _CACHE[cache_key] = (vid, now)
                return vid
    except Exception as exc:
        logger.debug("No se pudo resolver videoId en nube para '%s': %s", clean, exc)
        return None
