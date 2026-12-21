from __future__ import annotations

from functools import lru_cache
from pathlib import Path
from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
    )

    app_env: str = Field(default="development")
    host: str = Field(default="0.0.0.0")
    port: int = Field(default=8000)

    admin_api_key: str = Field(default="")
    pairing_secret: str = Field(default="")

    database_path: str = Field(default="data/alexa_tv.db")
    command_timeout_seconds: float = Field(default=5.0, ge=1.0, le=7.5)
    rate_limit_per_minute: int = Field(default=60, ge=5, le=1000)

    alexa_skill_id: str = Field(default="")
    alexa_allowed_user_ids: str = Field(default="")
    alexa_verify_signature: bool = Field(default=True)

    # Alexa Smart Home / Entertainment Skill (OAuth 2.0 + AWS Lambda bridge)
    oauth_client_id: str = Field(default="")
    oauth_client_secret: str = Field(default="")
    oauth_login_password: str = Field(default="")
    lambda_shared_secret: str = Field(default="")
    smart_home_device_name: str = Field(default="Televisor Android")

    public_base_url: str = Field(default="")
    app_latest_version_code: int = Field(default=1, ge=1)
    app_latest_version_name: str = Field(default="0.3.0")
    app_latest_apk_url: str = Field(default="")
    app_latest_apk_sha256: str = Field(default="")
    app_latest_changelog: str = Field(
        default="Versión actual estable de Alexa TV Controller."
    )
    app_latest_mandatory: bool = Field(default=False)
    releases_dir: str = Field(default="releases")

    @property
    def alexa_configured(self) -> bool:
        return bool(self.alexa_skill_id.strip()) or self.smart_home_configured

    @property
    def smart_home_configured(self) -> bool:
        return bool(self.oauth_client_id.strip() and self.oauth_client_secret.strip())

    @property
    def effective_oauth_password(self) -> str:
        return self.oauth_login_password.strip() or self.admin_api_key.strip()

    @property
    def allowed_alexa_users(self) -> set[str]:
        return {
            item.strip()
            for item in self.alexa_allowed_user_ids.split(",")
            if item.strip()
        }

    def resolved_db_path(self) -> Path:
        path = Path(self.database_path)
        if not path.is_absolute():
            path = Path(__file__).resolve().parent / path
        path.parent.mkdir(parents=True, exist_ok=True)
        return path

    def resolved_releases_dir(self) -> Path:
        path = Path(self.releases_dir)
        if not path.is_absolute():
            path = Path(__file__).resolve().parent / path
        return path


@lru_cache(maxsize=1)
def get_settings() -> Settings:
    return Settings()
