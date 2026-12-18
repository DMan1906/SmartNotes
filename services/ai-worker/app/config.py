from typing import Literal
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=".env", env_file_encoding="utf-8", extra="ignore")

    ai_worker_host: str = "0.0.0.0"
    ai_worker_port: int = 8000
    database_url: str = "postgresql://smartnotes:smartnotes_dev_password@localhost:5432/smartnotes"
    redis_url: str = "redis://localhost:6379"

    llm_provider: Literal["local_fallback", "openai", "gemini", "ollama"] = "local_fallback"
    llm_model: str = "gpt-4o-mini"
    llm_api_key: str = ""
    llm_base_url: str = "https://api.openai.com/v1"
    ollama_base_url: str = "http://localhost:11434"

    embedding_provider: Literal["local_fallback", "openai", "gemini", "ollama"] = "local_fallback"
    embedding_model: str = "text-embedding-3-small"
    embedding_dimensions: int = 1536

    ocr_provider: Literal["native", "docling", "paddleocr"] = "native"


def get_settings() -> Settings:
    return Settings()
