"""The text the embedding model sees. The only copy: training and the server both import it (spec 2.1)."""

# Bump whenever build_text changes: models trained with another version must not be served with this one.
TEXT_BUILDER_VERSION = "v1"


def build_text(item: dict) -> str:
    app = item.get("app_label") or item["app"]
    cat = item.get("category") or "none"
    ch = item.get("channel") or "none"
    title = (item.get("title") or "").strip()
    text = (item.get("text") or "").strip()
    return f"query: [app: {app}] [cat: {cat}] [channel: {ch}] {title}. {text}"
