"""Server-side activation for a coherent V1.5 pilot."""
import os
from uuid import UUID


def enabled(feature: str, household_id: UUID | None = None) -> bool:
    if os.getenv(f"V15_{feature.upper()}_ENABLED", "false").lower() != "true":
        return False
    allowlist = os.getenv("V15_HOUSEHOLD_ALLOWLIST", "").split(",")
    entries = [entry.strip() for entry in allowlist if entry.strip()]
    if not entries:
        return True
    try:
        return household_id in {UUID(entry) for entry in entries}
    except ValueError:
        return False
