from __future__ import annotations

import hashlib
import json
from pathlib import Path

from config import Settings
from schemas import AppUpdateManifestResponse


def compute_file_sha256(file_path: Path) -> str:
    digest = hashlib.sha256()
    with file_path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(65536), b""):
            digest.update(chunk)
    return digest.hexdigest()


class AppUpdateService:
    """
    Construye el manifiesto JSON de actualizaciones para el TV Box (GET /api/app/update-info).
    Soporta tanto releases/latest.json (con cálculo automático de SHA-256 si el APK reside en releases/)
    como configuración mediante variables de entorno.
    """

    def __init__(self, settings: Settings) -> None:
        self.settings = settings

    def get_update_manifest(self) -> AppUpdateManifestResponse:
        releases_dir = self.settings.resolved_releases_dir()
        latest_json_path = releases_dir / "latest.json"

        if latest_json_path.is_file():
            raw = json.loads(latest_json_path.read_text(encoding="utf-8"))
            apk_filename = str(raw.get("apk_filename", "")).strip()
            apk_url = str(raw.get("apk_url", "")).strip()
            sha256 = str(raw.get("sha256", "")).strip().lower()

            if apk_filename:
                candidate_file = (releases_dir / Path(apk_filename).name).resolve()
                if candidate_file.parent == releases_dir.resolve() and candidate_file.is_file():
                    if not sha256:
                        sha256 = compute_file_sha256(candidate_file)
                    if not apk_url and self.settings.public_base_url.strip():
                        base = self.settings.public_base_url.strip().rstrip("/")
                        apk_url = f"{base}/api/app/download/{candidate_file.name}"

            return AppUpdateManifestResponse(
                version_code=int(raw.get("version_code", self.settings.app_latest_version_code)),
                version_name=str(raw.get("version_name", self.settings.app_latest_version_name)),
                apk_url=apk_url,
                sha256=sha256,
                changelog=str(raw.get("changelog", self.settings.app_latest_changelog)),
                mandatory=bool(raw.get("mandatory", False)),
                published_at=raw.get("published_at"),
            )

        apk_url = self.settings.app_latest_apk_url.strip()
        if not apk_url and self.settings.public_base_url.strip():
            base = self.settings.public_base_url.strip().rstrip("/")
            apk_url = f"{base}/api/app/download/alexa-tv-controller-latest.apk"

        return AppUpdateManifestResponse(
            version_code=self.settings.app_latest_version_code,
            version_name=self.settings.app_latest_version_name,
            apk_url=apk_url,
            sha256=self.settings.app_latest_apk_sha256.strip().lower(),
            changelog=self.settings.app_latest_changelog,
            mandatory=self.settings.app_latest_mandatory,
        )

    def resolve_release_apk(self, filename: str) -> Path | None:
        safe_name = Path(filename).name
        if not safe_name.endswith(".apk") or safe_name != filename:
            return None
        releases_dir = self.settings.resolved_releases_dir().resolve()
        candidate = (releases_dir / safe_name).resolve()
        if candidate.parent != releases_dir or not candidate.is_file():
            return None
        return candidate
